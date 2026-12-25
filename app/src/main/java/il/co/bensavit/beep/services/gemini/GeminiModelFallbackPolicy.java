package il.co.bensavit.beep.services.gemini;

import android.content.Context;

import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.IdentityHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.function.Predicate;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import il.co.bensavit.beep.R;

/**
 * Single Source of Truth for Gemini model fallback ranking, retryable error detection,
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

  private static final Pattern VERSION_PATTERN =
      Pattern.compile("^gemini-(\\d+)(?:\\.(\\d+))?(?:\\.(\\d+))?", Pattern.CASE_INSENSITIVE);
  private static final Pattern QUOTA_OR_UNAVAILABLE_CODE_PATTERN = Pattern.compile("\\b(429|503)\\b");
  private static final Pattern NOT_FOUND_CODE_PATTERN = Pattern.compile("\\b404\\b");
  private static final Pattern SERVER_ERROR_CODE_PATTERN = Pattern.compile("\\b50[0-4]\\b");

  private static final Comparator<String> MODEL_PRIORITY_COMPARATOR = (a, b) -> {
    ModelRank rankA = ModelRank.from(a);
    ModelRank rankB = ModelRank.from(b);

    int cmp = Boolean.compare(rankB.flashOrLite, rankA.flashOrLite);
    if (cmp != 0) return cmp;

    cmp = Integer.compare(rankB.major, rankA.major);
    if (cmp != 0) return cmp;

    cmp = Integer.compare(rankB.minor, rankA.minor);
    if (cmp != 0) return cmp;

    cmp = Integer.compare(rankB.patch, rankA.patch);
    if (cmp != 0) return cmp;

    cmp = Integer.compare(rankA.variantRank, rankB.variantRank);
    if (cmp != 0) return cmp;

    return Boolean.compare(rankA.latestAlias, rankB.latestAlias);
  };

  private static final class ModelRank {
    final boolean flashOrLite;
    final int major;
    final int minor;
    final int patch;
    final int variantRank;
    final boolean latestAlias;

    private ModelRank(boolean flashOrLite, int major, int minor, int patch, int variantRank, boolean latestAlias) {
      this.flashOrLite = flashOrLite;
      this.major = major;
      this.minor = minor;
      this.patch = patch;
      this.variantRank = variantRank;
      this.latestAlias = latestAlias;
    }

    static ModelRank from(String modelId) {
      String normalized = GeminiModelCatalog.normalizeModelId(modelId);
      String lower = normalized != null ? normalized.toLowerCase(Locale.ROOT) : "";

      boolean hasFlash = lower.contains("flash");
      boolean hasLite = lower.contains("lite");
      boolean has8b = lower.contains("8b");
      boolean flashOrLite = hasFlash || hasLite;

      int major = -1;
      int minor = 0;
      int patch = 0;
      Matcher matcher = VERSION_PATTERN.matcher(lower);
      if (matcher.find()) {
        major = parseIntOrDefault(matcher.group(1), -1);
        minor = parseIntOrDefault(matcher.group(2), 0);
        patch = parseIntOrDefault(matcher.group(3), 0);
      }

      int variantRank;
      if (hasFlash && !hasLite && !has8b) {
        variantRank = 0;
      } else if (hasLite) {
        variantRank = 1;
      } else if (hasFlash) {
        variantRank = 2;
      } else {
        variantRank = 3;
      }

      boolean latestAlias = lower.endsWith("-latest");
      return new ModelRank(flashOrLite, major, minor, patch, variantRank, latestAlias);
    }

    private static int parseIntOrDefault(String value, int fallback) {
      if (value == null) return fallback;
      try {
        return Integer.parseInt(value);
      } catch (NumberFormatException ignored) {
        return fallback;
      }
    }
  }

  /**
   * Returns a deduplicated list of models sorted strictly by family (flash/lite first),
   * descending numeric Gemini version, variant (flash &gt; lite &gt; 8b &gt; other),
   * and concrete versioned IDs ahead of {@code -latest} aliases.
   */
  public List<String> getPrioritizedModels(List<String> models) {
    if (models == null || models.isEmpty()) {
      return new ArrayList<>();
    }
    Set<String> seen = new LinkedHashSet<>();
    List<String> priorityList = new ArrayList<>();
    for (String model : models) {
      String normalized = GeminiModelCatalog.normalizeModelId(model);
      if (normalized != null && !normalized.isEmpty() && seen.add(normalized.toLowerCase(Locale.ROOT))) {
        priorityList.add(model);
      }
    }
    priorityList.sort(MODEL_PRIORITY_COMPARATOR);
    return priorityList;
  }

  /**
   * Returns true if a failed Gemini request should fall back to another selectable model.
   * Both auto and explicit selections fall back on quota/rate-limit/503 and 404 errors;
   * auto mode also falls back on 5xx server errors.
   */
  public boolean shouldFallback(Throwable t, boolean isAutoMode) {
    return isQuotaOrRateLimitError(t)
        || isNotFoundError(t)
        || (isAutoMode && isServerError(t));
  }

  public boolean isQuotaOrRateLimitError(Throwable t) {
    return checkCauseChain(t, this::isQuotaOrRateLimitMessage);
  }

  public boolean isNotFoundError(Throwable t) {
    return checkCauseChain(t, this::isNotFoundMessage);
  }

  public boolean isServerError(Throwable t) {
    return checkCauseChain(t, this::isServerErrorMessage);
  }

  private boolean checkCauseChain(Throwable t, Predicate<String> matcher) {
    Throwable current = t;
    Set<Throwable> visited = Collections.newSetFromMap(new IdentityHashMap<>());
    while (current != null && visited.add(current)) {
      String message = current.getMessage();
      if (message != null && matcher.test(message)) {
        return true;
      }
      current = current.getCause();
    }
    return false;
  }

  private boolean isQuotaOrRateLimitMessage(String message) {
    JSONObject errorObj = extractErrorObject(message);
    if (errorObj != null) {
      int code = errorObj.optInt("code", 0);
      String status = GeminiJson.optNonNullString(errorObj, "status");
      if (code == 429
          || code == 503
          || "RESOURCE_EXHAUSTED".equalsIgnoreCase(status)
          || "UNAVAILABLE".equalsIgnoreCase(status)) {
        return true;
      }
      if (code != 0 || !status.isEmpty()) {
        return false;
      }
    }
    String lower = message.toLowerCase(Locale.ROOT);
    return QUOTA_OR_UNAVAILABLE_CODE_PATTERN.matcher(lower).find()
        || lower.contains("quota")
        || lower.contains("resource_exhausted")
        || lower.contains("unavailable")
        || lower.contains("overloaded")
        || lower.contains("too many requests")
        || lower.contains("rate limit");
  }

  private boolean isNotFoundMessage(String message) {
    JSONObject errorObj = extractErrorObject(message);
    if (errorObj != null) {
      int code = errorObj.optInt("code", 0);
      String status = GeminiJson.optNonNullString(errorObj, "status");
      if (code == 404 || "NOT_FOUND".equalsIgnoreCase(status)) {
        return true;
      }
      if (code != 0 || !status.isEmpty()) {
        return false;
      }
    }
    String lower = message.toLowerCase(Locale.ROOT);
    return NOT_FOUND_CODE_PATTERN.matcher(lower).find()
        || lower.contains("not_found")
        || lower.contains("not found");
  }

  private boolean isServerErrorMessage(String message) {
    JSONObject errorObj = extractErrorObject(message);
    if (errorObj != null) {
      int code = errorObj.optInt("code", 0);
      String status = GeminiJson.optNonNullString(errorObj, "status");
      if ((code >= 500 && code < 600)
          || "INTERNAL".equalsIgnoreCase(status)
          || "UNAVAILABLE".equalsIgnoreCase(status)
          || "BAD_GATEWAY".equalsIgnoreCase(status)
          || "GATEWAY_TIMEOUT".equalsIgnoreCase(status)) {
        return true;
      }
      if (code != 0 || !status.isEmpty()) {
        return false;
      }
    }
    String lower = message.toLowerCase(Locale.ROOT);
    return SERVER_ERROR_CODE_PATTERN.matcher(lower).find()
        || lower.contains("internal server error")
        || lower.contains("internal error")
        || lower.contains("bad gateway")
        || lower.contains("service unavailable")
        || lower.contains("gateway timeout");
  }

  public String getGeminiErrorMessage(String rawMessage, String modelName, Context context) {
    if (rawMessage == null || context == null) return null;
    JSONObject errorObj = extractErrorObject(rawMessage);
    if (errorObj != null) {
      int code = errorObj.optInt("code", 0);
      if (code == 404) {
        return context.getString(R.string.error_gemini_model_not_found, modelName);
      }
      String message = GeminiJson.optNonNullString(errorObj, "message");
      if (!message.isEmpty()) {
        return context.getString(R.string.error_gemini_response_code, code, message);
      }
    }

    if (NOT_FOUND_CODE_PATTERN.matcher(rawMessage).find()) {
      return context.getString(R.string.error_gemini_model_retired, modelName);
    }
    return null;
  }


  private JSONObject extractErrorObject(String text) {
    JSONObject json = extractJsonError(text);
    return (json != null && json.has("error")) ? json.optJSONObject("error") : null;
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
    } catch (Exception ignored) {
      // Malformed JSON inside error text; return null so callers use fallback error handling.
    }
    return null;
  }
}
