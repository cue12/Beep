package il.co.bensavit.beep.services.gemini;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.google.ai.client.generativeai.type.GoogleGenerativeAIException;

import org.json.JSONObject;
import org.jsoup.Jsoup;
import org.jsoup.nodes.Document;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Set;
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

  private static final Pattern HTML_DOCUMENT_PATTERN = Pattern.compile(
      "(?i)(?:<!doctype\\s+html|<(?:html|head|title|body)\\b[^>]*>[^<]*<[a-z/!]|</(?:html|head|title|body|p|div|h[1-6]|script|style)>)");
  private static final Pattern HTML_START_PATTERN = Pattern.compile(
      "(?i)(?:<!doctype\\s+html|<html\\b|<head\\b|<title\\b|<body\\b)");
  private static final Pattern HTML_JSON_BOUNDARY_PATTERN = Pattern.compile(
      "(?i)(?:<!doctype\\s+html|<html\\b|<head\\b|<title\\b|<body\\b|<script\\b|<style\\b)");
  private static final Pattern HTML_END_PATTERN = Pattern.compile("(?i)</html>");
  private static final Pattern HTML_BODY_END_PATTERN = Pattern.compile("(?i)</body>");
  private static final Pattern HTML_CLOSING_TAG_PATTERN = Pattern.compile(
      "(?i)</(?:html|head|title|body|p|div|h[1-6]|script|style)>");
  private static final Pattern ALREADY_FORMATTED_HTTP_ERROR_PATTERN = Pattern.compile(
      "^HTTP\\s+([1-5]\\d{2})(?::\\s*|\\s+\\(Server responded with\\s+[1-5]\\d{2}\\)$|$)");
  private static final Pattern HTML_FRAGMENT_START_PATTERN = Pattern.compile(
      "(?i)(?:<!doctype\\s+html|<(?:html|head|title|body|script|style|div|p|h[1-6])\\b)");
  private static final Pattern HTML_STYLE_OR_SCRIPT_PATTERN = Pattern.compile(
      "(?i)<(?:style|script)\\b");
  private static final Pattern TRAILING_SDK_EXCEPTION_PATTERN = Pattern.compile(
      "(?:kotlinx\\.serialization\\.|io\\.ktor\\.|com\\.google\\.ai\\.)[A-Za-z0-9_.$]*(?:Exception|Error)\\b");
  private static final Pattern HTTP_ERROR_CODE_PATTERN = Pattern.compile(
      "(?<!:)\\b(4(?:0\\d|1[0-8]|2[1-689]|31|51)|5(?:0[0-8]|1[01]))\\b");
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
   * {@code <script>}, {@code <noscript>}, and trailing SDK deserialization noise.
   */
  @NonNull
  public static String extractHtmlSummary(@Nullable String text) {
    if (text == null || text.trim().isEmpty()) {
      return "";
    }
    String htmlSlice = sliceHtmlFragment(text);
    Document doc = Jsoup.parse(htmlSlice);
    String title = normalizeWhitespace(doc.title());
    doc.select("style, script, noscript").remove();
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
      Matcher startMatcher = HTML_START_PATTERN.matcher(text);
      if (startMatcher.find() && startMatcher.start() > 0) {
        String prefixCode = extractFirstHttpErrorCode(text.substring(0, startMatcher.start()));
        if (prefixCode != null && !containsWholeWord(htmlSummary, prefixCode)) {
          return htmlSummary.isEmpty() ? "HTTP " + prefixCode : "HTTP " + prefixCode + ": " + htmlSummary;
        }
      }
      return htmlSummary;
    }
    return text;
  }

  /**
   * Normalizes a raw error string (JSON error body, HTML error page, or plain text) into a
   * single-line diagnostic message suitable for task logs.
   */
  @NonNull
  public static String formatErrorMessage(@Nullable String rawMessage) {
    if (rawMessage == null || rawMessage.trim().isEmpty()) {
      return "Unknown error";
    }
    String formatted = formatRawMessageCore(rawMessage);
    if (formatted.isEmpty()) {
      return "Unknown error";
    }
    return truncate(formatted);
  }

  /**
   * Produces a complete single-line summary for any {@link Throwable}, preserving HTTP status
   * codes, parsed HTML error pages, Gemini JSON error fields, SDK exception types, and wrapped
   * root causes (such as Ktor/OkHttp/socket exceptions inside {@code UnknownException}).
   */
  @NonNull
  public static String summarizeThrowable(@Nullable Throwable t) {
    if (t == null) {
      return "Unknown error";
    }
    String primary = formatSingleThrowable(t, shouldIncludeTypeName(t));

    List<String> distinctCauses = new ArrayList<>();
    StringBuilder seenCauses = new StringBuilder();
    Set<Throwable> visited = Collections.newSetFromMap(new IdentityHashMap<>());
    visited.add(t);
    Throwable cause = t.getCause();
    while (cause != null && visited.add(cause)) {
      String causeSummary = formatSingleThrowable(cause, true);
      if (!causeSummary.isEmpty() && !containsIgnoreCase(seenCauses.toString(), causeSummary)) {
        distinctCauses.add(causeSummary);
        seenCauses.append(" [cause: ").append(causeSummary).append("]");
      }
      cause = cause.getCause();
    }

    if (distinctCauses.isEmpty()) {
      return truncate(primary);
    }

    String basePrimary = primary.length() <= MAX_SUMMARY_LENGTH ? primary : truncate(primary);
    String baseCausesSuffix = buildCausesSuffixExcluding(distinctCauses, basePrimary);
    if (baseCausesSuffix.isEmpty()) {
      return basePrimary;
    }
    if (primary.length() <= MAX_SUMMARY_LENGTH
        && primary.length() + baseCausesSuffix.length() <= MAX_SUMMARY_LENGTH) {
      return primary + baseCausesSuffix;
    }

    String candidateSuffix = baseCausesSuffix;
    String boundedPrimary = basePrimary;
    String retainedCausesSuffix = candidateSuffix;
    for (int i = 0; i <= distinctCauses.size(); i++) {
      int minCauseBudget = Math.min(candidateSuffix.length(), MAX_SUMMARY_LENGTH / 2);
      boundedPrimary = truncate(primary, MAX_SUMMARY_LENGTH - minCauseBudget);
      retainedCausesSuffix = buildCausesSuffixExcluding(distinctCauses, boundedPrimary);
      if (retainedCausesSuffix.isEmpty()) {
        return truncate(primary);
      }
      if (retainedCausesSuffix.length() == candidateSuffix.length()) {
        break;
      }
      candidateSuffix = retainedCausesSuffix;
    }
    int remainingForCauses = MAX_SUMMARY_LENGTH - boundedPrimary.length();
    if (remainingForCauses <= 0) {
      return truncate(boundedPrimary);
    }
    return boundedPrimary + truncate(retainedCausesSuffix, remainingForCauses);
  }

  @NonNull
  private static String buildCausesSuffixExcluding(
      @NonNull List<String> distinctCauses,
      @NonNull String existingText
  ) {
    StringBuilder sb = new StringBuilder();
    for (String causeSummary : distinctCauses) {
      if (existingText.isEmpty() || !containsIgnoreCase(existingText, causeSummary)) {
        sb.append(" [cause: ").append(causeSummary).append("]");
      }
    }
    return sb.toString();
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
    String clean = normalizeWhitespace(sanitizedMessage);
    if (clean.isEmpty()) {
      return responseCode > 0 ? "HTTP " + responseCode : "Unknown error";
    }
    if (responseCode <= 0) {
      return truncate(clean);
    }
    if (clean.equals("Server responded with " + responseCode)) {
      return "HTTP " + responseCode + " (" + clean + ")";
    }
    String httpPrefix = "HTTP " + responseCode;
    if (clean.toUpperCase(Locale.ROOT).startsWith(httpPrefix)) {
      return truncate(clean);
    }
    return truncate(httpPrefix + ": " + clean);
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
      return formatNormalizedHttpStatusError(htmlSummary, statusCode);
    }

    if (looksLikeHtml(raw)) {
      String htmlSummary = extractHtmlSummary(raw);
      if (htmlSummary.isEmpty()) {
        return "HTML error";
      }
      String httpCode = extractFirstHttpErrorCode(htmlSummary);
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
    return HTML_FRAGMENT_START_PATTERN.matcher(text.trim()).lookingAt()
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
    if (text.indexOf('<') < 0) {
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

  private static boolean containsWholeWord(@NonNull String haystack, @NonNull String token) {
    if (token.isEmpty() || haystack.length() < token.length()) {
      return false;
    }
    int fromIndex = 0;
    while (fromIndex <= haystack.length() - token.length()) {
      int matchIdx = haystack.indexOf(token, fromIndex);
      if (matchIdx < 0) {
        return false;
      }
      int endIdx = matchIdx + token.length();
      boolean leftBoundary = matchIdx == 0 || !isAsciiWordChar(haystack.charAt(matchIdx - 1));
      boolean rightBoundary = endIdx == haystack.length() || !isAsciiWordChar(haystack.charAt(endIdx));
      if (leftBoundary && rightBoundary) {
        return true;
      }
      fromIndex = matchIdx + 1;
    }
    return false;
  }

  private static boolean isAsciiWordChar(char c) {
    return (c >= 'a' && c <= 'z')
        || (c >= 'A' && c <= 'Z')
        || (c >= '0' && c <= '9')
        || c == '_';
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
  private static String truncate(@NonNull String text) {
    return truncate(text, MAX_SUMMARY_LENGTH);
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
}
