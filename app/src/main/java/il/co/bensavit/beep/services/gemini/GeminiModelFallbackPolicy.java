package il.co.bensavit.beep.services.gemini;

import android.content.Context;

import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Set;

import il.co.bensavit.beep.R;

/**
 * Single Source of Truth for Gemini model fallback ranking, rate limit error detection,
 * and user-facing error message localization.
 *
 * <p><b>Architecture Metadata:</b></p>
 * <ul>
 *   <li><b>Threading Model:</b> Thread-Safe / Policy - Pure functional evaluation functions</li>
 *   <li><b>Singleton / Scope:</b> Singleton (Static Instance `GeminiModelFallbackPolicy.INSTANCE`)</li>
 *   <li><b>Architectural Role:</b> Domain Service / Model Retry & Fallback Policy</li>
 *   <li><b>Statefulness:</b> Stateless Policy</li>
 * </ul>
 */
public class GeminiModelFallbackPolicy {

  public static final GeminiModelFallbackPolicy INSTANCE = new GeminiModelFallbackPolicy();

  public List<String> getPrioritizedModels(List<String> models) {
    if (models == null || models.isEmpty()) {
      return new ArrayList<>();
    }
    List<String> priorityList = new ArrayList<>();
    String[] topPriorities = {"gemini-3.5-flash", "gemini-3.5-flash-lite"};
    for (String p : topPriorities) {
      for (String m : models) {
        if (p.equals(m)) {
          priorityList.add(m);
          break;
        }
      }
    }

    for (String m : models) {
      if (m != null && m.contains("flash") && !m.contains("8b") && !priorityList.contains(m)) priorityList.add(m);
    }
    for (String m : models) {
      if (m != null && m.contains("flash") && !priorityList.contains(m)) priorityList.add(m);
    }
    for (String m : models) {
      if (m != null && !priorityList.contains(m)) priorityList.add(m);
    }
    return priorityList;
  }

  public boolean isQuotaOrRateLimitError(Throwable t) {
    Throwable current = t;
    Set<Throwable> visited = Collections.newSetFromMap(new IdentityHashMap<>());
    while (current != null && visited.add(current)) {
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
    JSONObject json = extractJsonError(message);
    if (json != null && json.has("error")) {
      JSONObject errorObj = json.optJSONObject("error");
      if (errorObj != null) {
        int code = errorObj.optInt("code");
        String status = errorObj.optString("status", "");
        return code == 429 || code == 503 || "RESOURCE_EXHAUSTED".equalsIgnoreCase(status) || "UNAVAILABLE".equalsIgnoreCase(status);
      }
    }
    return false;
  }

  public String getGeminiErrorMessage(String rawMessage, String modelName, Context context) {
    if (rawMessage == null || context == null) return null;
    JSONObject json = extractJsonError(rawMessage);
    if (json != null && json.has("error")) {
      JSONObject errorObj = json.optJSONObject("error");
      if (errorObj != null) {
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

    if (rawMessage.contains("404")) {
      return context.getString(R.string.error_gemini_model_retired, modelName);
    }
    return null;
  }

  private JSONObject extractJsonError(String text) {
    if (text == null) return null;
    try {
      int errIndex = text.indexOf("\"error\"");
      if (errIndex == -1) errIndex = text.indexOf("error");
      int jsonStart = errIndex != -1 ? text.lastIndexOf('{', errIndex) : text.indexOf('{');
      if (jsonStart != -1) {
        int depth = 0;
        int jsonEnd = -1;
        boolean inString = false;
        boolean escaped = false;
        for (int i = jsonStart; i < text.length(); i++) {
          char c = text.charAt(i);
          if (escaped) {
            escaped = false;
          } else if (c == '\\') {
            escaped = true;
          } else if (c == '"') {
            inString = !inString;
          } else if (!inString && c == '{') {
            depth++;
          } else if (!inString && c == '}') {
            depth--;
            if (depth == 0) {
              jsonEnd = i;
              break;
            }
          }
        }
        if (jsonEnd != -1) {
          String jsonStr = text.substring(jsonStart, jsonEnd + 1);
          return new JSONObject(jsonStr);
        }
      }
    } catch (Exception ignored) {}
    return null;
  }
}
