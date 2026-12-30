package il.co.bensavit.beep.services.gemini;

import android.content.Context;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.google.ai.client.generativeai.type.QuotaExceededException;
import com.google.ai.client.generativeai.type.RequestTimeoutException;

import org.json.JSONObject;

import java.io.EOFException;
import java.io.InterruptedIOException;
import java.net.ProtocolException;
import java.net.SocketException;
import java.net.SocketTimeoutException;
import java.net.UnknownHostException;
import java.net.UnknownServiceException;
import java.nio.channels.ClosedChannelException;
import java.nio.channels.UnresolvedAddressException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.IdentityHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.TimeoutException;
import java.util.function.Predicate;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import javax.net.ssl.SSLException;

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

  /**
   * Classification of retryable Gemini failure causes used to drive fallback policy,
   * cooldown TTLs, and localized UI progress explanations.
   */
  public enum FallbackReason {
    NONE,
    QUOTA_OR_RATE_LIMIT,
    MODEL_NOT_FOUND,
    SERVER_ERROR,
    REQUEST_TIMEOUT
  }

  private static final Pattern VERSION_PATTERN =
      Pattern.compile("^gemini-(\\d+)(?:\\.(\\d+))?(?:\\.(\\d+))?", Pattern.CASE_INSENSITIVE);
  private static final Pattern ALIAS_SUFFIX_PATTERN =
      Pattern.compile("(?:-(?:latest|exp(?:-[a-z0-9-]+)?|preview(?:-[a-z0-9-]+)?|\\d{3,4}))+$", Pattern.CASE_INSENSITIVE);
  private static final Pattern STRICT_QUOTA_CODE_PATTERN =
      Pattern.compile("(?<!:)\\b429\\b" + GeminiErrorFormatter.IPV6_CONTINUATION_LOOKAHEAD);
  private static final Pattern UNAVAILABLE_CODE_PATTERN =
      Pattern.compile("(?<!:)\\b503\\b" + GeminiErrorFormatter.IPV6_CONTINUATION_LOOKAHEAD);
  private static final Pattern NOT_FOUND_CODE_PATTERN =
      Pattern.compile("(?<!:)\\b404\\b" + GeminiErrorFormatter.IPV6_CONTINUATION_LOOKAHEAD);
  private static final Pattern SERVER_ERROR_CODE_PATTERN =
      Pattern.compile("(?<!:)\\b50[0-4]\\b" + GeminiErrorFormatter.IPV6_CONTINUATION_LOOKAHEAD);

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
   * Extracts a canonical model family identifier by stripping trailing snapshot/alias suffixes
   * (such as {@code -latest}, {@code -001}, {@code -preview-...}, or {@code -exp...}) so models
   * sharing the same underlying quota bucket can be de-prioritized in favor of distinct families.
   */
  public String getCanonicalModelFamily(String modelId) {
    String normalized = GeminiModelCatalog.normalizeModelId(modelId);
    if (normalized == null || normalized.isEmpty()) {
      return "";
    }
    String lower = normalized.toLowerCase(Locale.ROOT);
    String stripped = ALIAS_SUFFIX_PATTERN.matcher(lower).replaceAll("");
    return stripped.isEmpty() ? lower : stripped;
  }

  /**
   * Builds a bounded, cooldown-aware, family-diverse fallback queue from selectable models.
   *
   * <p>Models are prioritized into six ordered tiers:
   * (1) healthy primary family representatives,
   * (2) healthy secondary aliases within an unblocked family,
   * (3) healthy primary representatives belonging to a cooldown-blocked or deprioritized family,
   * (4) healthy secondary aliases belonging to a cooldown-blocked or deprioritized family,
   * (5) cooled-down primary family representatives (soft deprioritization — never hard-excluded),
   * (6) cooled-down secondary aliases.
   * The resulting list is truncated to {@code maxCandidates} when {@code maxCandidates > 0}.</p>
   */
  public List<String> selectFallbackCandidates(
      List<String> models,
      Predicate<String> isInCooldown,
      int maxCandidates
  ) {
    return selectFallbackCandidates(models, isInCooldown, Collections.emptySet(), maxCandidates);
  }

  public List<String> selectFallbackCandidates(
      List<String> models,
      Predicate<String> isInCooldown,
      Set<String> deprioritizedFamilies,
      int maxCandidates
  ) {
    return selectFallbackCandidates(models, isInCooldown, null, deprioritizedFamilies, maxCandidates);
  }

  public List<String> selectFallbackCandidates(
      List<String> models,
      Predicate<String> isInCooldown,
      Predicate<String> isFamilyCooldownActive,
      Set<String> deprioritizedFamilies,
      int maxCandidates
  ) {
    List<String> prioritized = getPrioritizedModels(models);
    if (prioritized.isEmpty()) {
      return prioritized;
    }

    Predicate<String> cooldownPredicate = isInCooldown != null ? isInCooldown : m -> false;
    List<String> healthyPrimary = new ArrayList<>();
    List<String> healthySecondary = new ArrayList<>();
    List<String> blockedFamilyPrimary = new ArrayList<>();
    List<String> blockedFamilySecondary = new ArrayList<>();
    List<String> cooledPrimary = new ArrayList<>();
    List<String> cooledSecondary = new ArrayList<>();

    Set<String> blockedFamilies = new LinkedHashSet<>();
    if (deprioritizedFamilies != null) {
      for (String family : deprioritizedFamilies) {
        String canonicalFamily = getCanonicalModelFamily(family);
        if (!canonicalFamily.isEmpty()) {
          blockedFamilies.add(canonicalFamily);
        }
      }
    }
    int count = prioritized.size();
    String[] families = new String[count];
    boolean[] cooled = new boolean[count];
    for (int i = 0; i < count; i++) {
      String model = prioritized.get(i);
      families[i] = getCanonicalModelFamily(model);
      cooled[i] = cooldownPredicate.test(model);
      if (cooled[i] && (isFamilyCooldownActive == null || isFamilyCooldownActive.test(model))) {
        blockedFamilies.add(families[i]);
      }
    }

    Set<String> healthyFamilies = new LinkedHashSet<>();
    Set<String> blockedHealthyFamilies = new LinkedHashSet<>();
    Set<String> cooledFamilies = new LinkedHashSet<>();

    for (int i = 0; i < count; i++) {
      String model = prioritized.get(i);
      String family = families[i];
      if (cooled[i]) {
        if (cooledFamilies.add(family)) {
          cooledPrimary.add(model);
        } else {
          cooledSecondary.add(model);
        }
      } else {
        if (blockedFamilies.contains(family)) {
          if (blockedHealthyFamilies.add(family)) {
            blockedFamilyPrimary.add(model);
          } else {
            blockedFamilySecondary.add(model);
          }
        } else if (healthyFamilies.add(family)) {
          healthyPrimary.add(model);
        } else {
          healthySecondary.add(model);
        }
      }
    }

    List<String> ordered = new ArrayList<>(prioritized.size());
    ordered.addAll(healthyPrimary);
    ordered.addAll(healthySecondary);
    ordered.addAll(blockedFamilyPrimary);
    ordered.addAll(blockedFamilySecondary);
    ordered.addAll(cooledPrimary);
    ordered.addAll(cooledSecondary);

    if (maxCandidates > 0 && ordered.size() > maxCandidates) {
      return new ArrayList<>(ordered.subList(0, maxCandidates));
    }
    return ordered;
  }

  private static final class ParsedCause {
    final Throwable throwable;
    @Nullable
    final String rawMessage;
    @Nullable
    final JSONObject errorObj;
    @Nullable
    private String cleanLowerMessage;

    ParsedCause(Throwable throwable) {
      this.throwable = throwable;
      this.rawMessage = throwable.getMessage();
      this.errorObj = rawMessage != null ? GeminiErrorFormatter.extractErrorObject(rawMessage) : null;
    }

    String getCleanLowerMessage() {
      if (cleanLowerMessage == null) {
        if (rawMessage == null) {
          cleanLowerMessage = "";
        } else {
          cleanLowerMessage = GeminiErrorFormatter
              .extractCleanTextForClassification(rawMessage)
              .toLowerCase(Locale.ROOT);
        }
      }
      return cleanLowerMessage;
    }
  }

  /**
   * Classifies a Gemini failure into a structured {@link FallbackReason}, returning
   * {@link FallbackReason#NONE} when the error should not trigger model fallback.
   */
  public FallbackReason classifyFallbackReason(Throwable t, boolean isAutoMode) {
    if (t == null) {
      return FallbackReason.NONE;
    }
    List<ParsedCause> chain = collectCauseChain(t);
    for (ParsedCause cause : chain) {
      if (cause.rawMessage != null && isNotFoundCause(cause)) {
        return FallbackReason.MODEL_NOT_FOUND;
      }
    }
    for (ParsedCause cause : chain) {
      if (cause.throwable instanceof QuotaExceededException
          || (cause.rawMessage != null && isStrictQuotaOrRateLimitCause(cause))) {
        return FallbackReason.QUOTA_OR_RATE_LIMIT;
      }
    }
    for (ParsedCause cause : chain) {
      if (cause.rawMessage != null && isServiceUnavailableCause(cause)) {
        return FallbackReason.SERVER_ERROR;
      }
    }
    if (isAutoMode) {
      for (ParsedCause cause : chain) {
        if (cause.rawMessage != null && isServerErrorCause(cause)) {
          return FallbackReason.SERVER_ERROR;
        }
      }
      for (ParsedCause cause : chain) {
        if (isTimeoutThrowable(cause.throwable)) {
          return FallbackReason.REQUEST_TIMEOUT;
        }
      }
    }
    return FallbackReason.NONE;
  }

  /**
   * Returns true if a failed Gemini request should fall back to another selectable model.
   * Both auto and explicit selections fall back on quota/rate-limit/503 and 404 errors;
   * auto mode also falls back on 5xx server errors and SDK per-attempt request timeouts.
   */
  public boolean shouldFallback(Throwable t, boolean isAutoMode) {
    return classifyFallbackReason(t, isAutoMode) != FallbackReason.NONE;
  }

  public boolean isQuotaOrRateLimitError(Throwable t) {
    if (t == null) {
      return false;
    }
    List<ParsedCause> chain = collectCauseChain(t);
    for (ParsedCause cause : chain) {
      if (cause.throwable instanceof QuotaExceededException
          || (cause.rawMessage != null
              && (isStrictQuotaOrRateLimitCause(cause) || isServiceUnavailableCause(cause)))) {
        return true;
      }
    }
    return false;
  }

  public boolean isNotFoundError(Throwable t) {
    if (t == null) {
      return false;
    }
    for (ParsedCause cause : collectCauseChain(t)) {
      if (cause.rawMessage != null && isNotFoundCause(cause)) {
        return true;
      }
    }
    return false;
  }

  public boolean isServerError(Throwable t) {
    if (t == null) {
      return false;
    }
    for (ParsedCause cause : collectCauseChain(t)) {
      if (cause.rawMessage != null && isServerErrorCause(cause)) {
        return true;
      }
    }
    return false;
  }

  public boolean isRequestTimeoutError(Throwable t) {
    if (t == null) {
      return false;
    }
    for (ParsedCause cause : collectCauseChain(t)) {
      if (isTimeoutThrowable(cause.throwable)) {
        return true;
      }
    }
    return false;
  }

  private List<ParsedCause> collectCauseChain(Throwable t) {
    List<ParsedCause> chain = new ArrayList<>();
    Set<Throwable> visited = Collections.newSetFromMap(new IdentityHashMap<>());
    collectCauseChainRecursive(t, visited, chain, 0);
    return chain;
  }

  private void collectCauseChainRecursive(
      @Nullable Throwable start,
      Set<Throwable> visited,
      List<ParsedCause> chain,
      int depth
  ) {
    if (start == null || depth > 16) {
      return;
    }
    List<Throwable> nodes = new ArrayList<>();
    Throwable current = start;
    while (current != null && visited.add(current)) {
      chain.add(new ParsedCause(current));
      nodes.add(current);
      current = current.getCause();
    }
    for (Throwable node : nodes) {
      for (Throwable sup : node.getSuppressed()) {
        if (sup != null) {
          collectCauseChainRecursive(sup, visited, chain, depth + 1);
        }
      }
    }
  }

  boolean isTransportNetworkException(@Nullable Throwable t) {
    return isTransportNetworkException(t, Collections.newSetFromMap(new IdentityHashMap<>()));
  }

  private boolean isTransportNetworkException(@Nullable Throwable t, Set<Throwable> visited) {
    if (t == null || !visited.add(t)) {
      return false;
    }
    if (isDirectTransportNetworkException(t)) {
      return true;
    }
    Throwable cause = t.getCause();
    if (isTransportNetworkException(cause, visited)) {
      String msg = t.getMessage();
      return msg == null || msg.equals(cause.toString()) || msg.equals(cause.getMessage());
    }
    return false;
  }

  private boolean isDirectTransportNetworkException(@NonNull Throwable t) {
    if (t instanceof SocketException
        || t instanceof UnknownHostException
        || t instanceof UnknownServiceException
        || t instanceof SSLException
        || t instanceof EOFException
        || t instanceof ProtocolException
        || t instanceof InterruptedIOException
        || t instanceof ClosedChannelException
        || t instanceof UnresolvedAddressException) {
      return true;
    }
    String className = t.getClass().getName();
    return "io.ktor.client.plugins.HttpRequestTimeoutException".equals(className)
        || "io.ktor.client.network.sockets.ConnectTimeoutException".equals(className)
        || "okhttp3.internal.connection.RouteException".equals(className)
        || "okhttp3.internal.http2.StreamResetException".equals(className)
        || "okhttp3.internal.http2.ConnectionShutdownException".equals(className)
        || "android.system.ErrnoException".equals(className)
        || "android.system.GaiException".equals(className);
  }

  private boolean isTimeoutThrowable(Throwable cause) {
    if (cause instanceof RequestTimeoutException
        || cause instanceof SocketTimeoutException
        || cause instanceof TimeoutException) {
      return true;
    }
    if (cause instanceof InterruptedIOException) {
      String msg = cause.getMessage();
      if (msg != null) {
        String lower = msg.toLowerCase(Locale.ROOT);
        if (lower.contains("timeout")
            || lower.contains("timed out")
            || lower.contains("deadline reached")) {
          return true;
        }
      }
    }
    String className = cause.getClass().getName();
    return "io.ktor.client.plugins.HttpRequestTimeoutException".equals(className)
        || "io.ktor.client.network.sockets.ConnectTimeoutException".equals(className)
        || "kotlinx.coroutines.TimeoutCancellationException".equals(className)
        || "com.google.ai.client.generativeai.common.RequestTimeoutException".equals(className);
  }

  private boolean isStrictQuotaOrRateLimitCause(ParsedCause cause) {
    if (isTransportNetworkException(cause.throwable)) {
      return false;
    }
    JSONObject errorObj = cause.errorObj;
    if (errorObj != null) {
      int code = errorObj.optInt("code", 0);
      String status = GeminiJson.optNonNullString(errorObj, "status").trim();
      if (code == 429 || "RESOURCE_EXHAUSTED".equalsIgnoreCase(status)) {
        return true;
      }
      if (code != 0 || !status.isEmpty()) {
        return false;
      }
    }
    String lower = cause.getCleanLowerMessage();
    return STRICT_QUOTA_CODE_PATTERN.matcher(lower).find()
        || lower.contains("quota")
        || lower.contains("resource_exhausted")
        || lower.contains("too many requests")
        || lower.contains("rate limit");
  }

  private boolean isServiceUnavailableCause(ParsedCause cause) {
    if (isTransportNetworkException(cause.throwable)) {
      return false;
    }
    JSONObject errorObj = cause.errorObj;
    if (errorObj != null) {
      int code = errorObj.optInt("code", 0);
      String status = GeminiJson.optNonNullString(errorObj, "status").trim();
      if (code == 503 || "UNAVAILABLE".equalsIgnoreCase(status)) {
        return true;
      }
      if (code != 0 || !status.isEmpty()) {
        return false;
      }
    }
    String lower = cause.getCleanLowerMessage();
    return UNAVAILABLE_CODE_PATTERN.matcher(lower).find()
        || lower.contains("unavailable")
        || lower.contains("overloaded");
  }

  private static boolean isLocalNotFoundExceptionMessage(String lower) {
    if (lower == null || lower.isEmpty()) {
      return false;
    }
    String normalized = lower.replace('_', ' ');
    if (normalized.contains("file not found")
        || normalized.contains("key not found")
        || normalized.contains("path not found")) {
      return true;
    }
    boolean hasApiKey = normalized.contains("api key") || normalized.contains("apikey");
    if (hasApiKey) {
      if (normalized.contains("not found")
          || normalized.contains("missing")
          || normalized.contains("required")
          || normalized.contains("not set")
          || normalized.contains("not configured")) {
        return true;
      }
    }
    return normalized.contains("missing api key")
        || normalized.contains("missing apikey")
        || normalized.contains("no api key")
        || normalized.contains("no apikey");
  }

  private boolean isNotFoundCause(ParsedCause cause) {
    if (isTransportNetworkException(cause.throwable)) {
      return false;
    }
    String lower = cause.getCleanLowerMessage();
    if (isLocalNotFoundExceptionMessage(lower)) {
      return false;
    }
    JSONObject errorObj = cause.errorObj;
    if (errorObj != null) {
      int code = errorObj.optInt("code", 0);
      String status = GeminiJson.optNonNullString(errorObj, "status").trim();
      if (code == 404 || "NOT_FOUND".equalsIgnoreCase(status)) {
        return true;
      }
      if (code != 0 || !status.isEmpty()) {
        return false;
      }
    }
    return NOT_FOUND_CODE_PATTERN.matcher(lower).find()
        || lower.contains("not_found")
        || (lower.contains("model") && lower.contains("not found"));
  }

  private boolean isServerErrorCause(ParsedCause cause) {
    if (isTransportNetworkException(cause.throwable)) {
      return false;
    }
    JSONObject errorObj = cause.errorObj;
    if (errorObj != null) {
      int code = errorObj.optInt("code", 0);
      String status = GeminiJson.optNonNullString(errorObj, "status").trim();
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
    String lower = cause.getCleanLowerMessage();
    return SERVER_ERROR_CODE_PATTERN.matcher(lower).find()
        || lower.contains("internal server error")
        || lower.contains("internal error")
        || lower.contains("bad gateway")
        || lower.contains("service unavailable")
        || lower.contains("gateway timeout");
  }

  public String getGeminiErrorMessage(String rawMessage, String modelName, Context context) {
    if (rawMessage == null || context == null) return null;
    String cleanMessage = GeminiErrorFormatter.extractCleanTextForClassification(rawMessage);
    String lower = cleanMessage.toLowerCase(Locale.ROOT);
    boolean isLocalNotFound = isLocalNotFoundExceptionMessage(lower);
    JSONObject errorObj = GeminiErrorFormatter.extractErrorObject(rawMessage);
    if (errorObj != null) {
      int code = errorObj.optInt("code", 0);
      String status = GeminiJson.optNonNullString(errorObj, "status").trim();
      if (code == 404 || "NOT_FOUND".equalsIgnoreCase(status)) {
        if (isLocalNotFound) {
          return null;
        }
        return context.getString(R.string.error_gemini_model_not_found, modelName);
      }
      String message = GeminiJson.optNonNullString(errorObj, "message");
      String cleanMessageText = GeminiErrorFormatter.looksLikeHtml(message)
          ? GeminiErrorFormatter.extractHtmlSummary(message)
          : GeminiErrorFormatter.normalizeWhitespace(message);
      if (code > 0 && !cleanMessageText.isEmpty()) {
        return context.getString(
            R.string.error_gemini_response_code,
            code,
            GeminiErrorFormatter.truncate(cleanMessageText, GeminiErrorFormatter.MAX_SUMMARY_LENGTH));
      }
      if (code != 0 || !status.isEmpty()) {
        return null;
      }
    }

    if (!isLocalNotFound
        && (NOT_FOUND_CODE_PATTERN.matcher(cleanMessage).find()
            || lower.contains("not_found")
            || (lower.contains("model") && lower.contains("not found")))) {
      return context.getString(R.string.error_gemini_model_not_found, modelName);
    }
    return null;
  }
}
