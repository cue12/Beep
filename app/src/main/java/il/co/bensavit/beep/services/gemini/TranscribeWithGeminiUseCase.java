package il.co.bensavit.beep.services.gemini;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;

import androidx.annotation.Nullable;
import androidx.core.os.HandlerCompat;

import com.google.ai.client.generativeai.java.ChatFutures;
import com.google.ai.client.generativeai.type.Content;
import com.google.common.util.concurrent.FutureCallback;
import com.google.common.util.concurrent.Futures;
import com.google.common.util.concurrent.ListenableFuture;
import com.google.common.util.concurrent.MoreExecutors;

import org.json.JSONObject;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.Executor;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BiConsumer;
import java.util.function.Consumer;
import java.util.function.Predicate;
import java.util.function.Supplier;

import il.co.bensavit.beep.R;
import il.co.bensavit.beep.app.App;
import il.co.bensavit.beep.services.TranscriptionCallback;
import il.co.bensavit.beep.utils.FileUtils;
import il.co.bensavit.beep.utils.Logger;
import il.co.bensavit.beep.utils.ModelUtils;
import il.co.bensavit.beep.utils.TaskProgressProtocol;

/**
 * Single Source of Truth for Gemini audio transcription & summarization domain orchestration.
 * Completely stateless across requests; per-request fallback state lives in {@link RequestContext}.
 *
 * <p><b>Architecture Metadata:</b></p>
 * <ul>
 *   <li><b>Threading Model:</b> Background Thread - Executes 1- or 2-phase Gemini API calls on ChatFutures thread pools</li>
 *   <li><b>Singleton / Scope:</b> Singleton (Static Instance `TranscribeWithGeminiUseCase.INSTANCE`)</li>
 *   <li><b>Architectural Role:</b> Domain Service / UseCase Pipeline Orchestrator</li>
 *   <li><b>Statefulness:</b> Stateless Orchestrator</li>
 * </ul>
 */
public class TranscribeWithGeminiUseCase {

  public static final TranscribeWithGeminiUseCase INSTANCE = new TranscribeWithGeminiUseCase();
  private static final String TAG = "TranscribeWithGeminiUseCase";
  private static final String AUTO_MODEL = "auto";
  static final int MAX_AUTO_MODEL_ATTEMPTS = 5;

  enum PromptType {
    TRANSCRIPTION,
    SUMMARY,
    IMAGE_DESCRIPTION,
    TEXT_SUMMARY
  }

  interface ChatSession {
    ListenableFuture<String> sendMessage(Content content);
  }

  interface GeminiGateway {
    List<String> getCachedModels(String apiKey);

    void clearModelCache(String apiKey);

    void fetchGeminiModels(
        String apiKey,
        GeminiRequestManager.RequestHandle requestHandle,
        Consumer<List<String>> onSuccess,
        BiConsumer<String, String> onError
    );

    ChatSession createChatSession(String modelId, String apiKey, @Nullable Long requestTimeoutMs);

    boolean isSummaryEnabled();

    String getPrompt(Context context, PromptType type);

    default boolean isModelInCooldown(String apiKey, String modelId) {
      return false;
    }

    default boolean isFamilyCooldownActive(String apiKey, String modelId) {
      return isModelInCooldown(apiKey, modelId);
    }

    default void recordModelFailure(
        String apiKey,
        String modelId,
        GeminiModelFallbackPolicy.FallbackReason reason
    ) {}

    default void recordModelSuccess(String apiKey, String modelId) {}
  }

  private static final class DefaultGeminiGateway implements GeminiGateway {
    @Override
    public List<String> getCachedModels(String apiKey) {
      return GeminiApiClient.INSTANCE.getCachedModels(apiKey);
    }

    @Override
    public void clearModelCache(String apiKey) {
      GeminiApiClient.INSTANCE.clearModelCache(apiKey);
    }

    @Override
    public void fetchGeminiModels(
        String apiKey,
        GeminiRequestManager.RequestHandle requestHandle,
        Consumer<List<String>> onSuccess,
        BiConsumer<String, String> onError
    ) {
      GeminiApiClient.INSTANCE.fetchGeminiModels(apiKey, requestHandle, onSuccess, onError);
    }

    @Override
    public ChatSession createChatSession(String modelId, String apiKey, @Nullable Long requestTimeoutMs) {
      ChatFutures chat = GeminiApiClient.INSTANCE.createChatSession(modelId, apiKey, requestTimeoutMs);
      return content -> Futures.transform(
          chat.sendMessage(content),
          response -> {
            String text = response != null ? response.getText() : null;
            return text != null ? text : "";
          },
          MoreExecutors.directExecutor());
    }

    @Override
    public boolean isSummaryEnabled() {
      App app = App.getInstance();
      return app == null
          || app.getSettingsManager() == null
          || app.getSettingsManager().isGeminiSummaryEnabled();
    }

    @Override
    public String getPrompt(Context context, PromptType type) {
      return switch (type) {
        case IMAGE_DESCRIPTION -> GeminiPromptRepository.INSTANCE.getImageDescriptionPrompt(context);
        case TEXT_SUMMARY -> GeminiPromptRepository.INSTANCE.getTextSummaryPrompt(context);
        case SUMMARY -> GeminiPromptRepository.INSTANCE.getSummaryPrompt(context);
        case TRANSCRIPTION -> GeminiPromptRepository.INSTANCE.getTranscriptionPrompt(context);
      };
    }

    @Override
    public boolean isModelInCooldown(String apiKey, String modelId) {
      return GeminiModelCooldownTracker.INSTANCE.isInCooldown(apiKey, modelId);
    }

    @Override
    public boolean isFamilyCooldownActive(String apiKey, String modelId) {
      return GeminiModelCooldownTracker.INSTANCE.isFamilyCooldownActive(apiKey, modelId);
    }

    @Override
    public void recordModelFailure(
        String apiKey,
        String modelId,
        GeminiModelFallbackPolicy.FallbackReason reason
    ) {
      GeminiModelCooldownTracker.INSTANCE.recordFailure(apiKey, modelId, reason);
    }

    @Override
    public void recordModelSuccess(String apiKey, String modelId) {
      GeminiModelCooldownTracker.INSTANCE.recordSuccess(apiKey, modelId);
    }
  }

  private static final class DefaultMainExecutor implements Executor {
    private volatile Handler handler;

    @Override
    public void execute(Runnable command) {
      Handler current = handler;
      if (current == null) {
        Looper looper = Looper.getMainLooper();
        if (looper != null) {
          current = HandlerCompat.createAsync(looper);
          handler = current;
        }
      }
      if (current != null) {
        current.post(command);
      } else {
        command.run();
      }
    }
  }

  private static final class ActiveTrackingCallback implements TranscriptionCallback {
    private final TranscriptionCallback delegate;
    private final GeminiRequestManager.RequestHandle requestHandle;
    private final String cancellationMessage;
    private boolean completed = false;

    ActiveTrackingCallback(
        TranscriptionCallback delegate,
        GeminiRequestManager.RequestHandle requestHandle,
        String cancellationMessage
    ) {
      this.delegate = delegate;
      this.requestHandle = requestHandle;
      this.cancellationMessage = cancellationMessage;
    }

    @Override
    public void onProgress(String message) {
      synchronized (this) {
        if (completed || requestHandle.isCancelled()) {
          return;
        }
      }
      if (delegate != null) {
        delegate.onProgress(message);
      }
    }

    @Override
    public void onLog(String message) {
      synchronized (this) {
        if (completed || requestHandle.isCancelled()) {
          return;
        }
      }
      if (delegate != null) {
        delegate.onLog(message);
      }
    }

    @Override
    public synchronized void onSuccess(String result) {
      if (!completed) {
        completed = true;
        boolean cancelled = GeminiRequestManager.INSTANCE.finishRequest(requestHandle);
        if (delegate != null) {
          if (cancelled) {
            delegate.onError(cancellationMessage);
          } else {
            delegate.onSuccess(result);
          }
        }
      }
    }

    @Override
    public synchronized void onError(String error) {
      if (!completed) {
        completed = true;
        boolean cancelled = GeminiRequestManager.INSTANCE.finishRequest(requestHandle);
        if (delegate != null) {
          delegate.onError(cancelled ? cancellationMessage : error);
        }
      }
    }

    synchronized boolean isCompleted() {
      return completed;
    }
  }

  private static final class AttemptInfo {
    final String modelId;
    final int attemptNumber;
    final int totalAttempts;
    @Nullable
    final String previousFailedModelId;
    final GeminiModelFallbackPolicy.FallbackReason previousFailureReason;

    AttemptInfo(
        String modelId,
        int attemptNumber,
        int totalAttempts,
        @Nullable String previousFailedModelId,
        GeminiModelFallbackPolicy.FallbackReason previousFailureReason
    ) {
      this.modelId = modelId;
      this.attemptNumber = attemptNumber;
      this.totalAttempts = totalAttempts;
      this.previousFailedModelId = previousFailedModelId;
      this.previousFailureReason = previousFailureReason;
    }
  }

  private static final class RequestContext {
    final File sampleFile;
    final String apiKey;
    final boolean isAutoMode;
    @Nullable
    final Boolean includeSummaryOverride;
    final ActiveTrackingCallback callback;
    final GeminiRequestManager.RequestHandle requestHandle;
    final Context context;
    final String cancellationMessage;
    volatile byte[] fileBytes;

    private final Set<String> attemptedModels = new LinkedHashSet<>();
    private final Set<String> deprioritizedFamilies = new LinkedHashSet<>();
    private List<String> candidateModels = Collections.emptyList();
    private int nextIndex = 0;
    private int attemptCount = 0;
    private int totalPlannedAttempts = 0;
    @Nullable
    private String lastFailedModelId = null;
    private GeminiModelFallbackPolicy.FallbackReason lastFailureReason =
        GeminiModelFallbackPolicy.FallbackReason.NONE;
    private boolean modelsFetchedFresh = false;
    private boolean fallbackCandidatesLoaded = false;

    RequestContext(
        File sampleFile,
        String apiKey,
        boolean isAutoMode,
        @Nullable Boolean includeSummaryOverride,
        ActiveTrackingCallback callback,
        GeminiRequestManager.RequestHandle requestHandle,
        Context context,
        String cancellationMessage
    ) {
      this.sampleFile = sampleFile;
      this.apiKey = apiKey;
      this.isAutoMode = isAutoMode;
      this.includeSummaryOverride = includeSummaryOverride;
      this.callback = callback;
      this.requestHandle = requestHandle;
      this.context = context;
      this.cancellationMessage = cancellationMessage;
    }

    boolean isCancelled() {
      return requestHandle.isCancelled() || callback.isCompleted();
    }

    synchronized void setExplicitModel(String modelId) {
      this.candidateModels = Collections.singletonList(modelId);
      this.nextIndex = 0;
      this.totalPlannedAttempts = 1;
      this.fallbackCandidatesLoaded = false;
    }

    synchronized void setCandidates(
        List<String> discoveredModels,
        boolean fetchedFresh,
        Predicate<String> isInCooldown,
        Predicate<String> isFamilyCooldownActive
    ) {
      List<String> selectable = GeminiModelCatalog.INSTANCE.getSelectableModelIds(discoveredModels);
      List<String> unattempted = new ArrayList<>();
      Set<String> seen = new LinkedHashSet<>(attemptedModels);
      for (String model : selectable) {
        String normalized = GeminiModelCatalog.normalizeModelId(model);
        if (normalized != null && seen.add(normalized.toLowerCase(Locale.ROOT))) {
          unattempted.add(model);
        }
      }
      int remainingBudget = Math.max(0, MAX_AUTO_MODEL_ATTEMPTS - attemptedModels.size());
      List<String> selected = remainingBudget > 0
          ? GeminiModelFallbackPolicy.INSTANCE.selectFallbackCandidates(
              unattempted, isInCooldown, isFamilyCooldownActive, deprioritizedFamilies, remainingBudget)
          : Collections.emptyList();
      this.candidateModels = selected;
      this.nextIndex = 0;
      this.totalPlannedAttempts = attemptedModels.size() + selected.size();
      this.fallbackCandidatesLoaded = true;
      if (fetchedFresh) {
        this.modelsFetchedFresh = true;
      }
    }

    synchronized boolean hasRemainingAttemptBudget() {
      return attemptedModels.size() < MAX_AUTO_MODEL_ATTEMPTS;
    }

    synchronized void recordFailureTransition(
        String failedModelId,
        GeminiModelFallbackPolicy.FallbackReason reason
    ) {
      this.lastFailedModelId = failedModelId;
      this.lastFailureReason = reason != null ? reason : GeminiModelFallbackPolicy.FallbackReason.NONE;
      if (GeminiModelCooldownTracker.isFamilyBlockingReason(this.lastFailureReason)) {
        String family = GeminiModelFallbackPolicy.INSTANCE.getCanonicalModelFamily(failedModelId);
        if (!family.isEmpty()) {
          this.deprioritizedFamilies.add(family);
        }
      }
    }

    synchronized AttemptInfo pollNextAttempt() {
      if (nextIndex >= candidateModels.size()) {
        return null;
      }
      String model = candidateModels.get(nextIndex++);
      String normalized = GeminiModelCatalog.normalizeModelId(model);
      if (normalized != null) {
        attemptedModels.add(normalized.toLowerCase(Locale.ROOT));
      }
      attemptCount++;
      int total = Math.max(attemptCount, totalPlannedAttempts);
      return new AttemptInfo(model, attemptCount, total, lastFailedModelId, lastFailureReason);
    }

    synchronized boolean hasMoreModels() {
      return nextIndex < candidateModels.size();
    }

    synchronized boolean isModelsFetchedFresh() {
      return modelsFetchedFresh;
    }

    synchronized boolean isFallbackCandidatesLoaded() {
      return fallbackCandidatesLoaded;
    }

    synchronized void markFreshFetchStarted() {
      this.modelsFetchedFresh = true;
      this.fallbackCandidatesLoaded = true;
    }

    synchronized void markFallbackCandidatesLoaded() {
      this.fallbackCandidatesLoaded = true;
    }
  }

  private final GeminiGateway gateway;
  private final Supplier<ExecutorService> executorSupplier;
  private final Executor mainExecutor;

  private TranscribeWithGeminiUseCase() {
    this(
        new DefaultGeminiGateway(),
        () -> App.getInstance().getExecutorService(),
        new DefaultMainExecutor());
  }

  TranscribeWithGeminiUseCase(
      GeminiGateway gateway,
      Supplier<ExecutorService> executorSupplier,
      Executor mainExecutor
  ) {
    this.gateway = gateway;
    this.executorSupplier = executorSupplier;
    this.mainExecutor = mainExecutor;
  }

  public void execute(
      File sampleFile,
      String apiKey,
      String selectedModel,
      TranscriptionCallback callback,
      Context context,
      String requestId
  ) {
    execute(sampleFile, apiKey, selectedModel, null, callback, context, requestId);
  }

  public void execute(
      File sampleFile,
      String apiKey,
      String selectedModel,
      @Nullable Boolean includeSummaryOverride,
      TranscriptionCallback callback,
      Context context,
      String requestId
  ) {
    GeminiRequestManager.RequestHandle requestHandle = GeminiRequestManager.INSTANCE.getOrStartRequest(requestId);
    String cancellationMessage = context.getString(R.string.transcription_cancelled);
    ActiveTrackingCallback wrappedCallback = new ActiveTrackingCallback(callback, requestHandle, cancellationMessage);
    GeminiRequestManager.INSTANCE.addCancellationCallback(requestHandle, () ->
        postOnMain(() -> wrappedCallback.onError(cancellationMessage)));

    try {
      if (requestHandle.isCancelled() || wrappedCallback.isCompleted()) {
        Logger.i(TAG, "transcribeWithGemini: Request " + requestHandle.getRequestId() + " was cancelled before start");
        wrappedCallback.onError(cancellationMessage);
        return;
      }

      String cleanKey = apiKey != null ? apiKey.trim() : "";
      if (cleanKey.isEmpty()) {
        postOnMain(() -> wrappedCallback.onError(context.getString(R.string.error_gemini_key_not_found)));
        return;
      }

      String modelToUse = (selectedModel == null || selectedModel.trim().isEmpty())
          ? AUTO_MODEL
          : selectedModel.trim();
      boolean isAuto = AUTO_MODEL.equalsIgnoreCase(modelToUse);
      RequestContext request = new RequestContext(
          sampleFile, cleanKey, isAuto, includeSummaryOverride, wrappedCallback, requestHandle, context, cancellationMessage);

      if (isAuto) {
        startAutoRequest(request);
      } else {
        request.setExplicitModel(modelToUse);
        dispatchNextAttempt(request);
      }
    } catch (RuntimeException e) {
      Logger.e(TAG, "Failed to start Gemini transcription", e);
      String summary = safeTaskLogErrorSummary(e);
      postOnMain(() -> {
        wrappedCallback.onLog("Failed to start Gemini transcription: " + summary);
        wrappedCallback.onError(context.getString(R.string.error_transcription_failed));
      });
    }
  }

  private void startAutoRequest(RequestContext request) {
    List<String> cached = gateway.getCachedModels(request.apiKey);
    if (!cached.isEmpty()) {
      request.setCandidates(
          cached,
          false,
          m -> gateway.isModelInCooldown(request.apiKey, m),
          m -> gateway.isFamilyCooldownActive(request.apiKey, m));
      dispatchNextAttempt(request);
      return;
    }

    emitFetchingModelsProgress(request);
    postLog(request, "Model cache empty; fetching selectable Gemini models...");

    gateway.fetchGeminiModels(request.apiKey, request.requestHandle, models -> {
      if (request.isCancelled()) {
        postCancelled(request);
        return;
      }
      if (models == null || models.isEmpty()) {
        postLog(request, "Model discovery returned no selectable Gemini models.");
        postOnMain(() -> request.callback.onError(request.context.getString(R.string.error_fetching_models, "No models found")));
        return;
      }
      request.setCandidates(
          models,
          true,
          m -> gateway.isModelInCooldown(request.apiKey, m),
          m -> gateway.isFamilyCooldownActive(request.apiKey, m));
      dispatchNextAttempt(request);
    }, (uiError, taskLogError) -> {
      if (request.isCancelled()) {
        postCancelled(request);
        return;
      }
      String logError = GeminiErrorFormatter.formatErrorMessageForTaskLog(taskLogError);
      String cleanError = GeminiErrorFormatter.formatErrorMessage(uiError);
      postLog(request, "Model discovery failed: " + logError);
      postOnMain(() -> request.callback.onError(request.context.getString(R.string.error_fetching_models, cleanError)));
    });
  }

  private void dispatchNextAttempt(RequestContext request) {
    if (request.isCancelled()) {
      postCancelled(request);
      return;
    }
    AttemptInfo attempt = request.pollNextAttempt();
    if (attempt == null) {
      postLog(request, "No suitable Gemini model available to attempt.");
      postOnMain(() -> request.callback.onError(request.context.getString(R.string.error_no_suitable_model)));
      return;
    }
    String modelSelectedPayload = (attempt.attemptNumber > 1 && attempt.totalAttempts > 1)
        ? TaskProgressProtocol.MODEL_SELECTED_PREFIX + attempt.modelId + "|" + attempt.attemptNumber + "/" + attempt.totalAttempts
        : TaskProgressProtocol.MODEL_SELECTED_PREFIX + attempt.modelId;
    postOnMain(() -> {
      if (!request.isCancelled()) {
        request.callback.onProgress(modelSelectedPayload);
      }
    });
    submitRequestTask(
        request,
        () -> executeModelAttempt(request, attempt),
        "Failed to submit Gemini transcription task for model " + attempt.modelId);
  }

  private void executeModelAttempt(RequestContext request, AttemptInfo attempt) {
    if (request.isCancelled()) {
      postCancelled(request);
      return;
    }

    byte[] fileBytes = ensureFileBytesLoaded(request);
    if (fileBytes == null) {
      return;
    }

    ChatSession chat;
    try {
      Long timeoutMs = request.isAutoMode ? GeminiApiClient.PER_ATTEMPT_TIMEOUT_MS : null;
      chat = gateway.createChatSession(attempt.modelId, request.apiKey, timeoutMs);
    } catch (Throwable t) {
      handleFailure(request, attempt, t, "initialization");
      return;
    }

    String fileName = request.sampleFile.getName();
    boolean isImage = FileUtils.isImageFile(fileName);
    boolean isText = !isImage && FileUtils.isTextFile(fileName);
    String stageText = buildAttemptStageMessage(request, attempt, isImage, isText);
    emitStageProgress(request, attempt.attemptNumber, attempt.totalAttempts, stageText);

    if (isImage) {
      String mimeType = FileUtils.getMimeType(request.sampleFile);
      String imageMimeType = (mimeType != null && mimeType.startsWith("image/")) ? mimeType : "image/jpeg";
      Content content = new Content.Builder()
          .addText(gateway.getPrompt(request.context, PromptType.IMAGE_DESCRIPTION))
          .addBlob(imageMimeType, fileBytes)
          .build();
      sendTracked(
          request,
          chat,
          content,
          text -> {
            gateway.recordModelSuccess(request.apiKey, attempt.modelId);
            deliverSingleKeyResult("Description", text, request);
          },
          t -> handleFailure(request, attempt, t, "image description"));
    } else if (isText) {
      String textContent = new String(fileBytes, StandardCharsets.UTF_8);
      Content content = new Content.Builder()
          .addText(gateway.getPrompt(request.context, PromptType.TEXT_SUMMARY) + "\n\n" + textContent)
          .build();
      sendTracked(
          request,
          chat,
          content,
          text -> {
            gateway.recordModelSuccess(request.apiKey, attempt.modelId);
            deliverSingleKeyResult("Summary", text, request);
          },
          t -> handleFailure(request, attempt, t, "text summary"));
    } else {
      Content content = new Content.Builder()
          .addText(gateway.getPrompt(request.context, PromptType.TRANSCRIPTION))
          .addBlob(FileUtils.getMimeType(request.sampleFile), fileBytes)
          .build();
      sendTracked(
          request,
          chat,
          content,
          transcription -> onTranscriptionSucceeded(request, chat, attempt.modelId, transcription),
          t -> handleFailure(request, attempt, t, "transcription"));
    }
  }

  private byte[] ensureFileBytesLoaded(RequestContext request) {
    byte[] existing = request.fileBytes;
    if (existing != null) {
      return existing;
    }
    try {
      byte[] loaded = Files.readAllBytes(request.sampleFile.toPath());
      request.fileBytes = loaded;
      return loaded;
    } catch (OutOfMemoryError e) {
      Logger.e(TAG, "Out of memory reading file for Gemini", e);
      if (request.isCancelled()) {
        postCancelled(request);
      } else {
        postLog(request, "Out of memory reading file for Gemini.");
        postOnMain(() -> request.callback.onError("OUT_OF_MEMORY"));
      }
      return null;
    } catch (Throwable t) {
      Logger.e(TAG, "Failed to read file for Gemini", t);
      if (request.isCancelled()) {
        postCancelled(request);
      } else {
        postLog(request, "Failed to read file for Gemini: " + safeTaskLogErrorSummary(t));
        postOnMain(() -> request.callback.onError(request.context.getString(R.string.error_failed_to_read_audio)));
      }
      return null;
    }
  }

  private void onTranscriptionSucceeded(
      RequestContext request,
      ChatSession chat,
      String modelId,
      String transcriptionText
  ) {
    if (request.isCancelled()) {
      postCancelled(request);
      return;
    }
    gateway.recordModelSuccess(request.apiKey, modelId);
    try {
      if (!isSummaryEnabled(request)) {
        deliverResult(transcriptionText, null, request);
        return;
      }
      emitStageProgress(
          request,
          1,
          1,
          request.context.getString(R.string.gemini_stage_generating_summary));
      Content summaryContent = new Content.Builder()
          .addText(gateway.getPrompt(request.context, PromptType.SUMMARY))
          .build();
      sendTracked(
          request,
          chat,
          summaryContent,
          summary -> deliverResult(transcriptionText, summary, request),
          t -> {
            String summary = safeTaskLogErrorSummary(t);
            Logger.w(TAG, "Gemini summary generation failed for model " + modelId
                + ", falling back to transcription only: " + summary);
            postLog(request, "Summary generation failed on " + modelId
                + "; delivering transcription only (" + summary + ")");
            deliverResult(transcriptionText, null, request);
          });
    } catch (Throwable t) {
      Logger.e(TAG, "Error executing summary phase", t);
      if (request.isCancelled()) {
        postCancelled(request);
      } else {
        postLog(request, "Summary generation failed on " + modelId
            + "; delivering transcription only (" + safeTaskLogErrorSummary(t) + ")");
        deliverResult(transcriptionText, null, request);
      }
    }
  }

  private void sendTracked(
      RequestContext request,
      ChatSession chat,
      Content content,
      Consumer<String> onSuccess,
      Consumer<Throwable> onFailure
  ) {
    ListenableFuture<String> future = chat.sendMessage(content);
    GeminiRequestManager.INSTANCE.trackFuture(request.requestHandle, future);
    if (request.isCancelled()) {
      GeminiRequestManager.INSTANCE.untrackFuture(request.requestHandle, future);
      future.cancel(true);
      postCancelled(request);
      return;
    }

    Futures.addCallback(future, new FutureCallback<>() {
      @Override
      public void onSuccess(String text) {
        GeminiRequestManager.INSTANCE.untrackFuture(request.requestHandle, future);
        if (request.isCancelled()) {
          postCancelled(request);
          return;
        }
        onSuccess.accept(text != null ? text : "");
      }

      @Override
      public void onFailure(Throwable t) {
        GeminiRequestManager.INSTANCE.untrackFuture(request.requestHandle, future);
        if (request.isCancelled()) {
          Logger.i(TAG, "Gemini request was cancelled");
          postCancelled(request);
          return;
        }
        onFailure.accept(t);
      }
    }, executorSupplier.get());
  }

  private void handleFailure(RequestContext request, AttemptInfo attempt, Throwable t, String phase) {
    String modelId = attempt.modelId;
    Logger.e(TAG, "Gemini " + phase + " failed for model " + modelId, t);

    if (request.isCancelled()) {
      Logger.i(TAG, "Gemini " + phase + " was cancelled for model " + modelId);
      postCancelled(request);
      return;
    }

    GeminiModelFallbackPolicy policy = GeminiModelFallbackPolicy.INSTANCE;
    GeminiModelFallbackPolicy.FallbackReason reason = policy.classifyFallbackReason(t, request.isAutoMode);
    if (reason != GeminiModelFallbackPolicy.FallbackReason.NONE) {
      gateway.recordModelFailure(request.apiKey, modelId, reason);
      request.recordFailureTransition(modelId, reason);
      postLog(request, "Attempt " + attempt.attemptNumber + "/" + attempt.totalAttempts
          + " failed on " + modelId + " during " + phase
          + " (" + reason.name() + "): " + safeTaskLogErrorSummary(t));

      boolean isNotFound = reason == GeminiModelFallbackPolicy.FallbackReason.MODEL_NOT_FOUND;
      if (isNotFound && !request.isModelsFetchedFresh()) {
        if (!request.hasRemainingAttemptBudget()) {
          gateway.clearModelCache(request.apiKey);
          Logger.w(TAG, "Gemini model " + modelId + " returned 404 after attempt budget exhausted; cleared model cache.");
          postLog(request, "Model " + modelId + " returned 404 and attempt budget is exhausted; clearing cache and failing request.");
          deliverFinalError(request, modelId, t);
          return;
        }
        if (!request.hasMoreModels()) {
          List<String> cached = gateway.getCachedModels(request.apiKey);
          if (!cached.isEmpty()) {
            request.setCandidates(
                cached,
                false,
                m -> gateway.isModelInCooldown(request.apiKey, m),
                m -> gateway.isFamilyCooldownActive(request.apiKey, m));
          }
        }
        gateway.clearModelCache(request.apiKey);
        Logger.w(TAG, "Gemini model " + modelId + " returned 404. Refreshing selectable models for fallback...");
        postLog(request, "Model " + modelId + " returned 404; clearing cache and refreshing selectable models...");
        emitFetchingModelsProgress(request);
        request.markFreshFetchStarted();
        fetchFallbackCandidates(request, modelId, t);
        return;
      }

      if (!request.isFallbackCandidatesLoaded()) {
        request.markFallbackCandidatesLoaded();
        List<String> cached = gateway.getCachedModels(request.apiKey);
        if (!cached.isEmpty()) {
          request.setCandidates(
              cached,
              false,
              m -> gateway.isModelInCooldown(request.apiKey, m),
              m -> gateway.isFamilyCooldownActive(request.apiKey, m));
          if (request.hasMoreModels()) {
            Logger.w(TAG, "Gemini model " + modelId + " failed. Trying next selectable model from cache...");
            dispatchNextAttempt(request);
            return;
          }
        } else {
          Logger.w(TAG, "Gemini model " + modelId + " failed. Fetching selectable models for fallback...");
          postLog(request, "Fetching selectable Gemini models for fallback...");
          emitFetchingModelsProgress(request);
          request.markFreshFetchStarted();
          fetchFallbackCandidates(request, modelId, t);
          return;
        }
      }

      if (request.hasMoreModels()) {
        Logger.w(TAG, "Gemini model " + modelId + " failed. Trying next model in priority list...");
        dispatchNextAttempt(request);
        return;
      }
      postLog(request, "No remaining fallback candidates after " + modelId + "; failing request.");
    } else {
      postLog(request, "Non-retryable error on " + modelId + " during " + phase + ": " + safeTaskLogErrorSummary(t));
    }

    deliverFinalError(request, modelId, t);
  }

  private void fetchFallbackCandidates(RequestContext request, String failedModelId, Throwable originalError) {
    gateway.fetchGeminiModels(request.apiKey, request.requestHandle, models -> {
      if (request.isCancelled()) {
        postCancelled(request);
        return;
      }
      request.setCandidates(
          models != null ? models : Collections.emptyList(),
          true,
          m -> gateway.isModelInCooldown(request.apiKey, m),
          m -> gateway.isFamilyCooldownActive(request.apiKey, m));
      if (request.hasMoreModels()) {
        dispatchNextAttempt(request);
      } else {
        postLog(request, "No remaining fallback candidates after refreshing models for " + failedModelId + "; failing request.");
        deliverFinalError(request, failedModelId, originalError);
      }
    }, (uiError, taskLogError) -> {
      if (request.isCancelled()) {
        postCancelled(request);
        return;
      }
      String cleanFetchError = GeminiErrorFormatter.formatErrorMessageForTaskLog(taskLogError);
      Logger.w(TAG, "Failed to refresh Gemini models during fallback: " + cleanFetchError);
      postLog(request, "Failed to refresh Gemini models during fallback: " + cleanFetchError);
      if (request.hasMoreModels()) {
        dispatchNextAttempt(request);
      } else {
        deliverFinalError(request, failedModelId, originalError);
      }
    });
  }

  private boolean isSummaryEnabled(RequestContext request) {
    return request.includeSummaryOverride != null
        ? request.includeSummaryOverride
        : gateway.isSummaryEnabled();
  }

  private String buildAttemptStageMessage(
      RequestContext request,
      AttemptInfo attempt,
      boolean isImage,
      boolean isText
  ) {
    if (attempt.attemptNumber > 1
        && attempt.previousFailedModelId != null
        && attempt.previousFailureReason != GeminiModelFallbackPolicy.FallbackReason.NONE) {
      String previousModelDisplay =
          ModelUtils.formatModelDisplayName(request.context, attempt.previousFailedModelId);
      int stringRes = switch (attempt.previousFailureReason) {
        case QUOTA_OR_RATE_LIMIT -> R.string.gemini_fallback_quota;
        case MODEL_NOT_FOUND -> R.string.gemini_fallback_unavailable;
        case REQUEST_TIMEOUT -> R.string.gemini_fallback_timeout;
        default -> R.string.gemini_fallback_busy;
      };
      return request.context.getString(
          stringRes,
          previousModelDisplay,
          attempt.attemptNumber,
          attempt.totalAttempts);
    }
    if (isImage) {
      return request.context.getString(R.string.gemini_stage_describing_image);
    }
    if (isText) {
      return request.context.getString(R.string.gemini_stage_summarizing_text);
    }
    return request.context.getString(
        isSummaryEnabled(request)
            ? R.string.gemini_stage_transcribing_step
            : R.string.gemini_stage_transcribing);
  }

  private void emitFetchingModelsProgress(RequestContext request) {
    String payload = TaskProgressProtocol.FETCHING_MODELS_PREFIX
        + request.context.getString(R.string.fetching_models);
    postOnMain(() -> {
      if (!request.isCancelled()) {
        request.callback.onProgress(payload);
      }
    });
  }

  private void emitStageProgress(
      RequestContext request,
      int attemptNumber,
      int totalAttempts,
      String localizedMessage
  ) {
    String payload = TaskProgressProtocol.GEMINI_STAGE_PREFIX
        + attemptNumber + "/" + totalAttempts + "|" + localizedMessage;
    postOnMain(() -> {
      if (!request.isCancelled()) {
        request.callback.onProgress(payload);
      }
    });
  }

  private void postLog(RequestContext request, String message) {
    if (message == null || message.isEmpty()) {
      return;
    }
    postOnMain(() -> {
      if (!request.isCancelled()) {
        request.callback.onLog(message);
      }
    });
  }

  private static String safeErrorSummary(Throwable t) {
    return GeminiErrorFormatter.summarizeThrowable(t);
  }

  private static String safeTaskLogErrorSummary(Throwable t) {
    return GeminiErrorFormatter.summarizeThrowableForTaskLog(t);
  }

  private void deliverFinalError(RequestContext request, String modelId, Throwable t) {
    String handledError = findHandledGeminiErrorMessage(t, modelId, request.context);
    String finalMessage = handledError != null
        ? handledError
        : request.context.getString(R.string.error_gemini_general, safeErrorSummary(t));
    postOnMain(() -> request.callback.onError(finalMessage));
  }

  @Nullable
  private static String findHandledGeminiErrorMessage(Throwable t, String modelId, Context context) {
    Throwable current = t;
    Set<Throwable> visited = Collections.newSetFromMap(new IdentityHashMap<>());
    while (current != null && visited.add(current)) {
      if (!GeminiModelFallbackPolicy.INSTANCE.isTransportNetworkException(current)) {
        String handled = GeminiModelFallbackPolicy.INSTANCE.getGeminiErrorMessage(
            current.getMessage(), modelId, context);
        if (handled != null) {
          return handled;
        }
      }
      current = current.getCause();
    }
    return null;
  }

  private void submitRequestTask(RequestContext request, Runnable task, String logMessage) {
    AtomicReference<Future<?>> taskReference = new AtomicReference<>();
    try {
      Future<?> submittedTask = executorSupplier.get().submit(() -> {
        try {
          if (request.isCancelled()) {
            postCancelled(request);
            return;
          }
          task.run();
        } catch (Throwable t) {
          handleSubmittedTaskFailure(request, logMessage, t);
        } finally {
          Future<?> currentTask = taskReference.get();
          if (currentTask != null) {
            GeminiRequestManager.INSTANCE.untrackTask(request.requestHandle, currentTask);
          }
        }
      });
      taskReference.set(submittedTask);
      GeminiRequestManager.INSTANCE.trackTask(request.requestHandle, submittedTask);
      if (submittedTask.isDone()) {
        GeminiRequestManager.INSTANCE.untrackTask(request.requestHandle, submittedTask);
      }
    } catch (Throwable t) {
      handleSubmittedTaskFailure(request, logMessage, t);
    }
  }

  private void handleSubmittedTaskFailure(RequestContext request, String logMessage, Throwable t) {
    if (request.isCancelled()) {
      postCancelled(request);
      return;
    }
    try {
      Logger.e(TAG, logMessage, t);
    } catch (Throwable ignored) {
      // Best-effort logging under OOM/Error conditions.
    }
    boolean isOom = GeminiErrorFormatter.isOutOfMemoryError(t);
    String detail;
    if (isOom) {
      detail = "OutOfMemoryError";
    } else {
      try {
        detail = safeTaskLogErrorSummary(t);
      } catch (Throwable formatError) {
        // Do not block terminal error delivery if task-log formatting fails under OOM.
        if (GeminiErrorFormatter.isOutOfMemoryError(formatError)) {
          isOom = true;
          detail = "OutOfMemoryError";
        } else {
          detail = "Unknown error";
        }
      }
    }
    try {
      postLog(request, logMessage + ": " + detail);
    } catch (Throwable logError) {
      if (GeminiErrorFormatter.isOutOfMemoryError(logError)) {
        isOom = true;
      }
    }
    String resolvedError;
    if (isOom) {
      resolvedError = "OUT_OF_MEMORY";
    } else {
      try {
        resolvedError = request.context.getString(R.string.error_transcription_failed);
      } catch (Throwable resError) {
        resolvedError = GeminiErrorFormatter.isOutOfMemoryError(resError)
            ? "OUT_OF_MEMORY"
            : "Transcription failed";
      }
    }
    final String finalError = resolvedError;
    postOnMain(() -> request.callback.onError(finalError));
  }

  private void deliverSingleKeyResult(String key, String value, RequestContext request) {
    try {
      JSONObject jsonOutput = new JSONObject();
      if (value != null && !value.isEmpty()) {
        jsonOutput.put(key, value);
      }
      String resultString = jsonOutput.toString(2);
      postOnMain(() -> request.callback.onSuccess(resultString));
    } catch (Exception e) {
      Logger.e(TAG, "Error building JSON output for Gemini " + key, e);
      postOnMain(() -> request.callback.onError("Error creating JSON result: " + e.getMessage()));
    }
  }

  private void deliverResult(String transcription, String summary, RequestContext request) {
    try {
      JSONObject jsonOutput = new JSONObject();
      jsonOutput.put("Transcription", transcription);
      if (summary != null && !summary.isEmpty()) {
        jsonOutput.put("Summary", summary);
      }
      String resultString = jsonOutput.toString(2);
      postOnMain(() -> request.callback.onSuccess(resultString));
    } catch (Exception e) {
      Logger.e(TAG, "Error building JSON output for Gemini transcription", e);
      postOnMain(() -> request.callback.onError("Error creating JSON result: " + e.getMessage()));
    }
  }

  private void postCancelled(RequestContext request) {
    postOnMain(() -> request.callback.onError(request.cancellationMessage));
  }

  private void postOnMain(Runnable runnable) {
    mainExecutor.execute(runnable);
  }
}
