package il.co.bensavit.beep.services.gemini;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;

import androidx.core.os.HandlerCompat;

import com.google.ai.client.generativeai.java.ChatFutures;
import com.google.ai.client.generativeai.type.Content;
import com.google.ai.client.generativeai.type.GenerateContentResponse;
import com.google.common.util.concurrent.FutureCallback;
import com.google.common.util.concurrent.Futures;
import com.google.common.util.concurrent.ListenableFuture;

import org.json.JSONObject;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.List;
import java.util.concurrent.CancellationException;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicReference;

import il.co.bensavit.beep.R;
import il.co.bensavit.beep.app.App;
import il.co.bensavit.beep.services.TranscriptionCallback;
import il.co.bensavit.beep.utils.FileUtils;
import il.co.bensavit.beep.utils.Logger;

/**
 * Single Source of Truth for Gemini audio transcription & summarization domain orchestration.
 * Completely stateless to allow parallel, lock-free execution across requests.
 *
 * <p><b>Architecture Metadata:</b></p>
 * <ul>
 *   <li><b>Threading Model:</b> Background Thread - Executes 2-phase Gemini API calls on ChatFutures thread pools</li>
 *   <li><b>Singleton / Scope:</b> Singleton (Static Instance `TranscribeWithGeminiUseCase.INSTANCE`)</li>
 *   <li><b>Architectural Role:</b> Domain Service / UseCase Pipeline Orchestrator</li>
 *   <li><b>Statefulness:</b> Stateless Orchestrator</li>
 * </ul>
 */
public class TranscribeWithGeminiUseCase {

  public static final TranscribeWithGeminiUseCase INSTANCE = new TranscribeWithGeminiUseCase();
  private static final String TAG = "TranscribeWithGeminiUseCase";

  private final Handler mainHandler = HandlerCompat.createAsync(Looper.getMainLooper());

  private Handler getMainHandler() {
    return mainHandler;
  }

  private static class ActiveTrackingCallback implements TranscriptionCallback {
    private final TranscriptionCallback delegate;
    private final GeminiRequestManager.RequestHandle requestHandle;
    private final String cancellationMessage;
    private boolean completed = false;

    public ActiveTrackingCallback(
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

    private synchronized boolean isCompleted() {
      return completed;
    }
  }

  private static class ModelAvailabilityCallback implements TranscriptionCallback {
    private final File sampleFile;
    private final byte[] existingBytes;
    private final List<String> priorityList;
    private final int index;
    private final String modelId;
    private final String apiKey;
    private final TranscriptionCallback callback;
    private final Context context;
    private final String requestId;
    private final GeminiRequestManager.RequestHandle requestHandle;

    public ModelAvailabilityCallback(
        File sampleFile,
        byte[] existingBytes,
        List<String> priorityList,
        int index,
        String modelId,
        String apiKey,
        TranscriptionCallback callback,
        Context context,
        String requestId,
        GeminiRequestManager.RequestHandle requestHandle
    ) {
      this.sampleFile = sampleFile;
      this.existingBytes = existingBytes;
      this.priorityList = priorityList;
      this.index = index;
      this.modelId = modelId;
      this.apiKey = apiKey;
      this.callback = callback;
      this.context = context;
      this.requestId = requestId;
      this.requestHandle = requestHandle;
    }

    @Override
    public void onSuccess(String result) {
      if (TranscribeWithGeminiUseCase.INSTANCE.isRequestCancelled(requestId, callback)) {
        Logger.i(TAG, "Transcription was cancelled during model resolution");
        HandlerCompat.createAsync(Looper.getMainLooper()).post(() -> callback.onError(context.getString(R.string.transcription_cancelled)));
        return;
      }
      HandlerCompat.createAsync(Looper.getMainLooper()).post(() -> {
        if (!TranscribeWithGeminiUseCase.INSTANCE.isRequestCancelled(requestId, callback)) {
          callback.onProgress("MODEL_SELECTED:" + modelId);
        }
      });
      TranscribeWithGeminiUseCase.INSTANCE.submitRequestTask(requestId, requestHandle,
          () -> TranscribeWithGeminiUseCase.INSTANCE.transcribeWithModel(
              sampleFile, existingBytes, modelId, apiKey, priorityList, index, callback, context, requestId),
          callback, context, "Failed to submit transcription task for model " + modelId);
    }

    @Override
    public void onError(String error) {
      if (!TranscribeWithGeminiUseCase.INSTANCE.isRequestCancelled(requestId, callback)) {
        try {
          TranscribeWithGeminiUseCase.INSTANCE.checkNextAndTranscribe(
              sampleFile, existingBytes, priorityList, index + 1, apiKey, callback, context, requestId);
        } catch (RuntimeException e) {
          Logger.e(TAG, "Failed to check the next Gemini model", e);
          HandlerCompat.createAsync(Looper.getMainLooper()).post(
              () -> callback.onError(context.getString(R.string.error_transcription_failed)));
        }
      } else {
        HandlerCompat.createAsync(Looper.getMainLooper()).post(() -> callback.onError(context.getString(R.string.transcription_cancelled)));
      }
    }
  }

  public void execute(File sampleFile, String apiKey, String selectedModel, TranscriptionCallback callback, Context context, String requestId) {
    GeminiRequestManager.RequestHandle requestHandle = GeminiRequestManager.INSTANCE.getOrStartRequest(requestId);
    String reqId = requestHandle.getRequestId();
    String cancellationMessage = context.getString(R.string.transcription_cancelled);
    TranscriptionCallback wrappedCallback = new ActiveTrackingCallback(callback, requestHandle, cancellationMessage);
    GeminiRequestManager.INSTANCE.addCancellationCallback(requestHandle, () ->
        getMainHandler().post(() -> wrappedCallback.onError(cancellationMessage)));

    try {
      if (isRequestCancelled(reqId, wrappedCallback)) {
        Logger.i(TAG, "transcribeWithGemini: Request " + reqId + " was cancelled before start");
        wrappedCallback.onError(cancellationMessage);
        return;
      }

      wrappedCallback.onProgress(context.getString(R.string.transcribing_with_gemini, sampleFile.getName()));

      String cleanKey = apiKey != null ? apiKey.trim() : "";
      if (cleanKey.isEmpty()) {
        getMainHandler().post(() -> wrappedCallback.onError(context.getString(R.string.error_gemini_key_not_found)));
        return;
      }

      String modelToUse = (selectedModel == null || selectedModel.trim().isEmpty()) ? "auto" : selectedModel.trim();

      if ("auto".equals(modelToUse)) {
        List<String> modelsToUse = GeminiApiClient.INSTANCE.getCachedModels(cleanKey);
        if (modelsToUse.isEmpty()) {
          GeminiApiClient.INSTANCE.fetchGeminiModels(cleanKey, requestHandle, models -> {
            if (isRequestCancelled(reqId, wrappedCallback)) {
              wrappedCallback.onError(cancellationMessage);
              return;
            }
            if (models.isEmpty()) {
              wrappedCallback.onError(context.getString(R.string.error_fetching_models, "No models found"));
            } else {
              resolveAutoAndTranscribe(sampleFile, models, cleanKey, wrappedCallback, context, reqId);
            }
          }, error -> {
            if (isRequestCancelled(reqId, wrappedCallback)) {
              wrappedCallback.onError(cancellationMessage);
              return;
            }
            wrappedCallback.onError(context.getString(R.string.error_fetching_models, error));
          });
          return;
        }
        resolveAutoAndTranscribe(sampleFile, modelsToUse, cleanKey, wrappedCallback, context, reqId);
        return;
      }

      wrappedCallback.onProgress("MODEL_SELECTED:" + modelToUse);
      submitRequestTask(reqId, requestHandle,
          () -> transcribeWithModel(sampleFile, null, modelToUse, cleanKey, null, -1, wrappedCallback, context, reqId),
          wrappedCallback, context, "Failed to submit Gemini transcription task");
    } catch (RuntimeException e) {
      Logger.e(TAG, "Failed to start Gemini transcription", e);
      getMainHandler().post(() -> wrappedCallback.onError(context.getString(R.string.error_transcription_failed)));
    }
  }

  private void resolveAutoAndTranscribe(File sampleFile, List<String> models, String apiKey, TranscriptionCallback callback, Context context, String requestId) {
    try {
      List<String> selectableModels = GeminiModelCatalog.INSTANCE.getSelectableModelIds(models);
      List<String> priorityList = GeminiModelFallbackPolicy.INSTANCE.getPrioritizedModels(selectableModels);
      checkNextAndTranscribe(sampleFile, null, priorityList, 0, apiKey, callback, context, requestId);
    } catch (RuntimeException e) {
      Logger.e(TAG, "Failed to resolve available Gemini models", e);
      getMainHandler().post(() -> callback.onError(context.getString(R.string.error_transcription_failed)));
    }
  }

  private void checkNextAndTranscribe(File sampleFile, byte[] existingBytes, List<String> priorityList, int index, String apiKey, TranscriptionCallback callback, Context context, String requestId) {
    if (isRequestCancelled(requestId, callback)) {
      callback.onError(context.getString(R.string.transcription_cancelled));
      return;
    }
    if (index >= priorityList.size()) {
      getMainHandler().post(() -> callback.onError(context.getString(R.string.error_no_suitable_model)));
      return;
    }

    String modelId = priorityList.get(index);
    try {
      GeminiRequestManager.RequestHandle requestHandle = getRequestHandle(requestId, callback);
      GeminiApiClient.INSTANCE.checkModelAvailability(modelId, apiKey, requestHandle,
          new ModelAvailabilityCallback(
              sampleFile, existingBytes, priorityList, index, modelId, apiKey, callback, context, requestId, requestHandle));
    } catch (RuntimeException e) {
      Logger.e(TAG, "Failed to check Gemini model availability", e);
      getMainHandler().post(() -> callback.onError(context.getString(R.string.error_transcription_failed)));
    }
  }

  private void submitRequestTask(
      String requestId,
      GeminiRequestManager.RequestHandle requestHandle,
      Runnable task,
      TranscriptionCallback callback,
      Context context,
      String logMessage
  ) {
    AtomicReference<Future<?>> taskReference = new AtomicReference<>();
    try {
      Future<?> submittedTask = App.getInstance().getExecutorService().submit(() -> {
        try {
          if (isRequestCancelled(requestId, callback)) {
            callback.onError(context.getString(R.string.transcription_cancelled));
            return;
          }
          task.run();
        } catch (RuntimeException e) {
          Logger.e(TAG, logMessage, e);
          getMainHandler().post(() -> callback.onError(context.getString(R.string.error_transcription_failed)));
        } finally {
          Future<?> currentTask = taskReference.get();
          if (currentTask != null) {
            GeminiRequestManager.INSTANCE.untrackTask(requestHandle, currentTask);
          }
        }
      });
      taskReference.set(submittedTask);
      GeminiRequestManager.INSTANCE.trackTask(requestHandle, submittedTask);
      if (submittedTask.isDone()) {
        GeminiRequestManager.INSTANCE.untrackTask(requestHandle, submittedTask);
      }
    } catch (RuntimeException e) {
      Logger.e(TAG, logMessage, e);
      getMainHandler().post(() -> callback.onError(context.getString(R.string.error_transcription_failed)));
    }
  }

  private boolean isRequestCancelled(String requestId, TranscriptionCallback callback) {
    if (callback instanceof ActiveTrackingCallback) {
      ActiveTrackingCallback activeCallback = (ActiveTrackingCallback) callback;
      return activeCallback.requestHandle.isCancelled() || activeCallback.isCompleted();
    }
    return GeminiRequestManager.INSTANCE.isCancelled(requestId);
  }

  private GeminiRequestManager.RequestHandle getRequestHandle(String requestId, TranscriptionCallback callback) {
    if (callback instanceof ActiveTrackingCallback) {
      return ((ActiveTrackingCallback) callback).requestHandle;
    }
    return GeminiRequestManager.INSTANCE.getOrStartRequest(requestId);
  }

  private void transcribeWithModel(File sampleFile, byte[] existingBytes, String modelId, String apiKey, List<String> priorityList, int index, TranscriptionCallback callback, Context context, String requestId) {
    if (isRequestCancelled(requestId, callback)) {
      Logger.i(TAG, "transcribeWithModel cancelled before start");
      getMainHandler().post(() -> callback.onError(context.getString(R.string.transcription_cancelled)));
      return;
    }

    try {
      byte[] fileBytes = existingBytes != null ? existingBytes : Files.readAllBytes(sampleFile.toPath());
      ChatFutures chat = GeminiApiClient.INSTANCE.createChatSession(modelId, apiKey);

      getMainHandler().post(() -> callback.onProgress(
          context.getString(R.string.transcribing_with_gemini, sampleFile.getName())));

      if (FileUtils.isImageFile(sampleFile.getName())) {
        executeImageDescriptionPhase(chat, sampleFile, fileBytes, modelId, apiKey, priorityList, index, callback, context, requestId);
      } else if (FileUtils.isTextFile(sampleFile.getName())) {
        executeTextSummaryPhase(chat, sampleFile, fileBytes, modelId, apiKey, priorityList, index, callback, context, requestId);
      } else {
        executeTranscriptionPhase(chat, sampleFile, fileBytes, modelId, apiKey, priorityList, index, callback, context, requestId);
      }
    } catch (OutOfMemoryError e) {
      Logger.e(TAG, "Out of memory reading file for Gemini", e);
      if (isRequestCancelled(requestId, callback)) {
        getMainHandler().post(() -> callback.onError(context.getString(R.string.transcription_cancelled)));
        return;
      }
      getMainHandler().post(() -> callback.onError("OUT_OF_MEMORY"));
    } catch (Throwable t) {
      Logger.e(TAG, "Failed to read file or initialize Gemini stream", t);
      if (isRequestCancelled(requestId, callback)) {
        getMainHandler().post(() -> callback.onError(context.getString(R.string.transcription_cancelled)));
        return;
      }
      getMainHandler().post(() -> callback.onError(context.getString(R.string.error_failed_to_read_audio)));
    }
  }

  private void executeImageDescriptionPhase(ChatFutures chat, File sampleFile, byte[] fileBytes, String modelId, String apiKey, List<String> priorityList, int index, TranscriptionCallback callback, Context context, String requestId) {
    String mimeType = FileUtils.getMimeType(sampleFile);
    String imageMimeType = (mimeType != null && mimeType.startsWith("image/")) ? mimeType : "image/jpeg";
    Content content = new Content.Builder()
        .addText(GeminiPromptRepository.INSTANCE.getImageDescriptionPrompt(context))
        .addBlob(imageMimeType, fileBytes)
        .build();

    ListenableFuture<GenerateContentResponse> future = chat.sendMessage(content);
    GeminiRequestManager.INSTANCE.trackFuture(getRequestHandle(requestId, callback), future);
    if (isRequestCancelled(requestId, callback)) {
      GeminiRequestManager.INSTANCE.untrackFuture(getRequestHandle(requestId, callback), future);
      future.cancel(true);
      getMainHandler().post(() -> callback.onError(context.getString(R.string.transcription_cancelled)));
      return;
    }

    Futures.addCallback(future, new FutureCallback<GenerateContentResponse>() {
      @Override
      public void onSuccess(GenerateContentResponse response) {
        GeminiRequestManager.INSTANCE.untrackFuture(getRequestHandle(requestId, callback), future);
        if (isRequestCancelled(requestId, callback)) {
          getMainHandler().post(() -> callback.onError(context.getString(R.string.transcription_cancelled)));
          return;
        }
        String descriptionText;
        try {
          descriptionText = response.getText() != null ? response.getText() : "";
        } catch (Throwable t) {
          handleGeminiFailure(future, modelId, t, "image description", priorityList, index, sampleFile, fileBytes, apiKey, callback, context, requestId);
          return;
        }
        deliverSingleKeyResult("Description", descriptionText, callback);
      }

      @Override
      public void onFailure(Throwable t) {
        handleGeminiFailure(future, modelId, t, "image description", priorityList, index, sampleFile, fileBytes, apiKey, callback, context, requestId);
      }
    }, App.getInstance().getExecutorService());
  }

  private void executeTextSummaryPhase(ChatFutures chat, File sampleFile, byte[] fileBytes, String modelId, String apiKey, List<String> priorityList, int index, TranscriptionCallback callback, Context context, String requestId) {
    String textContentStr = new String(fileBytes, StandardCharsets.UTF_8);
    Content content = new Content.Builder()
        .addText(GeminiPromptRepository.INSTANCE.getTextSummaryPrompt(context) + "\n\n" + textContentStr)
        .build();

    ListenableFuture<GenerateContentResponse> future = chat.sendMessage(content);
    GeminiRequestManager.INSTANCE.trackFuture(getRequestHandle(requestId, callback), future);
    if (isRequestCancelled(requestId, callback)) {
      GeminiRequestManager.INSTANCE.untrackFuture(getRequestHandle(requestId, callback), future);
      future.cancel(true);
      getMainHandler().post(() -> callback.onError(context.getString(R.string.transcription_cancelled)));
      return;
    }

    Futures.addCallback(future, new FutureCallback<GenerateContentResponse>() {
      @Override
      public void onSuccess(GenerateContentResponse response) {
        GeminiRequestManager.INSTANCE.untrackFuture(getRequestHandle(requestId, callback), future);
        if (isRequestCancelled(requestId, callback)) {
          getMainHandler().post(() -> callback.onError(context.getString(R.string.transcription_cancelled)));
          return;
        }
        String summaryText;
        try {
          summaryText = response.getText() != null ? response.getText() : "";
        } catch (Throwable t) {
          handleGeminiFailure(future, modelId, t, "text summary", priorityList, index, sampleFile, fileBytes, apiKey, callback, context, requestId);
          return;
        }
        deliverSingleKeyResult("Summary", summaryText, callback);
      }

      @Override
      public void onFailure(Throwable t) {
        handleGeminiFailure(future, modelId, t, "text summary", priorityList, index, sampleFile, fileBytes, apiKey, callback, context, requestId);
      }
    }, App.getInstance().getExecutorService());
  }

  private void executeTranscriptionPhase(ChatFutures chat, File sampleFile, byte[] fileBytes, String modelId, String apiKey, List<String> priorityList, int index, TranscriptionCallback callback, Context context, String requestId) {
    Content content1 = new Content.Builder()
        .addText(GeminiPromptRepository.INSTANCE.getTranscriptionPrompt(context))
        .addBlob(FileUtils.getMimeType(sampleFile), fileBytes)
        .build();

    ListenableFuture<GenerateContentResponse> future1 = chat.sendMessage(content1);
    GeminiRequestManager.INSTANCE.trackFuture(getRequestHandle(requestId, callback), future1);
    if (isRequestCancelled(requestId, callback)) {
      GeminiRequestManager.INSTANCE.untrackFuture(getRequestHandle(requestId, callback), future1);
      future1.cancel(true);
      getMainHandler().post(() -> callback.onError(context.getString(R.string.transcription_cancelled)));
      return;
    }

    Futures.addCallback(future1, new FutureCallback<GenerateContentResponse>() {
      @Override
      public void onSuccess(GenerateContentResponse response1) {
        GeminiRequestManager.INSTANCE.untrackFuture(getRequestHandle(requestId, callback), future1);
        String transcriptionText;
        try {
          transcriptionText = response1.getText() != null ? response1.getText() : "";
        } catch (Throwable t) {
          handleGeminiFailure(future1, modelId, t, "transcription", priorityList, index, sampleFile, fileBytes, apiKey, callback, context, requestId);
          return;
        }

        if (isRequestCancelled(requestId, callback)) {
          getMainHandler().post(() -> callback.onError(context.getString(R.string.transcription_cancelled)));
          return;
        }

        try {
          App app = App.getInstance();
          boolean summaryEnabled = app == null || app.getSettingsManager() == null || app.getSettingsManager().isGeminiSummaryEnabled();
          if (!summaryEnabled) {
            deliverResult(transcriptionText, null, callback);
            return;
          }

          executeSummaryPhase(chat, transcriptionText, modelId, callback, context, requestId);
        } catch (Throwable t) {
          Logger.e(TAG, "Error executing summary phase", t);
          if (isRequestCancelled(requestId, callback)) {
            getMainHandler().post(() -> callback.onError(context.getString(R.string.transcription_cancelled)));
          } else {
            deliverResult(transcriptionText, null, callback);
          }
        }
      }

      @Override
      public void onFailure(Throwable t) {
        handleGeminiFailure(future1, modelId, t, "transcription", priorityList, index, sampleFile, fileBytes, apiKey, callback, context, requestId);
      }
    }, App.getInstance().getExecutorService());
  }

  private void executeSummaryPhase(ChatFutures chat, String transcriptionText, String modelId, TranscriptionCallback callback, Context context, String requestId) {
    getMainHandler().post(() -> callback.onProgress("Generating summary..."));

    String summaryPrompt = GeminiPromptRepository.INSTANCE.getSummaryPrompt(context);

    Content content2 = new Content.Builder()
        .addText(summaryPrompt)
        .build();

    ListenableFuture<GenerateContentResponse> future2 = chat.sendMessage(content2);
    GeminiRequestManager.INSTANCE.trackFuture(getRequestHandle(requestId, callback), future2);
    if (isRequestCancelled(requestId, callback)) {
      GeminiRequestManager.INSTANCE.untrackFuture(getRequestHandle(requestId, callback), future2);
      future2.cancel(true);
      getMainHandler().post(() -> callback.onError(context.getString(R.string.transcription_cancelled)));
      return;
    }

    Futures.addCallback(future2, new FutureCallback<GenerateContentResponse>() {
      @Override
      public void onSuccess(GenerateContentResponse response2) {
        GeminiRequestManager.INSTANCE.untrackFuture(getRequestHandle(requestId, callback), future2);
        if (isRequestCancelled(requestId, callback)) {
          getMainHandler().post(() -> callback.onError(context.getString(R.string.transcription_cancelled)));
          return;
        }
        String summaryText = null;
        try {
          summaryText = response2.getText() != null ? response2.getText() : "";
        } catch (Throwable t) {
          Logger.w(TAG, "Failed to extract summary text from response for model " + modelId + ": " + t.getMessage());
        }
        deliverResult(transcriptionText, summaryText, callback);
      }

      @Override
      public void onFailure(Throwable t) {
        GeminiRequestManager.INSTANCE.untrackFuture(getRequestHandle(requestId, callback), future2);
        if (isRequestCancelled(requestId, callback) || t instanceof CancellationException || (t != null && t.getCause() instanceof CancellationException)) {
          Logger.i(TAG, "Gemini summary generation was cancelled");
          getMainHandler().post(() -> callback.onError(context.getString(R.string.transcription_cancelled)));
          return;
        }
        Logger.w(TAG, "Gemini summary generation failed for model " + modelId + ", falling back to transcription only: " + t.getMessage());
        deliverResult(transcriptionText, null, callback);
      }
    }, App.getInstance().getExecutorService());
  }

  private void handleGeminiFailure(ListenableFuture<?> future, String modelId, Throwable t, String phase,
                                   List<String> priorityList, int index, File sampleFile, byte[] fileBytes, String apiKey,
                                   TranscriptionCallback callback, Context context, String requestId) {
    GeminiRequestManager.INSTANCE.untrackFuture(getRequestHandle(requestId, callback), future);
    Logger.e(TAG, "Gemini " + phase + " failed for model " + modelId, t);

    if (isRequestCancelled(requestId, callback) || t instanceof CancellationException || (t != null && t.getCause() instanceof CancellationException)) {
      Logger.i(TAG, "Gemini " + phase + " was cancelled for model " + modelId);
      getMainHandler().post(() -> callback.onError(context.getString(R.string.transcription_cancelled)));
      return;
    }

    if (!isRequestCancelled(requestId, callback) && priorityList != null && index >= 0 && (index + 1) < priorityList.size() && GeminiModelFallbackPolicy.INSTANCE.isQuotaOrRateLimitError(t)) {
      Logger.w(TAG, "Gemini model " + modelId + " failed due to quota/rate-limit/503 error. Trying next model in priority list...");
      checkNextAndTranscribe(sampleFile, fileBytes, priorityList, index + 1, apiKey, callback, context, requestId);
      return;
    }

    String message = t != null ? t.getMessage() : "";
    String handledError = GeminiModelFallbackPolicy.INSTANCE.getGeminiErrorMessage(message, modelId, context);
    if (handledError != null) {
      getMainHandler().post(() -> callback.onError(handledError));
    } else {
      getMainHandler().post(() -> callback.onError(context.getString(R.string.error_gemini_general, message)));
    }
  }

  private void deliverSingleKeyResult(String key, String value, TranscriptionCallback callback) {
    try {
      JSONObject jsonOutput = new JSONObject();
      if (value != null && !value.isEmpty()) {
        jsonOutput.put(key, value);
      }
      String resultString = jsonOutput.toString(2);
      getMainHandler().post(() -> callback.onSuccess(resultString));
    } catch (Exception e) {
      Logger.e(TAG, "Error building JSON output for Gemini " + key, e);
      getMainHandler().post(() -> callback.onError("Error creating JSON result: " + e.getMessage()));
    }
  }

  private void deliverResult(String transcription, String summary, TranscriptionCallback callback) {
    try {
      JSONObject jsonOutput = new JSONObject();
      jsonOutput.put("Transcription", transcription);
      if (summary != null && !summary.isEmpty()) {
        jsonOutput.put("Summary", summary);
      }

      String resultString = jsonOutput.toString(2);
      getMainHandler().post(() -> callback.onSuccess(resultString));
    } catch (Exception e) {
      Logger.e(TAG, "Error building JSON output for Gemini transcription", e);
      getMainHandler().post(() -> callback.onError("Error creating JSON result: " + e.getMessage()));
    }
  }
}
