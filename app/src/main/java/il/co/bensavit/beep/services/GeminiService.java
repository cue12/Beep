package il.co.bensavit.beep.services;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;

import androidx.core.os.HandlerCompat;

import il.co.bensavit.beep.R;
import il.co.bensavit.beep.app.App;
import il.co.bensavit.beep.utils.Logger;

import com.google.ai.client.generativeai.GenerativeModel;
import com.google.ai.client.generativeai.java.ChatFutures;
import com.google.ai.client.generativeai.java.GenerativeModelFutures;
import com.google.ai.client.generativeai.type.Content;
import com.google.ai.client.generativeai.type.GenerateContentResponse;
import com.google.common.util.concurrent.FutureCallback;
import com.google.common.util.concurrent.Futures;
import com.google.common.util.concurrent.ListenableFuture;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Scanner;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CancellationException;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Consumer;

/**
 * Service for managing online Google Gemini AI model fetching, API key testing, and cloud audio transcription.
 */
public class GeminiService {

  public static final GeminiService INSTANCE = new GeminiService();
  private static final String TAG = "GeminiService";
  private static final String GEMINI_MODEL_PREFIX = "models/";

  private final Handler mainHandler = HandlerCompat.createAsync(Looper.getMainLooper());
  private final Map<String, Set<ListenableFuture<GenerateContentResponse>>> requestFuturesMap = new ConcurrentHashMap<>();
  private final Set<String> activeRequestIds = Collections.newSetFromMap(new ConcurrentHashMap<>());
  private final Set<String> cancelledRequestIds = Collections.newSetFromMap(new ConcurrentHashMap<>());

  private synchronized void trackFuture(String requestId, ListenableFuture<GenerateContentResponse> future) {
    if (requestId == null || future == null) return;
    if (isCancelled(requestId)) {
      future.cancel(true);
      return;
    }
    requestFuturesMap.compute(requestId, (k, existingSet) -> {
      Set<ListenableFuture<GenerateContentResponse>> set = existingSet != null ? existingSet : Collections.newSetFromMap(new ConcurrentHashMap<>());
      set.add(future);
      return set;
    });
  }

  private synchronized void untrackFuture(String requestId, ListenableFuture<?> future) {
    if (requestId == null || future == null) return;
    requestFuturesMap.computeIfPresent(requestId, (k, set) -> {
      set.remove(future);
      return set.isEmpty() ? null : set;
    });
  }

  private volatile String cachedApiKey = null;
  private volatile List<String> cachedGeminiModels = Collections.emptyList();

  private Handler getMainHandler() {
    return mainHandler;
  }

  private class ActiveTrackingCallback implements TranscriptionCallback {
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
        finishRequest(requestId);
        if (delegate != null) delegate.onSuccess(result);
      }
    }

    @Override
    public synchronized void onError(String error) {
      if (!completed) {
        completed = true;
        finishRequest(requestId);
        if (delegate != null) delegate.onError(error);
      }
    }
  }

  private class ModelAvailabilityCallback implements TranscriptionCallback {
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
      if (isCancelled(requestId)) {
        Logger.i(TAG, "Transcription was cancelled during model resolution");
        getMainHandler().post(() -> callback.onError(context.getString(R.string.transcription_cancelled)));
        return;
      }
      getMainHandler().post(() -> callback.onProgress("MODEL_SELECTED:" + modelId));
      try {
        App.getInstance().getExecutorService().execute(() -> transcribeWithModel(sampleFile, existingBytes, modelId, apiKey, priorityList, index, callback, context, requestId));
      } catch (Throwable t) {
        Logger.e(TAG, "Failed to submit transcription task for model " + modelId, t);
        getMainHandler().post(() -> {
          String errStr = isCancelled(requestId) ? context.getString(R.string.transcription_cancelled) : context.getString(R.string.error_transcription_failed);
          callback.onError(errStr);
        });
      }
    }

    @Override
    public void onError(String error) {
      if (!isCancelled(requestId)) {
        checkNextAndTranscribe(sampleFile, existingBytes, priorityList, index + 1, apiKey, callback, context, requestId);
      } else {
        getMainHandler().post(() -> callback.onError(context.getString(R.string.transcription_cancelled)));
      }
    }
  }

  public synchronized boolean isBusy() {
    return !activeRequestIds.isEmpty() || !requestFuturesMap.isEmpty();
  }

  public synchronized String startRequest() {
    String requestId = UUID.randomUUID().toString();
    activeRequestIds.add(requestId);
    cancelledRequestIds.remove(requestId);
    return requestId;
  }

  public synchronized void finishRequest(String requestId) {
    if (requestId != null) {
      activeRequestIds.remove(requestId);
      requestFuturesMap.remove(requestId);
    }
  }

  public boolean isCancelled(String requestId) {
    return requestId != null && cancelledRequestIds.contains(requestId);
  }

  public synchronized void cancelRequest(String requestId) {
    if (requestId != null) {
      cancelledRequestIds.add(requestId);
      Set<ListenableFuture<GenerateContentResponse>> futures = requestFuturesMap.remove(requestId);
      if (futures != null) {
        for (ListenableFuture<GenerateContentResponse> future : futures) {
          if (future != null) {
            future.cancel(true);
          }
        }
      }
    }
  }

  public synchronized void stopCurrentTranscription() {
    cancelledRequestIds.addAll(activeRequestIds);
    if (!requestFuturesMap.isEmpty()) {
      Logger.i(TAG, "Cancelling active Gemini futures for all requests");
      for (Set<ListenableFuture<GenerateContentResponse>> futures : requestFuturesMap.values()) {
        if (futures != null) {
          for (ListenableFuture<GenerateContentResponse> future : futures) {
            if (future != null) {
              future.cancel(true);
            }
          }
        }
      }
      requestFuturesMap.clear();
    }
  }

  public synchronized void release() {
    stopCurrentTranscription();
    activeRequestIds.clear();
    cancelledRequestIds.clear();
    cachedApiKey = null;
    cachedGeminiModels = Collections.emptyList();
  }

  public void checkModelAvailability(String modelId, String apiKey, TranscriptionCallback callback) {
    if (apiKey == null || apiKey.trim().isEmpty()) {
      getMainHandler().post(() -> callback.onError(modelId));
      return;
    }

    if ("auto".equalsIgnoreCase(modelId)) {
      getMainHandler().post(() -> callback.onSuccess(modelId));
      return;
    }

    String cleanKey = apiKey.trim();
    String cleanId = modelId.startsWith(GEMINI_MODEL_PREFIX) ? modelId.replace(GEMINI_MODEL_PREFIX, "") : modelId;

    List<String> modelsToUse = getCachedModels(cleanKey);

    if (!modelsToUse.isEmpty()) {
      boolean containsModel = modelsToUse.contains(cleanId);
      getMainHandler().post(() -> {
        if (containsModel) {
          callback.onSuccess(modelId);
        } else {
          Logger.w(TAG, "Model " + modelId + " is not in the cached available models list");
          callback.onError(modelId);
        }
      });
      return;
    }

    fetchGeminiModels(cleanKey, models -> {
      if (models != null && models.contains(cleanId)) {
        callback.onSuccess(modelId);
      } else {
        Logger.w(TAG, "Model " + modelId + " not found in fetched Gemini models list");
        callback.onError(modelId);
      }
    }, error -> {
      Logger.w(TAG, "Failed to fetch models during availability check for " + modelId + ": " + error);
      callback.onError(modelId);
    });
  }

  public void testApiKey(Context context, String apiKey, Consumer<String> onSuccess, Consumer<String> onError) {
    final Context ctx = context != null ? context.getApplicationContext() : App.getInstance();
    if (apiKey == null || apiKey.trim().isEmpty()) {
      if (onError != null) {
        String errorMsg = ctx != null ? ctx.getString(R.string.error_gemini_key_not_found) : "API key is empty";
        getMainHandler().post(() -> onError.accept(errorMsg));
      }
      return;
    }
    String cleanKey = apiKey.trim();

    fetchGeminiModels(cleanKey, models -> {
      if (models == null || models.isEmpty()) {
        if (onError != null) {
          String errorMsg = ctx != null ? ctx.getString(R.string.error_fetching_models, "No models found") : "No models found";
          onError.accept(errorMsg);
        }
      } else if (onSuccess != null) {
        onSuccess.accept("API Key is valid!");
      }
    }, error -> {
      if (onError != null) {
        onError.accept(error);
      }
    });
  }

  public void transcribeWithGemini(File sampleFile, String apiKey, String selectedModel, TranscriptionCallback callback, Context context) {
    String requestId = startRequest();
    transcribeWithGemini(sampleFile, apiKey, selectedModel, callback, context, requestId);
  }

  public void transcribeWithGemini(File sampleFile, String apiKey, String selectedModel, TranscriptionCallback callback, Context context, String requestId) {
    synchronized (this) {
      if (requestId != null) {
        activeRequestIds.add(requestId);
        cancelledRequestIds.remove(requestId);
      }
    }
    TranscriptionCallback wrappedCallback = new ActiveTrackingCallback(callback, requestId);

    wrappedCallback.onProgress(context.getString(R.string.transcribing_with_gemini, sampleFile.getName()));

    String cleanKey = apiKey != null ? apiKey.trim() : "";
    if (cleanKey.isEmpty()) {
      getMainHandler().post(() -> wrappedCallback.onError(context.getString(R.string.error_gemini_key_not_found)));
      return;
    }

    String modelToUse = (selectedModel == null || selectedModel.trim().isEmpty()) ? "auto" : selectedModel.trim();

    if ("auto".equals(modelToUse)) {
      List<String> modelsToUse = getCachedModels(cleanKey);
      if (modelsToUse.isEmpty()) {
        fetchGeminiModels(cleanKey, models -> {
          if (isCancelled(requestId)) {
            wrappedCallback.onError(context.getString(R.string.transcription_cancelled));
            return;
          }
          if (models.isEmpty()) {
            wrappedCallback.onError(context.getString(R.string.error_fetching_models, "No models found"));
          } else {
            resolveAutoAndTranscribe(sampleFile, models, cleanKey, wrappedCallback, context, requestId);
          }
        }, error -> {
          if (isCancelled(requestId)) {
            wrappedCallback.onError(context.getString(R.string.transcription_cancelled));
            return;
          }
          wrappedCallback.onError(context.getString(R.string.error_fetching_models, error));
        });
        return;
      } else {
        resolveAutoAndTranscribe(sampleFile, modelsToUse, cleanKey, wrappedCallback, context, requestId);
        return;
      }
    }

    wrappedCallback.onProgress("MODEL_SELECTED:" + modelToUse);
    try {
      App.getInstance().getExecutorService().execute(() ->
          transcribeWithModel(sampleFile, modelToUse, cleanKey, wrappedCallback, context, requestId));
    } catch (Throwable t) {
      Logger.e(TAG, "Failed to submit transcription task", t);
      getMainHandler().post(() -> wrappedCallback.onError(context.getString(R.string.error_transcription_failed)));
    }
  }

  public List<String> getPrioritizedModels(List<String> models) {
    List<String> priorityList = new ArrayList<>();
    String[] topPriorities = {"gemini-3.5-flash", "gemini-3.5-flash-lite"};
    for (String p : topPriorities) {
      for (String m : models) {
        if (m.equals(p)) {
          priorityList.add(m);
          break;
        }
      }
    }

    for (String m : models) {
      if (m.contains("flash") && !m.contains("8b") && !priorityList.contains(m)) priorityList.add(m);
    }
    for (String m : models) {
      if (m.contains("flash") && !priorityList.contains(m)) priorityList.add(m);
    }
    for (String m : models) {
      if (!priorityList.contains(m)) priorityList.add(m);
    }
    return priorityList;
  }

  private void resolveAutoAndTranscribe(File sampleFile, List<String> models, String apiKey, TranscriptionCallback callback, Context context, String requestId) {
    List<String> priorityList = getPrioritizedModels(models);
    checkNextAndTranscribe(sampleFile, null, priorityList, 0, apiKey, callback, context, requestId);
  }

  private void checkNextAndTranscribe(File sampleFile, byte[] existingBytes, List<String> priorityList, int index, String apiKey, TranscriptionCallback callback, Context context, String requestId) {
    if (index >= priorityList.size()) {
      getMainHandler().post(() -> callback.onError(context.getString(R.string.error_no_suitable_model)));
      return;
    }

    String modelId = priorityList.get(index);
    checkModelAvailability(modelId, apiKey, new ModelAvailabilityCallback(sampleFile, existingBytes, priorityList, index, modelId, apiKey, callback, context, requestId));
  }

  private String getMimeType(File file) {
    String name = file.getName().toLowerCase();
    if (name.endsWith(".wav")) return "audio/wav";
    if (name.endsWith(".mp3")) return "audio/mpeg";
    if (name.endsWith(".aac")) return "audio/aac";
    if (name.endsWith(".ogg")) return "audio/ogg";
    if (name.endsWith(".flac")) return "audio/flac";
    if (name.endsWith(".m4a")) return "audio/m4a";
    if (name.endsWith(".mp4")) return "audio/mp4";
    if (name.endsWith(".opus")) return "audio/opus";
    if (name.endsWith(".webm")) return "audio/webm";
    return "audio/wav";
  }

  private void transcribeWithModel(File sampleFile, String modelId, String apiKey, TranscriptionCallback callback, Context context, String requestId) {
    transcribeWithModel(sampleFile, null, modelId, apiKey, null, -1, callback, context, requestId);
  }

  private void transcribeWithModel(File sampleFile, byte[] existingBytes, String modelId, String apiKey, List<String> priorityList, int index, TranscriptionCallback callback, Context context, String requestId) {
    if (isCancelled(requestId)) {
      Logger.i(TAG, "transcribeWithModel cancelled before start");
      getMainHandler().post(() -> callback.onError(context.getString(R.string.transcription_cancelled)));
      return;
    }

    try {
      byte[] fileBytes = existingBytes != null ? existingBytes : Files.readAllBytes(sampleFile.toPath());
      String modelPath = modelId.contains("/") ? modelId : GEMINI_MODEL_PREFIX + modelId;
      GenerativeModel gm = new GenerativeModel(modelPath, apiKey);
      GenerativeModelFutures model = GenerativeModelFutures.from(gm);
      ChatFutures chat = model.startChat();

      getMainHandler().post(() -> callback.onProgress(
          context.getString(R.string.transcribing_with_gemini, sampleFile.getName())));

      executeTranscriptionPhase(chat, sampleFile, fileBytes, modelId, apiKey, priorityList, index, callback, context, requestId);
    } catch (OutOfMemoryError e) {
      Logger.e(TAG, "Out of memory reading audio file for Gemini", e);
      if (isCancelled(requestId)) {
        getMainHandler().post(() -> callback.onError(context.getString(R.string.transcription_cancelled)));
        return;
      }
      getMainHandler().post(() -> callback.onError("OUT_OF_MEMORY"));
    } catch (Throwable t) {
      Logger.e(TAG, "Failed to read audio file or initialize Gemini stream", t);
      if (isCancelled(requestId)) {
        getMainHandler().post(() -> callback.onError(context.getString(R.string.transcription_cancelled)));
        return;
      }
      getMainHandler().post(() -> callback.onError(context.getString(R.string.error_failed_to_read_audio)));
    }
  }

  private void executeTranscriptionPhase(ChatFutures chat, File sampleFile, byte[] fileBytes, String modelId, String apiKey, List<String> priorityList, int index, TranscriptionCallback callback, Context context, String requestId) {
    Content content1 = new Content.Builder()
        .addText(readAssetTextFile(context, "gemini_prompt.txt"))
        .addBlob(getMimeType(sampleFile), fileBytes)
        .build();

    ListenableFuture<GenerateContentResponse> future1 = chat.sendMessage(content1);
    trackFuture(requestId, future1);
    if (isCancelled(requestId)) {
      untrackFuture(requestId, future1);
      future1.cancel(true);
      getMainHandler().post(() -> callback.onError(context.getString(R.string.transcription_cancelled)));
      return;
    }

    Futures.addCallback(future1, new FutureCallback<GenerateContentResponse>() {
      @Override
      public void onSuccess(GenerateContentResponse response1) {
        untrackFuture(requestId, future1);
        String transcriptionText;
        try {
          transcriptionText = response1.getText() != null ? response1.getText() : "";
        } catch (Throwable t) {
          handleGeminiFailure(future1, modelId, t, "transcription", priorityList, index, sampleFile, fileBytes, apiKey, callback, context, requestId);
          return;
        }

        if (isCancelled(requestId)) {
          getMainHandler().post(() -> callback.onError(context.getString(R.string.transcription_cancelled)));
          return;
        }

        try {
          App.getInstance().getExecutorService().execute(() -> {
            try {
              if (isCancelled(requestId)) {
                getMainHandler().post(() -> callback.onError(context.getString(R.string.transcription_cancelled)));
                return;
              }
              App app = App.getInstance();
              boolean summaryEnabled = app == null || app.getSettingsManager() == null || app.getSettingsManager().isGeminiSummaryEnabled();
              if (!summaryEnabled) {
                deliverResult(transcriptionText, null, callback);
                return;
              }

              executeSummaryPhase(chat, transcriptionText, modelId, callback, context, requestId);
            } catch (Throwable t) {
              Logger.e(TAG, "Error executing summary phase", t);
              if (isCancelled(requestId)) {
                getMainHandler().post(() -> callback.onError(context.getString(R.string.transcription_cancelled)));
              } else {
                deliverResult(transcriptionText, null, callback);
              }
            }
          });
        } catch (Throwable t) {
          Logger.e(TAG, "Failed to submit summary task", t);
          if (isCancelled(requestId)) {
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
    }, r -> getMainHandler().post(r));
  }

  private void executeSummaryPhase(ChatFutures chat, String transcriptionText, String modelId, TranscriptionCallback callback, Context context, String requestId) {
    getMainHandler().post(() -> callback.onProgress("Generating summary..."));

    String summaryPrompt = readAssetTextFile(context, "gemini_summary_prompt.txt");
    if (summaryPrompt.isEmpty()) {
      summaryPrompt = "Create a concise summary of the aforementioned transcription in the language of the transcription.";
    }

    Content content2 = new Content.Builder()
        .addText(summaryPrompt)
        .build();

    ListenableFuture<GenerateContentResponse> future2 = chat.sendMessage(content2);
    trackFuture(requestId, future2);
    if (isCancelled(requestId)) {
      untrackFuture(requestId, future2);
      future2.cancel(true);
      getMainHandler().post(() -> callback.onError(context.getString(R.string.transcription_cancelled)));
      return;
    }

    Futures.addCallback(future2, new FutureCallback<GenerateContentResponse>() {
      @Override
      public void onSuccess(GenerateContentResponse response2) {
        untrackFuture(requestId, future2);
        if (isCancelled(requestId)) {
          callback.onError(context.getString(R.string.transcription_cancelled));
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
        untrackFuture(requestId, future2);
        if (isCancelled(requestId) || t instanceof CancellationException || (t != null && t.getCause() instanceof CancellationException)) {
          Logger.i(TAG, "Gemini summary generation was cancelled");
          callback.onError(context.getString(R.string.transcription_cancelled));
          return;
        }
        Logger.w(TAG, "Gemini summary generation failed for model " + modelId + ", falling back to transcription only: " + t.getMessage());
        deliverResult(transcriptionText, null, callback);
      }
    }, r -> getMainHandler().post(r));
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

  private boolean isQuotaOrRateLimitError(Throwable t) {
    Throwable current = t;
    while (current != null) {
      if (checkSingleThrowableForQuotaOrRateLimit(current)) {
        return true;
      }
      current = current.getCause();
    }
    return false;
  }

  private boolean checkSingleThrowableForQuotaOrRateLimit(Throwable t) {
    if (t == null) return false;
    String message = t.getMessage();
    if (message == null) return false;
    String lowerMsg = message.toLowerCase();
    if (lowerMsg.contains("429")
        || lowerMsg.contains("503")
        || lowerMsg.contains("quota")
        || lowerMsg.contains("resource_exhausted")
        || lowerMsg.contains("unavailable")
        || lowerMsg.contains("overloaded")
        || lowerMsg.contains("exceeded your current quota")
        || lowerMsg.contains("too many requests")
        || lowerMsg.contains("rate limit")) {
      return true;
    }
    try {
      int jsonStart = message.indexOf("{");
      if (jsonStart != -1) {
        JSONObject json = new JSONObject(message.substring(jsonStart));
        if (json.has("error")) {
          JSONObject errorObj = json.getJSONObject("error");
          int code = errorObj.optInt("code");
          String status = errorObj.optString("status", "");
          if (code == 429 || code == 503 || "RESOURCE_EXHAUSTED".equalsIgnoreCase(status) || "UNAVAILABLE".equalsIgnoreCase(status)) {
            return true;
          }
        }
      }
    } catch (Exception ignored) {}
    return false;
  }

  private void handleGeminiFailure(ListenableFuture<?> future, String modelId, Throwable t, String phase,
                                   List<String> priorityList, int index, File sampleFile, byte[] fileBytes, String apiKey,
                                   TranscriptionCallback callback, Context context, String requestId) {
    untrackFuture(requestId, future);
    Logger.e(TAG, "Gemini " + phase + " failed for model " + modelId, t);

    if (isCancelled(requestId) || t instanceof CancellationException || (t != null && t.getCause() instanceof CancellationException)) {
      Logger.i(TAG, "Gemini " + phase + " was cancelled for model " + modelId);
      callback.onError(context.getString(R.string.transcription_cancelled));
      return;
    }

    if (!isCancelled(requestId) && priorityList != null && index >= 0 && (index + 1) < priorityList.size() && isQuotaOrRateLimitError(t)) {
      Logger.w(TAG, "Gemini model " + modelId + " failed due to quota/rate-limit/503 error. Trying next model in priority list...");
      checkNextAndTranscribe(sampleFile, fileBytes, priorityList, index + 1, apiKey, callback, context, requestId);
      return;
    }

    String message = t != null ? t.getMessage() : "";
    String handledError = getGeminiErrorMessage(message, modelId, context);
    if (handledError != null) {
      callback.onError(handledError);
    } else {
      callback.onError(context.getString(R.string.error_gemini_general, message));
    }
  }

  public void fetchGeminiModels(String apiKey, Consumer<List<String>> onSuccess, Consumer<String> onError) {
    if (apiKey == null || apiKey.trim().isEmpty()) {
      getMainHandler().post(() -> {
        if (onError != null) {
          onError.accept("API Key is missing");
        }
      });
      return;
    }

    final String cleanKey = apiKey.trim();

    App.getInstance().getExecutorService().execute(() -> {
      HttpURLConnection conn = null;
      try {
        URL url = new URL("https://generativelanguage.googleapis.com/v1beta/models");
        conn = (HttpURLConnection) url.openConnection();
        conn.setRequestMethod("GET");
        conn.setRequestProperty("x-goog-api-key", cleanKey);
        conn.setConnectTimeout(10000);
        conn.setReadTimeout(10000);
        conn.connect();

        int responseCode = conn.getResponseCode();
        if (responseCode == 200) {
          String result;
          try (InputStream in = conn.getInputStream();
               Scanner s = new Scanner(in, StandardCharsets.UTF_8.name()).useDelimiter("\\A")) {
            result = s.hasNext() ? s.next() : "";
          }

          JSONObject json = new JSONObject(result);
          JSONArray modelsArray = json.getJSONArray("models");
          List<String> modelIds = new ArrayList<>();
          for (int i = 0; i < modelsArray.length(); i++) {
            JSONObject m = modelsArray.getJSONObject(i);
            String name = m.getString("name");
            JSONArray methods = m.optJSONArray("supportedGenerationMethods");
            boolean supportsContent = false;
            if (methods != null) {
              for (int j = 0; j < methods.length(); j++) {
                if ("generateContent".equals(methods.getString(j))) {
                  supportsContent = true;
                  break;
                }
              }
            }

            if (supportsContent) {
              modelIds.add(name.replace(GEMINI_MODEL_PREFIX, ""));
            }
          }

          synchronized (this) {
            cachedApiKey = cleanKey;
            cachedGeminiModels = Collections.unmodifiableList(new ArrayList<>(modelIds));
          }
          getMainHandler().post(() -> {
            if (onSuccess != null) {
              onSuccess.accept(modelIds);
            }
          });
        } else {
          String errorMessage = "Server responded with " + responseCode;
          try (InputStream err = conn.getErrorStream()) {
            if (err != null) {
              try (Scanner s = new Scanner(err, StandardCharsets.UTF_8.name()).useDelimiter("\\A")) {
                String errBody = s.hasNext() ? s.next() : "";
                try {
                  JSONObject errJson = new JSONObject(errBody);
                  if (errJson.has("error")) {
                    JSONObject errObj = errJson.getJSONObject("error");
                    String apiMsg = errObj.optString("message", "");
                    if (!apiMsg.isEmpty()) {
                      errorMessage = apiMsg;
                    }
                  }
                } catch (Exception ignored) {
                  if (!errBody.trim().isEmpty()) {
                    errorMessage = errBody.trim();
                  }
                }
              }
            }
          }
          final String finalErr = errorMessage;
          getMainHandler().post(() -> {
            if (onError != null) {
              onError.accept(finalErr);
            }
          });
        }
      } catch (Throwable t) {
        Logger.e(TAG, "Error fetching Gemini models", t);
        String errorMsg = (t.getMessage() != null && !t.getMessage().trim().isEmpty()) ? t.getMessage() : "Unknown error occurred";
        getMainHandler().post(() -> {
          if (onError != null) {
            onError.accept(errorMsg);
          }
        });
      } finally {
        if (conn != null) {
          conn.disconnect();
        }
      }
    });
  }

  private String getGeminiErrorMessage(String rawMessage, String modelName, Context context) {
    if (rawMessage == null || context == null) return null;
    try {
      int jsonStart = rawMessage.indexOf("{");
      if (jsonStart != -1) {
        String jsonStr = rawMessage.substring(jsonStart);
        JSONObject json = new JSONObject(jsonStr);
        if (json.has("error")) {
          JSONObject errorObj = json.getJSONObject("error");
          int code = errorObj.optInt("code");
          if (code == 404) {
            return context.getString(R.string.error_gemini_model_not_found, modelName);
          }
          String message = errorObj.optString("message", "");
          if (!message.isEmpty()) {
            return context.getString(R.string.error_gemini_response_code, code, message);
          }
        }
      }
    } catch (Exception ignored) {}

    if (rawMessage.contains("404")) {
      return context.getString(R.string.error_gemini_model_retired, modelName);
    }
    return null;
  }

  private String readAssetTextFile(Context context, String fileName) {
    try (InputStream is = context.getAssets().open(fileName);
         Scanner s = new Scanner(is, StandardCharsets.UTF_8.name()).useDelimiter("\\A")) {
      return s.hasNext() ? s.next() : "";
    } catch (IOException e) {
      Logger.e(TAG, "Error reading asset file: " + fileName, e);
      return "";
    }
  }

  private synchronized List<String> getCachedModels(String cleanKey) {
    if (cleanKey == null || cachedApiKey == null) {
      return Collections.emptyList();
    }
    if (cleanKey.equals(cachedApiKey)) {
      return cachedGeminiModels;
    }
    cachedApiKey = null;
    cachedGeminiModels = Collections.emptyList();
    return Collections.emptyList();
  }
}
