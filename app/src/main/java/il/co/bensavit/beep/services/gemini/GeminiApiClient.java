package il.co.bensavit.beep.services.gemini;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;

import androidx.core.os.HandlerCompat;

import com.google.ai.client.generativeai.GenerativeModel;
import com.google.ai.client.generativeai.java.ChatFutures;
import com.google.ai.client.generativeai.java.GenerativeModelFutures;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Scanner;
import java.util.concurrent.atomic.AtomicReference;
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

  private static class ModelCache {
    final String apiKey;
    final List<String> models;

    ModelCache(String apiKey, List<String> models) {
      this.apiKey = apiKey;
      this.models = models;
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
    } catch (Throwable ignored) {}
    runnable.run();
  }

  public ChatFutures createChatSession(String modelId, String apiKey) {
    String modelPath = modelId.contains("/") ? modelId : GEMINI_MODEL_PREFIX + modelId;
    GenerativeModel gm = new GenerativeModel(modelPath, apiKey);
    GenerativeModelFutures model = GenerativeModelFutures.from(gm);
    return model.startChat();
  }

  public List<String> getCachedModels(String cleanKey) {
    if (cleanKey == null) {
      return Collections.emptyList();
    }
    ModelCache cache = modelCache.get();
    if (cache != null && cleanKey.equals(cache.apiKey)) {
      return cache.models;
    }
    return Collections.emptyList();
  }

  public void checkModelAvailability(String modelId, String apiKey, TranscriptionCallback callback) {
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
    if (apiKey == null || apiKey.trim().isEmpty()) {
      postOnMainThread(() -> {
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

          modelCache.set(new ModelCache(cleanKey, Collections.unmodifiableList(new ArrayList<>(modelIds))));

          postOnMainThread(() -> {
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
          postOnMainThread(() -> {
            if (onError != null) {
              onError.accept(finalErr);
            }
          });
        }
      } catch (Throwable t) {
        Logger.e(TAG, "Error fetching Gemini models", t);
        String errorMsg = (t.getMessage() != null && !t.getMessage().trim().isEmpty()) ? t.getMessage() : "Unknown error occurred";
        postOnMainThread(() -> {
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
}
