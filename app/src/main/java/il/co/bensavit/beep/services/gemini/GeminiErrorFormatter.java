package il.co.bensavit.beep.services.gemini;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.google.ai.client.generativeai.type.GoogleGenerativeAIException;

import org.json.JSONObject;
import org.jsoup.Jsoup;
import org.jsoup.nodes.Document;

import java.io.IOException;
import java.nio.channels.UnresolvedAddressException;
import java.security.GeneralSecurityException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.CancellationException;
import java.util.concurrent.TimeoutException;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Single Source of Truth for normalizing Gemini HTTP, HTML, JSON, and wrapped SDK exception
 * messages into complete, readable single-line summaries for per-task logs and fallback errors.
 *
 * <p><b>Architecture Metadata:</b></p>
 * <ul>
 *   <li><b>Threading Model:</b> Thread-Safe / Stateless Pure Utility</li>
 *   <li><b>Singleton / Scope:</b> N/A (Static Utility Class)</li>
 *   <li><b>Architectural Role:</b> Domain Service / Gemini Error Formatting Helper</li>
 *   <li><b>Statefulness:</b> Stateless</li>
 * </ul>
 */
public final class GeminiErrorFormatter {

  static final int MAX_SUMMARY_LENGTH = 500;
  static final int MAX_TASK_LOG_SUMMARY_LENGTH = 2000;
  private static final int MAX_RELATED_TRAVERSAL_DEPTH = 16;
  private static final int MIN_RELATED_TOKEN_BUDGET = 56;

  private static final class RelatedEntry {
    final String label;
    final String summary;

    RelatedEntry(@NonNull String label, @NonNull String summary) {
      this.label = label;
      this.summary = summary;
    }

    @NonNull
    String formatFull() {
      return " [" + label + ": " + summary + "]";
    }

    @NonNull
    String formatBounded(int maxTokenLength) {
      String full = formatFull();
      if (full.length() <= maxTokenLength) {
        return full;
      }
      String prefix = " [" + label + ": ";
      String suffix = "]";
      int overhead = prefix.length() + suffix.length();
      if (maxTokenLength <= overhead + 1) {
        return truncate(full, maxTokenLength);
      }
      return prefix + truncate(summary, maxTokenLength - overhead) + suffix;
    }
  }

  private static final Pattern HTML_DOCUMENT_PATTERN = Pattern.compile(
      "(?i)(?:<!doctype\\s+html|<(?:html|head|title|body)\\b[^>]*>[^<]*<[a-z/!]|</(?:html|head|title|body|p|div|h[1-6]|script|style)>)");
  private static final Pattern HTML_START_PATTERN = Pattern.compile(
      "(?i)(?:<!doctype\\s+html|<html\\b|<head\\b|<title\\b|<body\\b)");
  private static final String HTML_PROLOGUE_SUBPATTERN =
      "<!--|<!doctype\\b|<\\?xml\\b|<!\\[cdata\\[";
  private static final String HTML_ATTRIBUTE_TAG_SUBPATTERN =
      "<[a-z][a-z0-9-]*+\\s++(?:[a-z_:@][a-z0-9_.:@-]*+\\s++)*[a-z_:@][a-z0-9_.:@-]*+\\s*=";
  private static final Pattern HTML_PREFIX_BOUNDARY_PATTERN = Pattern.compile(
      "(?i)(?:" + HTML_PROLOGUE_SUBPATTERN
          + "|(?<![a-z0-9_$])<(?:html|head|title|body|meta|link|base|style|script|noscript|template|div|p|h[1-6])(?:[\\s/>]|$)"
          + "|" + HTML_ATTRIBUTE_TAG_SUBPATTERN + ")");
  private static final Pattern HTML_JSON_BOUNDARY_PATTERN = Pattern.compile(
      "(?i)(?:" + HTML_PROLOGUE_SUBPATTERN
          + "|(?<![a-z0-9_$])<(?:html|head|title|body|meta|link|base|script|style|noscript|template)(?:[\\s/>]|$)"
          + "|" + HTML_ATTRIBUTE_TAG_SUBPATTERN + ")");
  private static final Pattern HTML_END_PATTERN = Pattern.compile("(?i)</html>");
  private static final Pattern HTML_BODY_END_PATTERN = Pattern.compile("(?i)</body>");
  private static final Pattern HTML_CLOSING_TAG_PATTERN = Pattern.compile(
      "(?i)</(?:html|head|title|body|p|div|h[1-6]|script|style)>");
  private static final Pattern ALREADY_FORMATTED_HTTP_ERROR_PATTERN = Pattern.compile(
      "^HTTP\\s+([1-5]\\d{2})(?::\\s*|\\s+\\(Server responded with\\s+[1-5]\\d{2}\\)$|$)");
  private static final Pattern HTML_STYLE_OR_SCRIPT_PATTERN = Pattern.compile(
      "(?i)<(?:style|script)\\b");
  private static final Pattern TRAILING_SDK_EXCEPTION_PATTERN = Pattern.compile(
      "(?:kotlinx\\.serialization\\.|io\\.ktor\\.|com\\.google\\.ai\\.)[A-Za-z0-9_.$]*(?:Exception|Error)\\b");
  static final String IPV6_CONTINUATION_LOOKAHEAD =
      "(?!(?::[0-9a-fA-F]{1,4}){0,6}::(?:[0-9a-fA-F]{1,4}\\b|(?!\\w))"
          + "|(?::[0-9a-fA-F]{1,4}){7}\\b"
          + "|(?::[0-9a-fA-F]{1,4}){5}:(?:\\d{1,3}\\.){3}\\d{1,3}\\b)";
  private static final Pattern HTTP_ERROR_CODE_PATTERN = Pattern.compile(
      "(?<!:)\\b(4(?:0\\d|1[0-8]|2[1-689]|31|51)|5(?:0[0-8]|1[01]))\\b"
          + IPV6_CONTINUATION_LOOKAHEAD);
  private static final Pattern WHITESPACE_RUN_PATTERN = Pattern.compile("\\s+");

  private GeminiErrorFormatter() {}

  /**
   * Returns {@code true} when {@code text} appears to contain an HTML document or HTML error markup.
   */
  public static boolean looksLikeHtml(@Nullable String text) {
    return text != null && text.indexOf('<') >= 0 && HTML_DOCUMENT_PATTERN.matcher(text).find();
  }

  /**
   * Extracts readable title and body text from an HTML error response, removing {@code <style>},
   * {@code <script>}, {@code <noscript>}, {@code <template>}, and trailing SDK deserialization noise.
   */
  @NonNull
  public static String extractHtmlSummary(@Nullable String text) {
    if (text == null || text.trim().isEmpty()) {
      return "";
    }
    String htmlSlice = sliceHtmlFragment(text);
    Document doc = Jsoup.parse(htmlSlice);
    String title = normalizeWhitespace(doc.title());
    doc.select("style, script, noscript, template").remove();
    String bodyText = normalizeWhitespace(doc.body().text());

    String summary;
    if (!title.isEmpty() && !bodyText.isEmpty()) {
      String lowerTitle = title.toLowerCase(Locale.ROOT);
      String lowerBody = bodyText.toLowerCase(Locale.ROOT);
      if (lowerBody.startsWith(lowerTitle)) {
        summary = bodyText;
      } else if (lowerTitle.startsWith(lowerBody)) {
        summary = title;
      } else {
        summary = title + " - " + bodyText;
      }
    } else if (!title.isEmpty()) {
      summary = title;
    } else if (!bodyText.isEmpty()) {
      summary = bodyText;
    } else {
      summary = normalizeWhitespace(doc.text());
    }

    return summary;
  }

  /**
   * Returns clean text suitable for fallback status-code classification so CSS/script tokens inside
   * HTML error pages (such as {@code font-weight: 500}) cannot trigger false-positive matches.
   */
  @NonNull
  public static String extractCleanTextForClassification(@Nullable String text) {
    if (text == null || text.isEmpty()) {
      return "";
    }
    String trimmed = text.trim();
    Matcher formattedHttpMatcher = ALREADY_FORMATTED_HTTP_ERROR_PATTERN.matcher(trimmed);
    if (formattedHttpMatcher.find()) {
      String remainder = trimmed.substring(formattedHttpMatcher.end());
      if (!containsHtmlPayload(remainder)) {
        return trimmed;
      }
      String codeGroup = formattedHttpMatcher.group(1);
      String htmlSummary = extractHtmlSummary(remainder);
      if (codeGroup != null) {
        return htmlSummary.isEmpty() ? "HTTP " + codeGroup : "HTTP " + codeGroup + ": " + htmlSummary;
      }
      return htmlSummary;
    }
    if (looksLikeHtml(text)) {
      String htmlSummary = extractHtmlSummary(text);
      String prefixCode = extractHtmlPrefixHttpErrorCode(text);
      if (prefixCode != null && !containsHttpErrorCode(htmlSummary, prefixCode)) {
        return htmlSummary.isEmpty() ? "HTTP " + prefixCode : "HTTP " + prefixCode + ": " + htmlSummary;
      }
      return htmlSummary;
    }
    return text;
  }

  /**
   * Normalizes a raw error string (JSON error body, HTML error page, or plain text) into a
   * single-line diagnostic message bounded for user-facing error surfaces.
   */
  @NonNull
  public static String formatErrorMessage(@Nullable String rawMessage) {
    return formatErrorMessage(rawMessage, MAX_SUMMARY_LENGTH);
  }

  /**
   * Normalizes a raw error string into a single-line diagnostic message with an expanded budget
   * for per-task diagnostic logs so multi-hop TCP/IP cause chains are not prematurely clipped.
   */
  @NonNull
  public static String formatErrorMessageForTaskLog(@Nullable String rawMessage) {
    return formatErrorMessage(rawMessage, MAX_TASK_LOG_SUMMARY_LENGTH);
  }

  @NonNull
  private static String formatErrorMessage(@Nullable String rawMessage, int maxLength) {
    if (rawMessage == null || rawMessage.trim().isEmpty()) {
      return "Unknown error";
    }
    String formatted = formatRawMessageCore(rawMessage);
    if (formatted.isEmpty()) {
      return "Unknown error";
    }
    return truncate(formatted, maxLength);
  }

  /**
   * Produces a complete single-line summary for any {@link Throwable}, preserving HTTP status
   * codes, parsed HTML error pages, Gemini JSON error fields, SDK exception types, wrapped
   * root causes, and suppressed transport failures (such as OkHttp multi-route TCP/IP errors).
   */
  @NonNull
  public static String summarizeThrowable(@Nullable Throwable t) {
    return summarizeThrowable(t, MAX_SUMMARY_LENGTH);
  }

  /**
   * Produces an expanded single-line diagnostic summary for per-task logs, preserving deep
   * TCP/IP cause chains and suppressed OkHttp route failures without premature 500-char clipping.
   */
  @NonNull
  public static String summarizeThrowableForTaskLog(@Nullable Throwable t) {
    return summarizeThrowable(t, MAX_TASK_LOG_SUMMARY_LENGTH);
  }

  @NonNull
  static String summarizeThrowable(@Nullable Throwable t, int maxLength) {
    if (t == null) {
      return "Unknown error";
    }
    String primary = formatSingleThrowable(t, shouldIncludeTypeName(t));

    List<RelatedEntry> relatedEntries = new ArrayList<>();
    StringBuilder seenRelated = new StringBuilder();
    Set<Throwable> visited = Collections.newSetFromMap(new IdentityHashMap<>());
    visited.add(t);
    collectRelatedFromNode(t, visited, relatedEntries, seenRelated, 0);

    if (relatedEntries.isEmpty()) {
      return truncate(primary, maxLength);
    }

    String basePrimary = primary.length() <= maxLength ? primary : truncate(primary, maxLength);
    List<RelatedEntry> baseRetained = filterEntriesExcluding(relatedEntries, basePrimary);
    if (baseRetained.isEmpty()) {
      return basePrimary;
    }
    String baseSuffix = joinEntries(baseRetained);
    if (primary.length() <= maxLength
        && primary.length() + baseSuffix.length() <= maxLength) {
      return primary + baseSuffix;
    }

    String candidateSuffix = baseSuffix;
    String boundedPrimary = basePrimary;
    List<RelatedEntry> retainedEntries = baseRetained;
    String retainedSuffix = candidateSuffix;
    for (int i = 0; i <= relatedEntries.size(); i++) {
      int minCauseBudget = Math.min(candidateSuffix.length(), maxLength / 2);
      boundedPrimary = truncate(primary, maxLength - minCauseBudget);
      retainedEntries = filterEntriesExcluding(relatedEntries, boundedPrimary);
      if (retainedEntries.isEmpty()) {
        return truncate(primary, maxLength);
      }
      retainedSuffix = joinEntries(retainedEntries);
      if (retainedSuffix.length() == candidateSuffix.length()) {
        break;
      }
      candidateSuffix = retainedSuffix;
    }
    int remainingForRelated = maxLength - boundedPrimary.length();
    if (remainingForRelated <= 0) {
      return truncate(boundedPrimary, maxLength);
    }
    if (retainedSuffix.length() <= remainingForRelated) {
      return boundedPrimary + retainedSuffix;
    }
    return boundedPrimary + formatBoundedRelatedSuffix(retainedEntries, remainingForRelated);
  }

  private static void collectRelatedFromNode(
      @NonNull Throwable node,
      @NonNull Set<Throwable> visited,
      @NonNull List<RelatedEntry> entries,
      @NonNull StringBuilder seenSummaries,
      int depth
  ) {
    if (depth > MAX_RELATED_TRAVERSAL_DEPTH) {
      return;
    }
    List<Throwable> chainNodes = new ArrayList<>();
    chainNodes.add(node);
    Throwable cause = node.getCause();
    while (cause != null && visited.add(cause)) {
      recordRelatedEntry("cause", cause, entries, seenSummaries);
      chainNodes.add(cause);
      cause = cause.getCause();
    }
    for (Throwable chainNode : chainNodes) {
      for (Throwable sup : chainNode.getSuppressed()) {
        if (sup != null && visited.add(sup)) {
          recordRelatedEntry("suppressed", sup, entries, seenSummaries);
          collectRelatedFromNode(sup, visited, entries, seenSummaries, depth + 1);
        }
      }
    }
  }

  private static void recordRelatedEntry(
      @NonNull String label,
      @NonNull Throwable related,
      @NonNull List<RelatedEntry> entries,
      @NonNull StringBuilder seenSummaries
  ) {
    String summary = formatSingleThrowable(related, true);
    if (!summary.isEmpty() && !containsIgnoreCase(seenSummaries.toString(), summary)) {
      RelatedEntry entry = new RelatedEntry(label, summary);
      entries.add(entry);
      seenSummaries.append(entry.formatFull());
    }
  }

  @NonNull
  private static List<RelatedEntry> filterEntriesExcluding(
      @NonNull List<RelatedEntry> entries,
      @NonNull String existingText
  ) {
    List<RelatedEntry> retained = new ArrayList<>(entries.size());
    for (RelatedEntry entry : entries) {
      if (existingText.isEmpty() || !containsIgnoreCase(existingText, entry.summary)) {
        retained.add(entry);
      }
    }
    return retained;
  }

  @NonNull
  private static String joinEntries(@NonNull List<RelatedEntry> entries) {
    StringBuilder sb = new StringBuilder();
    for (RelatedEntry entry : entries) {
      sb.append(entry.formatFull());
    }
    return sb.toString();
  }

  @NonNull
  private static String formatBoundedRelatedSuffix(
      @NonNull List<RelatedEntry> entries,
      int budget
  ) {
    if (budget <= 0 || entries.isEmpty()) {
      return "";
    }
    int totalCount = entries.size();
    if (totalCount == 1) {
      return entries.get(0).formatBounded(budget);
    }
    int[] fullLengths = new int[totalCount];
    int minRequired = 0;
    int count = 0;
    for (int i = 0; i < totalCount; i++) {
      int fullLength = entries.get(i).formatFull().length();
      int entryMin = Math.min(fullLength, MIN_RELATED_TOKEN_BUDGET);
      if (count > 0 && minRequired + entryMin > budget) {
        break;
      }
      fullLengths[i] = fullLength;
      minRequired += entryMin;
      count++;
    }
    if (count == 1) {
      return entries.get(0).formatBounded(budget);
    }
    int[] allocated = new int[count];
    boolean[] fixed = new boolean[count];
    int remainingBudget = budget;
    int remainingCount = count;
    while (remainingCount > 0) {
      int fairShare = remainingBudget / remainingCount;
      boolean anyFixed = false;
      for (int i = 0; i < count; i++) {
        if (!fixed[i] && fullLengths[i] <= fairShare) {
          allocated[i] = fullLengths[i];
          fixed[i] = true;
          remainingBudget -= fullLengths[i];
          remainingCount--;
          anyFixed = true;
        }
      }
      if (!anyFixed) {
        int baseShare = remainingBudget / remainingCount;
        int extra = remainingBudget % remainingCount;
        for (int i = 0; i < count; i++) {
          if (!fixed[i]) {
            allocated[i] = baseShare + (extra-- > 0 ? 1 : 0);
          }
        }
        break;
      }
    }
    StringBuilder sb = new StringBuilder(budget);
    for (int i = 0; i < count; i++) {
      if (allocated[i] > 0) {
        sb.append(entries.get(i).formatBounded(allocated[i]));
      }
    }
    return truncate(sb.toString(), budget);
  }

  /**
   * Formats an HTTP error response from {@code HttpURLConnection} so that the HTTP status code is
   * never lost and HTML error bodies are distilled into readable text.
   */
  @NonNull
  public static String formatHttpStatusError(@Nullable String parsedMessage, int responseCode) {
    String clean = parsedMessage != null ? parsedMessage.trim() : "";
    if (looksLikeHtml(clean)) {
      clean = extractHtmlSummary(clean);
    }
    return formatNormalizedHttpStatusError(clean, responseCode);
  }

  @NonNull
  static String formatNormalizedHttpStatusError(@Nullable String sanitizedMessage, int responseCode) {
    return formatNormalizedHttpStatusError(sanitizedMessage, responseCode, MAX_SUMMARY_LENGTH);
  }

  @NonNull
  static String formatNormalizedHttpStatusError(
      @Nullable String sanitizedMessage,
      int responseCode,
      int maxLength
  ) {
    return truncate(formatNormalizedHttpStatusErrorCore(sanitizedMessage, responseCode), maxLength);
  }

  @NonNull
  private static String formatNormalizedHttpStatusErrorCore(
      @Nullable String sanitizedMessage,
      int responseCode
  ) {
    String clean = normalizeWhitespace(sanitizedMessage);
    if (clean.isEmpty()) {
      return responseCode > 0 ? "HTTP " + responseCode : "Unknown error";
    }
    if (responseCode <= 0) {
      return clean;
    }
    if (clean.equals("Server responded with " + responseCode)) {
      return "HTTP " + responseCode + " (" + clean + ")";
    }
    String httpPrefix = "HTTP " + responseCode;
    if (clean.toUpperCase(Locale.ROOT).startsWith(httpPrefix)) {
      return clean;
    }
    return httpPrefix + ": " + clean;
  }

  @NonNull
  private static String formatSingleThrowable(@NonNull Throwable t, boolean includeType) {
    String typeName = t.getClass().getSimpleName();
    if (typeName.isEmpty()) {
      typeName = t.getClass().getName();
    }
    String rawMsg = t.getMessage();
    String formattedMsg = formatRawMessageCore(rawMsg);
    if (formattedMsg.isEmpty()) {
      return typeName;
    }
    if (includeType && !formattedMsg.startsWith(typeName)) {
      return typeName + ": " + formattedMsg;
    }
    return formattedMsg;
  }

  private static boolean shouldIncludeTypeName(@NonNull Throwable t) {
    return t instanceof GoogleGenerativeAIException
        || t instanceof IOException
        || t instanceof TimeoutException
        || t instanceof CancellationException
        || t instanceof SecurityException
        || t instanceof GeneralSecurityException
        || t instanceof UnresolvedAddressException
        || t instanceof Error;
  }

  @NonNull
  private static String formatRawMessageCore(@Nullable String raw) {
    if (raw == null || raw.trim().isEmpty()) {
      return "";
    }

    JSONObject errorObj = extractErrorObject(raw);
    if (errorObj != null) {
      int code = errorObj.optInt("code", 0);
      String status = GeminiJson.optNonNullString(errorObj, "status").trim();
      String message = GeminiJson.optNonNullString(errorObj, "message").trim();
      if (looksLikeHtml(message)) {
        message = extractHtmlSummary(message);
      } else {
        message = normalizeWhitespace(message);
      }

      if (code > 0 || !status.isEmpty() || !message.isEmpty()) {
        StringBuilder sb = new StringBuilder();
        if (code > 0) {
          sb.append("HTTP ").append(code);
        }
        if (!status.isEmpty()) {
          if (sb.length() > 0) {
            sb.append(" (").append(status).append(")");
          } else {
            sb.append(status);
          }
        }
        if (!message.isEmpty()) {
          if (sb.length() > 0) {
            sb.append(": ");
          }
          sb.append(message);
        }
        return sb.toString();
      }
    }

    String trimmed = raw.trim();
    Matcher formattedHttpMatcher = ALREADY_FORMATTED_HTTP_ERROR_PATTERN.matcher(trimmed);
    if (formattedHttpMatcher.find()) {
      String remainder = trimmed.substring(formattedHttpMatcher.end());
      if (!containsHtmlPayload(remainder)) {
        return normalizeWhitespace(trimmed);
      }
      String codeGroup = formattedHttpMatcher.group(1);
      int statusCode = codeGroup != null ? Integer.parseInt(codeGroup) : 0;
      String htmlSummary = extractHtmlSummary(remainder);
      return formatNormalizedHttpStatusErrorCore(htmlSummary, statusCode);
    }

    if (looksLikeHtml(raw)) {
      String htmlSummary = extractHtmlSummary(raw);
      String httpCode = extractHtmlPrefixHttpErrorCode(raw);
      if (httpCode == null) {
        httpCode = extractFirstHttpErrorCode(htmlSummary);
      }
      if (htmlSummary.isEmpty()) {
        return httpCode != null ? "HTML error (HTTP " + httpCode + ")" : "HTML error";
      }
      if (httpCode != null) {
        return "HTML error (HTTP " + httpCode + "): " + htmlSummary;
      }
      return "HTML error: " + htmlSummary;
    }

    return normalizeWhitespace(raw);
  }

  private static boolean containsHtmlPayload(@NonNull String text) {
    if (!looksLikeHtml(text)) {
      return false;
    }
    return HTML_PREFIX_BOUNDARY_PATTERN.matcher(text.trim()).lookingAt()
        || HTML_START_PATTERN.matcher(text).find()
        || HTML_STYLE_OR_SCRIPT_PATTERN.matcher(text).find();
  }

  @NonNull
  private static String sliceHtmlFragment(@NonNull String text) {
    int start = 0;
    Matcher startMatcher = HTML_START_PATTERN.matcher(text);
    if (startMatcher.find()) {
      start = startMatcher.start();
    }

    int end = text.length();
    Matcher endMatcher = HTML_END_PATTERN.matcher(text);
    boolean foundDocumentEnd = endMatcher.find(start);
    if (foundDocumentEnd) {
      end = endMatcher.end();
    } else {
      Matcher bodyEndMatcher = HTML_BODY_END_PATTERN.matcher(text);
      if (bodyEndMatcher.find(start)) {
        end = bodyEndMatcher.end();
        foundDocumentEnd = true;
      }
    }
    if (!foundDocumentEnd) {
      Matcher trailingException = TRAILING_SDK_EXCEPTION_PATTERN.matcher(text);
      trailingException.region(start, text.length());
      while (trailingException.find()) {
        int matchStart = trailingException.start();
        if (text.lastIndexOf('>', matchStart) >= start
            && (isPrecededByClosingTag(text, start, matchStart)
                || !HTML_CLOSING_TAG_PATTERN.matcher(text).find(matchStart))) {
          end = matchStart;
          break;
        }
      }
    }
    return text.substring(start, end);
  }

  private static boolean isPrecededByClosingTag(@NonNull String text, int start, int index) {
    int i = index - 1;
    while (i >= start && Character.isWhitespace(text.charAt(i))) {
      i--;
    }
    if (i < start || text.charAt(i) != '>') {
      return false;
    }
    int openBracket = text.lastIndexOf('<', i);
    if (openBracket < start || openBracket + 1 >= i || text.charAt(openBracket + 1) != '/') {
      return false;
    }
    String closingTag = text.substring(openBracket, i + 1);
    return HTML_CLOSING_TAG_PATTERN.matcher(closingTag).matches()
        && !closingTag.equalsIgnoreCase("</style>")
        && !closingTag.equalsIgnoreCase("</script>");
  }

  @Nullable
  private static String extractFirstHttpErrorCode(@NonNull String text) {
    Matcher matcher = HTTP_ERROR_CODE_PATTERN.matcher(text);
    return matcher.find() ? matcher.group(1) : null;
  }

  @Nullable
  private static String extractHtmlPrefixHttpErrorCode(@NonNull String text) {
    Matcher startMatcher = HTML_PREFIX_BOUNDARY_PATTERN.matcher(text);
    if (startMatcher.find() && startMatcher.start() > 0) {
      return extractFirstHttpErrorCode(text.substring(0, startMatcher.start()));
    }
    return null;
  }

  @Nullable
  static JSONObject extractErrorObject(@Nullable String text) {
    if (text == null || !text.contains("\"error\"")) {
      return null;
    }
    int htmlDocStart = findHtmlDocumentStart(text);
    int searchLimit = htmlDocStart >= 0 ? htmlDocStart : text.length();
    int pos = 0;
    while (pos < searchLimit) {
      int jsonStart = text.indexOf('{', pos);
      if (jsonStart < 0 || jsonStart >= searchLimit) {
        return null;
      }
      int jsonEnd = findMatchingBraceEnd(text, jsonStart);
      if (jsonEnd == -1) {
        pos = jsonStart + 1;
        continue;
      }
      int errorKeyIndex = text.indexOf("\"error\"", jsonStart);
      boolean containsErrorKey = errorKeyIndex > jsonStart && errorKeyIndex < jsonEnd;
      if (containsErrorKey) {
        try {
          JSONObject json = new JSONObject(text.substring(jsonStart, jsonEnd + 1));
          JSONObject errorObj = json.optJSONObject("error");
          if (errorObj != null) {
            return errorObj;
          }
        } catch (Exception ignored) {
          // Malformed JSON block; continue scanning inside this block for a nested JSON error object.
        }
        pos = jsonStart + 1;
      } else {
        pos = jsonEnd + 1;
      }
    }
    return null;
  }

  private static int findHtmlDocumentStart(@NonNull String text) {
    if (!looksLikeHtml(text)) {
      return -1;
    }
    Matcher startMatcher = HTML_JSON_BOUNDARY_PATTERN.matcher(text);
    return startMatcher.find() ? startMatcher.start() : -1;
  }

  private static int findMatchingBraceEnd(@NonNull String text, int start) {
    int depth = 0;
    boolean inString = false;
    boolean escaped = false;
    for (int i = start; i < text.length(); i++) {
      char c = text.charAt(i);
      if (inString) {
        if (escaped) {
          escaped = false;
        } else if (c == '\\') {
          escaped = true;
        } else if (c == '"') {
          inString = false;
        }
      } else if (c == '"') {
        inString = true;
      } else if (c == '{') {
        depth++;
      } else if (c == '}') {
        depth--;
        if (depth == 0) {
          return i;
        }
      }
    }
    return -1;
  }

  private static boolean containsHttpErrorCode(@NonNull String text, @NonNull String code) {
    Matcher matcher = HTTP_ERROR_CODE_PATTERN.matcher(text);
    while (matcher.find()) {
      if (code.equals(matcher.group(1))) {
        return true;
      }
    }
    return false;
  }

  private static boolean containsIgnoreCase(@NonNull String haystack, @NonNull String needle) {
    return haystack.toLowerCase(Locale.ROOT).contains(needle.toLowerCase(Locale.ROOT));
  }

  @NonNull
  static String normalizeWhitespace(@Nullable String text) {
    if (text == null || text.isEmpty()) {
      return "";
    }
    return WHITESPACE_RUN_PATTERN.matcher(text).replaceAll(" ").trim();
  }

  @NonNull
  static String truncate(@NonNull String text, int maxLength) {
    if (maxLength <= 0) {
      return "";
    }
    if (text.length() <= maxLength) {
      return text;
    }
    if (maxLength == 1) {
      return "…";
    }
    int cut = maxLength - 1;
    if (Character.isHighSurrogate(text.charAt(cut - 1))) {
      cut--;
    }
    return text.substring(0, cut) + "…";
  }

  static boolean isOutOfMemoryError(@Nullable Throwable t) {
    Throwable current = t;
    for (int depth = 0; current != null && depth <= MAX_RELATED_TRAVERSAL_DEPTH; depth++) {
      if (current instanceof OutOfMemoryError) {
        return true;
      }
      current = current.getCause();
    }
    return false;
  }
}
