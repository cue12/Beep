package il.co.bensavit.beep.services.gemini;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;

import androidx.annotation.Nullable;
import androidx.core.os.HandlerCompat;

import com.google.ai.client.generativeai.GenerativeModel;
import com.google.ai.client.generativeai.java.ChatFutures;
import com.google.ai.client.generativeai.java.GenerativeModelFutures;
import com.google.ai.client.generativeai.type.RequestOptions;

import com.google.common.io.CharStreams;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BiConsumer;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;

import il.co.bensavit.beep.R;
import il.co.bensavit.beep.app.App;
import il.co.bensavit.beep.services.TranscriptionCallback;
import il.co.bensavit.beep.utils.Logger;

/**
 * Single Source of Truth for low-level Gemini API REST calls,
 * model list discovery/caching, and GenerativeModel SDK chat initialization.
 *
 * <p><b>Architecture Metadata:</b></p>
 * <ul>
 *   <li><b>Threading Model:</b> Multiple Threads / Thread-Safe - Uses AtomicReference for model cache and background futures</li>
 *   <li><b>Singleton / Scope:</b> Singleton (Static Instance `GeminiApiClient.INSTANCE`)</li>
 *   <li><b>Architectural Role:</b> Domain Service / Gemini REST & Model Client</li>
 *   <li><b>Statefulness:</b> Stateful (Caches discovered Gemini model lists in AtomicReference)</li>
 * </ul>
 */
public class GeminiApiClient {

  public static final GeminiApiClient INSTANCE = new GeminiApiClient();
  private static final String TAG = "GeminiApiClient";
  public static final String GEMINI_MODEL_PREFIX = "models/";
  private static final String MODELS_ENDPOINT = "https://generativelanguage.googleapis.com/v1beta/models";
  private static final int MODELS_PAGE_SIZE = 100;
  private static final int MAX_MODEL_PAGES = 10;
  static final long MODEL_CACHE_TTL_MS = 30 * 60 * 1000L;
  // Kept below generativeai SDK's hardcoded 80s Ktor socketTimeoutMillis so request timeouts fire first.
  static final long PER_ATTEMPT_TIMEOUT_MS = 75_000L;

  private static class ModelCache {
    final String apiKey;
    final List<String> models;
    final long fetchedAtMs;

    ModelCache(String apiKey, List<String> models, long fetchedAtMs) {
      this.apiKey = apiKey;
      this.models = models;
      this.fetchedAtMs = fetchedAtMs;
    }

    boolean isExpired(long nowMs) {
      return nowMs < fetchedAtMs || nowMs - fetchedAtMs > MODEL_CACHE_TTL_MS;
    }
  }

  private final AtomicReference<ModelCache> modelCache = new AtomicReference<>(null);

  private void postOnMainThread(Runnable runnable) {
    if (runnable == null) return;
    try {
      Looper looper = Looper.getMainLooper();
      if (looper != null) {
        Handler handler = HandlerCompat.createAsync(looper);
        handler.post(runnable);
        return;
      }
    } catch (Throwable ignored) {
      // Main looper may be unavailable in pure JVM unit tests; fall back to inline execution.
    }
    runnable.run();
  }

  public ChatFutures createChatSession(String modelId, String apiKey, @Nullable Long requestTimeoutMs) {
    String modelPath = modelId.contains("/") ? modelId : GEMINI_MODEL_PREFIX + modelId;
    RequestOptions requestOptions = (requestTimeoutMs != null && requestTimeoutMs > 0L)
        ? new RequestOptions(requestTimeoutMs)
        : new RequestOptions();
    GenerativeModel gm = new GenerativeModel(
        modelPath,
        apiKey,
        /* generationConfig= */ null,
        /* safetySettings= */ null,
        requestOptions);
    GenerativeModelFutures model = GenerativeModelFutures.from(gm);
    return model.startChat();
  }

  public List<String> getCachedModels(String cleanKey) {
    if (cleanKey == null) {
      return Collections.emptyList();
    }
    ModelCache cache = modelCache.get();
    if (cache != null && cleanKey.equals(cache.apiKey) && !cache.isExpired(System.currentTimeMillis())) {
      return cache.models;
    }
    return Collections.emptyList();
  }

  public void clearModelCache(String apiKey) {
    if (apiKey == null) {
      modelCache.set(null);
      return;
    }
    String cleanKey = apiKey.trim();
    modelCache.updateAndGet(cache -> (cache != null && cleanKey.equals(cache.apiKey)) ? null : cache);
  }

  void cacheModels(String cleanKey, List<String> models, long fetchedAtMs) {
    modelCache.set(new ModelCache(cleanKey, Collections.unmodifiableList(new ArrayList<>(models)), fetchedAtMs));
  }

  public void checkModelAvailability(String modelId, String apiKey, TranscriptionCallback callback) {
    checkModelAvailability(modelId, apiKey, null, callback);
  }

  public void checkModelAvailability(String modelId, String apiKey, String requestId, TranscriptionCallback callback) {
    if (callback == null) {
      return;
    }

    if (modelId == null) {
      postOnMainThread(() -> callback.onError("Invalid model ID"));
      return;
    }

    if (apiKey == null || apiKey.trim().isEmpty()) {
      postOnMainThread(() -> callback.onError(modelId));
      return;
    }

    if ("auto".equalsIgnoreCase(modelId)) {
      postOnMainThread(() -> callback.onSuccess(modelId));
      return;
    }

    String cleanKey = apiKey.trim();
    String cleanId = modelId.startsWith(GEMINI_MODEL_PREFIX) ? modelId.replace(GEMINI_MODEL_PREFIX, "") : modelId;

    List<String> modelsToUse = getCachedModels(cleanKey);

    if (!modelsToUse.isEmpty()) {
      boolean containsModel = modelsToUse.contains(cleanId);
      postOnMainThread(() -> {
        if (containsModel) {
          callback.onSuccess(modelId);
        } else {
          Logger.w(TAG, "Model " + modelId + " is not in the cached available models list");
          callback.onError(modelId);
        }
      });
      return;
    }

    fetchGeminiModels(cleanKey, requestId, models -> {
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
        postOnMainThread(() -> onError.accept(errorMsg));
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

  public void fetchGeminiModels(String apiKey, Consumer<List<String>> onSuccess, Consumer<String> onError) {
    fetchGeminiModels(apiKey, (String) null, onSuccess, onError);
  }

  public void fetchGeminiModels(String apiKey, String requestId, Consumer<List<String>> onSuccess, Consumer<String> onError) {
    GeminiRequestManager.RequestHandle resolvedHandle = null;
    if (requestId != null) {
      resolvedHandle = GeminiRequestManager.INSTANCE.getHandle(requestId);
      if (resolvedHandle == null || resolvedHandle.isCancelled()) {
        return;
      }
    }
    fetchGeminiModels(apiKey, requestId, resolvedHandle, onSuccess, toBiConsumer(onError));
  }

  public void fetchGeminiModels(
      String apiKey,
      GeminiRequestManager.RequestHandle requestHandle,
      Consumer<List<String>> onSuccess,
      Consumer<String> onError
  ) {
    fetchGeminiModels(apiKey, null, requestHandle, onSuccess, toBiConsumer(onError));
  }

  void fetchGeminiModels(
      String apiKey,
      GeminiRequestManager.RequestHandle requestHandle,
      Consumer<List<String>> onSuccess,
      BiConsumer<String, String> onError
  ) {
    fetchGeminiModels(apiKey, null, requestHandle, onSuccess, onError);
  }

  private static BiConsumer<String, String> toBiConsumer(@Nullable Consumer<String> onError) {
    return onError != null ? (uiError, taskLogError) -> onError.accept(uiError) : null;
  }

  private void fetchGeminiModels(
      String apiKey,
      String requestId,
      GeminiRequestManager.RequestHandle requestHandle,
      Consumer<List<String>> onSuccess,
      BiConsumer<String, String> onError
  ) {
    if (isRequestCancelled(requestId, requestHandle)) {
      return;
    }
    if (apiKey == null || apiKey.trim().isEmpty()) {
      postModelError(requestId, requestHandle, onError, "API Key is missing", "API Key is missing");
      return;
    }

    final String cleanKey = apiKey.trim();
    AtomicReference<Future<?>> taskReference = new AtomicReference<>();
    try {
      Future<?> task = App.getInstance().getExecutorService().submit(() -> {
        try {
          Set<String> modelIds = new LinkedHashSet<>();
          String nextPageToken = null;
          int pageCount = 0;

          do {
            if (isRequestCancelled(requestId, requestHandle)) {
              return;
            }
            String urlStr = MODELS_ENDPOINT + "?pageSize=" + MODELS_PAGE_SIZE;
            if (nextPageToken != null) {
              @SuppressWarnings("JdkObsolete") // URLEncoder.encode(String, Charset) requires API 33+.
              String encodedToken = URLEncoder.encode(nextPageToken, StandardCharsets.UTF_8.name());
              urlStr += "&pageToken=" + encodedToken;
            }

            HttpURLConnection conn = null;
            try {
              URL url = new URL(urlStr);
              conn = (HttpURLConnection) url.openConnection();
              if (requestHandle != null
                  ? !GeminiRequestManager.INSTANCE.trackConnection(requestHandle, conn)
                  : requestId != null && !GeminiRequestManager.INSTANCE.trackConnection(requestId, conn)) {
                return;
              }
              conn.setRequestMethod("GET");
              conn.setRequestProperty("x-goog-api-key", cleanKey);
              conn.setConnectTimeout(10000);
              conn.setReadTimeout(10000);
              conn.connect();

              if (isRequestCancelled(requestId, requestHandle)) {
                return;
              }
              int responseCode = conn.getResponseCode();
              if (isRequestCancelled(requestId, requestHandle)) {
                return;
              }
              if (responseCode != 200) {
                HttpErrorResult errorResult = readErrorMessages(conn, responseCode);
                if (!isRequestCancelled(requestId, requestHandle)) {
                  postModelError(requestId, requestHandle, onError, errorResult.uiError, errorResult.taskLogError);
                }
                return;
              }

              String result;
              try (InputStream in = conn.getInputStream();
                   InputStreamReader reader = new InputStreamReader(in, StandardCharsets.UTF_8)) {
                result = CharStreams.toString(reader);
              }

              nextPageToken = parseModelsPage(result, modelIds, () -> isRequestCancelled(requestId, requestHandle));
              if (nextPageToken == null) {
                return;
              }
              pageCount++;
            } finally {
              if (conn != null) {
                if (requestHandle != null) {
                  GeminiRequestManager.INSTANCE.untrackConnection(requestHandle, conn);
                } else {
                  GeminiRequestManager.INSTANCE.untrackConnection(requestId, conn);
                }
                conn.disconnect();
              }
            }
          } while (!nextPageToken.isEmpty() && pageCount < MAX_MODEL_PAGES);

          if (!nextPageToken.isEmpty()) {
            Logger.w(TAG, "Gemini model discovery truncated after " + MAX_MODEL_PAGES + " pages");
          }
          if (isRequestCancelled(requestId, requestHandle)) {
            return;
          }
          List<String> modelList = new ArrayList<>(modelIds);
          cacheModels(cleanKey, modelList, System.currentTimeMillis());
          postModelSuccess(requestId, requestHandle, onSuccess, modelList);
        } catch (Throwable e) {
          handleModelFetchFailure(
              requestId, requestHandle, onError, "Error fetching Gemini models", e);
        } finally {
          Future<?> submittedTask = taskReference.get();
          if (submittedTask != null) {
            if (requestHandle != null) {
              GeminiRequestManager.INSTANCE.untrackTask(requestHandle, submittedTask);
            } else {
              GeminiRequestManager.INSTANCE.untrackTask(requestId, submittedTask);
            }
          }
        }
      });
      taskReference.set(task);
      if (requestHandle != null || requestId != null) {
        if (requestHandle != null) {
          GeminiRequestManager.INSTANCE.trackTask(requestHandle, task);
        } else {
          GeminiRequestManager.INSTANCE.trackTask(requestId, task);
        }
        if (task.isDone()) {
          if (requestHandle != null) {
            GeminiRequestManager.INSTANCE.untrackTask(requestHandle, task);
          } else {
            GeminiRequestManager.INSTANCE.untrackTask(requestId, task);
          }
        }
      }
    } catch (Throwable e) {
      handleModelFetchFailure(
          requestId, requestHandle, onError, "Failed to schedule Gemini model discovery", e);
    }
  }

  void handleModelFetchFailure(
      String requestId,
      GeminiRequestManager.RequestHandle requestHandle,
      BiConsumer<String, String> onError,
      String logMessage,
      Throwable e
  ) {
    if (isRequestCancelled(requestId, requestHandle)) {
      return;
    }
    try {
      Logger.e(TAG, logMessage, e);
    } catch (Throwable ignored) {
      // Best-effort logging under OOM/Error conditions.
    }
    boolean isOom = GeminiErrorFormatter.isOutOfMemoryError(e);
    String uiSummary = isOom ? "OutOfMemoryError" : "Unknown error";
    String taskLogSummary = uiSummary;
    if (!isOom) {
      boolean uiFormatted = false;
      try {
        uiSummary = GeminiErrorFormatter.summarizeThrowable(e);
        uiFormatted = true;
        taskLogSummary = uiSummary;
        taskLogSummary = GeminiErrorFormatter.summarizeThrowableForTaskLog(e);
      } catch (Throwable formatError) {
        // Do not block terminal error callback delivery if formatting fails.
        if (!uiFormatted && GeminiErrorFormatter.isOutOfMemoryError(formatError)) {
          uiSummary = "OutOfMemoryError";
          taskLogSummary = "OutOfMemoryError";
        }
      }
    }
    postModelError(requestId, requestHandle, onError, uiSummary, taskLogSummary);
  }

  static String parseModelsPage(
      String responseBody,
      Set<String> modelIds,
      BooleanSupplier isCancelled
  ) throws JSONException {
    if (isCancelled.getAsBoolean()) {
      return null;
    }
    JSONObject json = new JSONObject(responseBody);
    JSONArray modelsArray = json.optJSONArray("models");
    if (modelsArray != null) {
      for (int i = 0; i < modelsArray.length(); i++) {
        if (isCancelled.getAsBoolean()) {
          return null;
        }
        JSONObject model = modelsArray.optJSONObject(i);
        if (model == null) {
          continue;
        }
        String name = GeminiJson.optNonNullString(model, "name");
        if (name.isEmpty()) {
          continue;
        }
        JSONArray methods = model.optJSONArray("supportedGenerationMethods");
        if (supportsGenerateContent(methods)) {
          String normalized = GeminiModelCatalog.normalizeModelId(name);
          if (normalized != null && !normalized.isEmpty()) {
            modelIds.add(normalized);
          }
        }
      }
    }
    return GeminiJson.optNonNullString(json, "nextPageToken");
  }

  private static boolean supportsGenerateContent(JSONArray methods) {
    if (methods == null) {
      return false;
    }
    for (int j = 0; j < methods.length(); j++) {
      if ("generateContent".equals(methods.optString(j))) {
        return true;
      }
    }
    return false;
  }

  static final class HttpErrorResult {
    final String uiError;
    final String taskLogError;

    HttpErrorResult(String uiError, String taskLogError) {
      this.uiError = uiError;
      this.taskLogError = taskLogError;
    }
  }

  static String readErrorMessage(HttpURLConnection conn, int responseCode) {
    return readErrorMessages(conn, responseCode).uiError;
  }

  static HttpErrorResult readErrorMessages(HttpURLConnection conn, int responseCode) {
    try (InputStream err = conn.getErrorStream()) {
      if (err != null) {
        try (InputStreamReader reader = new InputStreamReader(err, StandardCharsets.UTF_8)) {
          String errBody = CharStreams.toString(reader);
          String taskLogError = formatHttpErrorMessage(
              errBody, responseCode, GeminiErrorFormatter.MAX_TASK_LOG_SUMMARY_LENGTH);
          String uiError = GeminiErrorFormatter.truncate(
              taskLogError, GeminiErrorFormatter.MAX_SUMMARY_LENGTH);
          return new HttpErrorResult(uiError, taskLogError);
        }
      }
    } catch (IOException | RuntimeException e) {
      String uiFailure = formatReadErrorStreamFailure(e, responseCode, GeminiErrorFormatter.MAX_SUMMARY_LENGTH);
      String taskLogFailure = formatReadErrorStreamFailure(
          e, responseCode, GeminiErrorFormatter.MAX_TASK_LOG_SUMMARY_LENGTH);
      Logger.w(TAG, "Error stream read failed: " + taskLogFailure);
      return new HttpErrorResult(uiFailure, taskLogFailure);
    }
    String fallback = formatHttpErrorMessage(null, responseCode);
    return new HttpErrorResult(fallback, fallback);
  }

  private static String formatReadErrorStreamFailure(Throwable e, int responseCode, int maxLength) {
    String prefix = (responseCode > 0 ? "HTTP " + responseCode + ": " : "")
        + "failed to read error body: ";
    int failureBudget = Math.max(1, maxLength - prefix.length());
    String readFailure = GeminiErrorFormatter.summarizeThrowable(e, failureBudget);
    return GeminiErrorFormatter.formatNormalizedHttpStatusError(
        "failed to read error body: " + readFailure,
        responseCode,
        maxLength);
  }

  static String formatHttpErrorMessage(String errBody, int responseCode) {
    return formatHttpErrorMessage(errBody, responseCode, GeminiErrorFormatter.MAX_SUMMARY_LENGTH);
  }

  static String formatHttpErrorMessage(String errBody, int responseCode, int maxLength) {
    String parsed = parseErrorMessage(errBody, responseCode);
    return GeminiErrorFormatter.formatNormalizedHttpStatusError(parsed, responseCode, maxLength);
  }

  static String parseErrorMessage(String errBody, int responseCode) {
    String fallback = "Server responded with " + responseCode;
    if (errBody == null) {
      return fallback;
    }
    try {
      JSONObject errJson = new JSONObject(errBody);
      JSONObject errObj = errJson.optJSONObject("error");
      if (errObj != null) {
        String apiMsg = GeminiJson.optNonNullString(errObj, "message").trim();
        if (!apiMsg.isEmpty()) {
          String cleanApiMsg = GeminiErrorFormatter.looksLikeHtml(apiMsg)
              ? GeminiErrorFormatter.extractHtmlSummary(apiMsg)
              : apiMsg;
          if (!cleanApiMsg.isEmpty()) {
            return cleanApiMsg;
          }
        }
      }
    } catch (JSONException ignored) {
      if (!errBody.trim().isEmpty()) {
        String cleanBody = GeminiErrorFormatter.looksLikeHtml(errBody)
            ? GeminiErrorFormatter.extractHtmlSummary(errBody)
            : errBody.trim();
        if (!cleanBody.isEmpty()) {
          return cleanBody;
        }
      }
    }
    return fallback;
  }

  private boolean isRequestCancelled(String requestId) {
    if (requestId == null) {
      return false;
    }
    GeminiRequestManager.RequestHandle handle = GeminiRequestManager.INSTANCE.getHandle(requestId);
    return handle == null || handle.isCancelled();
  }

  private boolean isRequestCancelled(String requestId, GeminiRequestManager.RequestHandle requestHandle) {
    return requestHandle != null ? requestHandle.isCancelled() : isRequestCancelled(requestId);
  }

  private void postModelSuccess(
      String requestId,
      GeminiRequestManager.RequestHandle requestHandle,
      Consumer<List<String>> onSuccess,
      List<String> models
  ) {
    postOnMainThread(() -> {
      if (!isRequestCancelled(requestId, requestHandle) && onSuccess != null) {
        onSuccess.accept(models);
      }
    });
  }

  void postModelError(
      String requestId,
      GeminiRequestManager.RequestHandle requestHandle,
      BiConsumer<String, String> onError,
      String uiError,
      String taskLogError
  ) {
    postOnMainThread(() -> {
      if (!isRequestCancelled(requestId, requestHandle) && onError != null) {
        onError.accept(uiError, taskLogError);
      }
    });
  }
}
