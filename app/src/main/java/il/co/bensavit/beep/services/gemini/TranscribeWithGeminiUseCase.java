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
    private final String requestId;
    private boolean completed = false;

    public ActiveTrackingCallback(TranscriptionCallback delegate, String requestId) {
      this.delegate = delegate;
      this.requestId = requestId;
    }

    @Override
    public void onProgress(String message) {
      if (delegate != null) delegate.onProgress(message);
    }

    @Override
    public synchronized void onSuccess(String result) {
      if (!completed) {
        completed = true;
        GeminiRequestManager.INSTANCE.finishRequest(requestId);
        if (delegate != null) delegate.onSuccess(result);
      }
    }

    @Override
    public synchronized void onError(String error) {
      if (!completed) {
        completed = true;
        GeminiRequestManager.INSTANCE.finishRequest(requestId);
        if (delegate != null) delegate.onError(error);
      }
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

    public ModelAvailabilityCallback(File sampleFile, byte[] existingBytes, List<String> priorityList, int index, String modelId, String apiKey, TranscriptionCallback callback, Context context, String requestId) {
      this.sampleFile = sampleFile;
      this.existingBytes = existingBytes;
      this.priorityList = priorityList;
      this.index = index;
      this.modelId = modelId;
      this.apiKey = apiKey;
      this.callback = callback;
      this.context = context;
      this.requestId = requestId;
    }

    @Override
    public void onSuccess(String result) {
      if (GeminiRequestManager.INSTANCE.isCancelled(requestId)) {
        Logger.i(TAG, "Transcription was cancelled during model resolution");
        HandlerCompat.createAsync(Looper.getMainLooper()).post(() -> callback.onError(context.getString(R.string.transcription_cancelled)));
        return;
      }
      HandlerCompat.createAsync(Looper.getMainLooper()).post(() -> callback.onProgress("MODEL_SELECTED:" + modelId));
      Runnable task = () -> TranscribeWithGeminiUseCase.INSTANCE.transcribeWithModel(sampleFile, existingBytes, modelId, apiKey, priorityList, index, callback, context, requestId);
      try {
        App.getInstance().getExecutorService().execute(task);
      } catch (Throwable t) {
        Logger.e(TAG, "Failed to submit transcription task for model " + modelId, t);
        HandlerCompat.createAsync(Looper.getMainLooper()).post(() -> {
          String errStr = GeminiRequestManager.INSTANCE.isCancelled(requestId) ? context.getString(R.string.transcription_cancelled) : context.getString(R.string.error_transcription_failed);
          callback.onError(errStr);
        });
      }
    }

    @Override
    public void onError(String error) {
      if (!GeminiRequestManager.INSTANCE.isCancelled(requestId)) {
        TranscribeWithGeminiUseCase.INSTANCE.checkNextAndTranscribe(sampleFile, existingBytes, priorityList, index + 1, apiKey, callback, context, requestId);
      } else {
        HandlerCompat.createAsync(Looper.getMainLooper()).post(() -> callback.onError(context.getString(R.string.transcription_cancelled)));
      }
    }
  }

  public void execute(File sampleFile, String apiKey, String selectedModel, TranscriptionCallback callback, Context context, String requestId) {
    String reqId = GeminiRequestManager.INSTANCE.startRequest(requestId);
    if (GeminiRequestManager.INSTANCE.isCancelled(reqId)) {
      Logger.i(TAG, "transcribeWithGemini: Request " + reqId + " was cancelled before start");
      GeminiRequestManager.INSTANCE.finishRequest(reqId);
      if (callback != null) {
        getMainHandler().post(() -> callback.onError(context.getString(R.string.transcription_cancelled)));
      }
      return;
    }

    TranscriptionCallback wrappedCallback = new ActiveTrackingCallback(callback, reqId);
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
        GeminiApiClient.INSTANCE.fetchGeminiModels(cleanKey, models -> {
          if (GeminiRequestManager.INSTANCE.isCancelled(reqId)) {
            wrappedCallback.onError(context.getString(R.string.transcription_cancelled));
            return;
          }
          if (models.isEmpty()) {
            wrappedCallback.onError(context.getString(R.string.error_fetching_models, "No models found"));
          } else {
            resolveAutoAndTranscribe(sampleFile, models, cleanKey, wrappedCallback, context, reqId);
          }
        }, error -> {
          if (GeminiRequestManager.INSTANCE.isCancelled(reqId)) {
            wrappedCallback.onError(context.getString(R.string.transcription_cancelled));
            return;
          }
          wrappedCallback.onError(context.getString(R.string.error_fetching_models, error));
        });
        return;
      } else {
        resolveAutoAndTranscribe(sampleFile, modelsToUse, cleanKey, wrappedCallback, context, reqId);
        return;
      }
    }

    wrappedCallback.onProgress("MODEL_SELECTED:" + modelToUse);
    Runnable task = () -> transcribeWithModel(sampleFile, null, modelToUse, cleanKey, null, -1, wrappedCallback, context, reqId);
    try {
      App.getInstance().getExecutorService().execute(task);
    } catch (Throwable t) {
      Logger.e(TAG, "Failed to submit transcription task", t);
      getMainHandler().post(() -> wrappedCallback.onError(context.getString(R.string.error_transcription_failed)));
    }
  }

  private void resolveAutoAndTranscribe(File sampleFile, List<String> models, String apiKey, TranscriptionCallback callback, Context context, String requestId) {
    List<String> priorityList = GeminiModelFallbackPolicy.INSTANCE.getPrioritizedModels(models);
    checkNextAndTranscribe(sampleFile, null, priorityList, 0, apiKey, callback, context, requestId);
  }

  private void checkNextAndTranscribe(File sampleFile, byte[] existingBytes, List<String> priorityList, int index, String apiKey, TranscriptionCallback callback, Context context, String requestId) {
    if (index >= priorityList.size()) {
      getMainHandler().post(() -> callback.onError(context.getString(R.string.error_no_suitable_model)));
      return;
    }

    String modelId = priorityList.get(index);
    GeminiApiClient.INSTANCE.checkModelAvailability(modelId, apiKey, new ModelAvailabilityCallback(sampleFile, existingBytes, priorityList, index, modelId, apiKey, callback, context, requestId));
  }

  private void transcribeWithModel(File sampleFile, byte[] existingBytes, String modelId, String apiKey, List<String> priorityList, int index, TranscriptionCallback callback, Context context, String requestId) {
    if (GeminiRequestManager.INSTANCE.isCancelled(requestId)) {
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
      if (GeminiRequestManager.INSTANCE.isCancelled(requestId)) {
        getMainHandler().post(() -> callback.onError(context.getString(R.string.transcription_cancelled)));
        return;
      }
      getMainHandler().post(() -> callback.onError("OUT_OF_MEMORY"));
    } catch (Throwable t) {
      Logger.e(TAG, "Failed to read file or initialize Gemini stream", t);
      if (GeminiRequestManager.INSTANCE.isCancelled(requestId)) {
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
    GeminiRequestManager.INSTANCE.trackFuture(requestId, future);
    if (GeminiRequestManager.INSTANCE.isCancelled(requestId)) {
      GeminiRequestManager.INSTANCE.untrackFuture(requestId, future);
      future.cancel(true);
      getMainHandler().post(() -> callback.onError(context.getString(R.string.transcription_cancelled)));
      return;
    }

    Futures.addCallback(future, new FutureCallback<GenerateContentResponse>() {
      @Override
      public void onSuccess(GenerateContentResponse response) {
        GeminiRequestManager.INSTANCE.untrackFuture(requestId, future);
        if (GeminiRequestManager.INSTANCE.isCancelled(requestId)) {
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
    GeminiRequestManager.INSTANCE.trackFuture(requestId, future);
    if (GeminiRequestManager.INSTANCE.isCancelled(requestId)) {
      GeminiRequestManager.INSTANCE.untrackFuture(requestId, future);
      future.cancel(true);
      getMainHandler().post(() -> callback.onError(context.getString(R.string.transcription_cancelled)));
      return;
    }

    Futures.addCallback(future, new FutureCallback<GenerateContentResponse>() {
      @Override
      public void onSuccess(GenerateContentResponse response) {
        GeminiRequestManager.INSTANCE.untrackFuture(requestId, future);
        if (GeminiRequestManager.INSTANCE.isCancelled(requestId)) {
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
    GeminiRequestManager.INSTANCE.trackFuture(requestId, future1);
    if (GeminiRequestManager.INSTANCE.isCancelled(requestId)) {
      GeminiRequestManager.INSTANCE.untrackFuture(requestId, future1);
      future1.cancel(true);
      getMainHandler().post(() -> callback.onError(context.getString(R.string.transcription_cancelled)));
      return;
    }

    Futures.addCallback(future1, new FutureCallback<GenerateContentResponse>() {
      @Override
      public void onSuccess(GenerateContentResponse response1) {
        GeminiRequestManager.INSTANCE.untrackFuture(requestId, future1);
        String transcriptionText;
        try {
          transcriptionText = response1.getText() != null ? response1.getText() : "";
        } catch (Throwable t) {
          handleGeminiFailure(future1, modelId, t, "transcription", priorityList, index, sampleFile, fileBytes, apiKey, callback, context, requestId);
          return;
        }

        if (GeminiRequestManager.INSTANCE.isCancelled(requestId)) {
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
          if (GeminiRequestManager.INSTANCE.isCancelled(requestId)) {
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
    GeminiRequestManager.INSTANCE.trackFuture(requestId, future2);
    if (GeminiRequestManager.INSTANCE.isCancelled(requestId)) {
      GeminiRequestManager.INSTANCE.untrackFuture(requestId, future2);
      future2.cancel(true);
      getMainHandler().post(() -> callback.onError(context.getString(R.string.transcription_cancelled)));
      return;
    }

    Futures.addCallback(future2, new FutureCallback<GenerateContentResponse>() {
      @Override
      public void onSuccess(GenerateContentResponse response2) {
        GeminiRequestManager.INSTANCE.untrackFuture(requestId, future2);
        if (GeminiRequestManager.INSTANCE.isCancelled(requestId)) {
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
        GeminiRequestManager.INSTANCE.untrackFuture(requestId, future2);
        if (GeminiRequestManager.INSTANCE.isCancelled(requestId) || t instanceof CancellationException || (t != null && t.getCause() instanceof CancellationException)) {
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
    GeminiRequestManager.INSTANCE.untrackFuture(requestId, future);
    Logger.e(TAG, "Gemini " + phase + " failed for model " + modelId, t);

    if (GeminiRequestManager.INSTANCE.isCancelled(requestId) || t instanceof CancellationException || (t != null && t.getCause() instanceof CancellationException)) {
      Logger.i(TAG, "Gemini " + phase + " was cancelled for model " + modelId);
      getMainHandler().post(() -> callback.onError(context.getString(R.string.transcription_cancelled)));
      return;
    }

    if (!GeminiRequestManager.INSTANCE.isCancelled(requestId) && priorityList != null && index >= 0 && (index + 1) < priorityList.size() && GeminiModelFallbackPolicy.INSTANCE.isQuotaOrRateLimitError(t)) {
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
