package il.co.bensavit.beep.services.gemini;

import android.app.Application;

import com.google.ai.client.generativeai.type.QuotaExceededException;
import com.google.ai.client.generativeai.type.ServerException;
import com.google.ai.client.generativeai.type.UnknownException;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import java.net.SocketTimeoutException;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

@RunWith(RobolectricTestRunner.class)
@Config(application = Application.class)
public class GeminiErrorFormatterTest {

  private static final String GOOGLE_502_HTML_ERROR = """
      Unexpected Response:
      <!DOCTYPE html>
      <html lang=en>
        <meta charset=utf-8>
        <meta name=viewport content="initial-scale=1, minimum-scale=1, width=device-width">
        <style>*{margin:0;padding:0}html,code{font:15px/22px arial,sans-serif}body{margin:7% auto 0;max-width:390px;min-height:180px;padding:30px 0 15px;font-weight:400;background:#fff;color:#222}</style>
        <title>Error 502 (Server Error)!!1</title>
        <body><p><b>502.</b> <ins>That's an error.</ins></p><p>The server encountered a temporary error and could not complete your request.</p></body>
      </html> kotlinx.serialization.json.internal.JsonDecodingException: Unexpected JSON token""";

  @Test
  public void summarizeThrowable_longHtmlErrorPage_preservesHttpStatusTitleAndBodyWithoutCssNoise() {
    ServerException exception = new ServerException(GOOGLE_502_HTML_ERROR, null);

    String summary = GeminiErrorFormatter.summarizeThrowable(exception);

    assertTrue("Should preserve exception type: " + summary, summary.contains("ServerException"));
    assertTrue("Should preserve HTTP 502 status: " + summary, summary.contains("HTTP 502"));
    assertTrue("Should preserve HTML title: " + summary, summary.contains("Error 502 (Server Error)!!1"));
    assertTrue("Should preserve HTML body text: " + summary,
        summary.contains("The server encountered a temporary error"));
    assertFalse("Should strip raw HTML tags: " + summary, summary.contains("<!DOCTYPE"));
    assertFalse("Should strip CSS rules: " + summary, summary.contains("max-width:390px"));
    assertFalse("Should strip trailing kotlinx serialization noise: " + summary,
        summary.contains("JsonDecodingException"));
  }

  @Test
  public void summarizeThrowable_htmlWithoutHttpCode_formatsCaptivePortalCleanly() {
    ServerException exception = new ServerException(
        "Unexpected Response:\n<html><head><title>Wi-Fi Login Required</title></head>"
            + "<body><p>Please sign in to the network.</p></body></html>",
        null);

    String summary = GeminiErrorFormatter.summarizeThrowable(exception);

    assertTrue(summary.contains("HTML error: Wi-Fi Login Required"));
    assertTrue(summary.contains("Please sign in to the network."));
    assertFalse(summary.contains("<html>"));
  }

  @Test
  public void summarizeThrowable_wrappedUnknownException_includesRootCauseDetails() {
    UnknownException wrapped = new UnknownException(
        "Something unexpected happened.",
        new SocketTimeoutException("Read timed out"));

    String summary = GeminiErrorFormatter.summarizeThrowable(wrapped);

    assertTrue("Should include wrapper type: " + summary, summary.contains("UnknownException"));
    assertTrue("Should include root cause type and message: " + summary,
        summary.contains("SocketTimeoutException: Read timed out"));
  }

  @Test
  public void summarizeThrowable_prettifiedJsonError_extractsCodeStatusAndMessage() {
    String jsonError = """
        {
          "error": {
            "code": 429,
            "message": "Resource has been exhausted (e.g. check quota).",
            "status": "RESOURCE_EXHAUSTED"
          }
        }""";
    QuotaExceededException exception = new QuotaExceededException(jsonError, null);

    String summary = GeminiErrorFormatter.summarizeThrowable(exception);

    assertTrue(summary.contains("QuotaExceededException"));
    assertTrue(summary.contains("HTTP 429 (RESOURCE_EXHAUSTED): Resource has been exhausted"));
  }

  @Test
  public void formatHttpStatusError_alwaysPreservesStatusCodeAndStripsHtml() {
    assertEquals(
        "HTTP 403: Permission denied",
        GeminiErrorFormatter.formatHttpStatusError("Permission denied", 403));
    assertEquals(
        "HTTP 500 (Server responded with 500)",
        GeminiErrorFormatter.formatHttpStatusError("Server responded with 500", 500));

    String htmlFormatted = GeminiErrorFormatter.formatHttpStatusError(
        "<html><head><title>503 Service Unavailable</title><style>body{color:red}</style></head>"
            + "<body><p>Backend overloaded</p></body></html>",
        503);
    assertEquals("HTTP 503: 503 Service Unavailable - Backend overloaded", htmlFormatted);
  }

  @Test
  public void styleAndScriptOnlyHtml_doesNotLeakMarkupOrCssTokens() {
    String styleScriptOnly = "<!DOCTYPE html><html><head>"
        + "<style>body{font-weight:500;z-index:404}</style>"
        + "<script>window.location='/login'</script>"
        + "</head><body></body></html>";

    assertEquals("", GeminiErrorFormatter.extractHtmlSummary(styleScriptOnly));
    assertEquals("", GeminiErrorFormatter.extractCleanTextForClassification(styleScriptOnly));
    assertEquals("HTML error", GeminiErrorFormatter.formatErrorMessage(styleScriptOnly));
    assertEquals("HTTP 503", GeminiErrorFormatter.formatHttpStatusError(styleScriptOnly, 503));
  }

  @Test
  public void inlineHtmlFragments_preserveLeadingStatusText() {
    String inline502 = "HTTP 502 Bad Gateway: <p>Temporary error</p>";
    assertEquals("HTTP 502 Bad Gateway: Temporary error", GeminiErrorFormatter.extractHtmlSummary(inline502));
    String formatted502 = GeminiErrorFormatter.formatErrorMessage(inline502);
    assertTrue("Should preserve HTTP 502: " + formatted502, formatted502.contains("HTTP 502"));
    assertTrue("Should preserve body text: " + formatted502, formatted502.contains("Temporary error"));

    String inline404 = "404 Not Found<div>Model retired</div>";
    assertEquals("404 Not Found Model retired", GeminiErrorFormatter.extractHtmlSummary(inline404));
  }

  @Test
  public void sliceHtmlFragment_stripsTrailingSdkNoiseWithRepeatedHtmlOrMissingClosingTag() {
    String repeatedHtml = "Unexpected Response:\n<html><head><title>Error 502</title></head>"
        + "<body><p>Bad Gateway</p></body></html>"
        + " kotlinx.serialization.json.internal.JsonDecodingException: JSON input: "
        + "<html><body>echoed snippet</body></html>";
    String repeatedSummary = GeminiErrorFormatter.extractHtmlSummary(repeatedHtml);
    assertEquals("Error 502 - Bad Gateway", repeatedSummary);
    assertFalse(repeatedSummary.contains("JsonDecodingException"));
    assertFalse(repeatedSummary.contains("echoed snippet"));

    String truncatedWithAngleBracket = "Unexpected Response:\n<!DOCTYPE html><body><p><b>502.</b> Bad Gateway</p></body>"
        + " kotlinx.serialization.json.internal.JsonDecodingException: Expected '{', got '<' at path: $ -> root."
        + " JSON input: <!DOCTYPE html>";
    String truncatedSummary = GeminiErrorFormatter.extractHtmlSummary(truncatedWithAngleBracket);
    assertEquals("502. Bad Gateway", truncatedSummary);
    assertFalse(truncatedSummary.contains("JsonDecodingException"));
    assertFalse(truncatedSummary.contains("JSON input"));
  }

  @Test
  public void extractFirstHttpErrorCode_ignoresPortsAndNonHttpNumbers() {
    String proxyHtml = "<html><head><title>Proxy Error</title></head>"
        + "<body><p>Failed to connect to generativelanguage.googleapis.com:443 - 502 Bad Gateway</p></body></html>";
    String proxySummary = GeminiErrorFormatter.formatErrorMessage(proxyHtml);
    assertTrue("Should detect HTTP 502 instead of port 443: " + proxySummary,
        proxySummary.startsWith("HTML error (HTTP 502): "));

    String captivePortal = "<html><head><title>Wi-Fi Login Required</title></head>"
        + "<body><p>Call support at 555-0123 for access.</p></body></html>";
    String portalSummary = GeminiErrorFormatter.formatErrorMessage(captivePortal);
    assertTrue("Should not invent HTTP 555 from phone number: " + portalSummary,
        portalSummary.startsWith("HTML error: "));
    assertFalse(portalSummary.contains("HTTP 555"));
  }

  @Test
  public void formatErrorMessage_handlesNestedJsonProseAndScriptJsonInsideHtml() {
    String nestedBeforeError = "{\"meta\": {\"id\": 1}, \"error\": {\"code\": 429, "
        + "\"status\": \"RESOURCE_EXHAUSTED\", \"message\": \"Quota exceeded\"}}";
    assertEquals(
        "HTTP 429 (RESOURCE_EXHAUSTED): Quota exceeded",
        GeminiErrorFormatter.formatErrorMessage(nestedBeforeError));

    String proseMentioningError = "Failed to parse \"error\" field: "
        + "{\"error\": {\"code\": 400, \"message\": \"Invalid request\"}}";
    assertEquals(
        "HTTP 400: Invalid request",
        GeminiErrorFormatter.formatErrorMessage(proseMentioningError));

    String htmlWithScriptJson = "Unexpected Response:\n<!DOCTYPE html><html><head>"
        + "<script>var cfg = {\"error\": {\"code\": 400, \"message\": \"script default\"}};</script>"
        + "<title>Error 502 (Bad Gateway)</title></head>"
        + "<body><p>Temporary upstream error.</p></body></html>";
    String htmlFormatted = GeminiErrorFormatter.formatErrorMessage(htmlWithScriptJson);
    assertTrue("HTML document should not be hijacked by inline <script> JSON: " + htmlFormatted,
        htmlFormatted.startsWith("HTML error (HTTP 502): "));
    assertFalse(htmlFormatted.contains("script default"));
  }

  @Test
  public void summarizeThrowable_longOuterMessagePreservesRootCauseWithinMaxLength() {
    String longOuter = "Outer failure: " + "A".repeat(650);
    ServerException wrapped = new ServerException(
        longOuter,
        new SocketTimeoutException("Read timed out"));

    String summary = GeminiErrorFormatter.summarizeThrowable(wrapped);

    assertTrue("Summary must strictly respect MAX_SUMMARY_LENGTH, got " + summary.length(),
        summary.length() <= GeminiErrorFormatter.MAX_SUMMARY_LENGTH);
    assertTrue("Summary must preserve wrapped root cause even when outer message is long: " + summary,
        summary.contains("[cause: SocketTimeoutException: Read timed out]"));

    String longWithoutCause = GeminiErrorFormatter.formatErrorMessage("B".repeat(600));
    assertEquals(GeminiErrorFormatter.MAX_SUMMARY_LENGTH, longWithoutCause.length());
    assertTrue(longWithoutCause.endsWith("…"));

    String longOuterWithTailCause =
        "Outer: " + "A".repeat(600) + " SocketTimeoutException: Read timed out";
    ServerException wrappedWithTailCause = new ServerException(
        longOuterWithTailCause,
        new SocketTimeoutException("Read timed out"));
    String tailCauseSummary = GeminiErrorFormatter.summarizeThrowable(wrappedWithTailCause);
    assertTrue("Summary must strictly respect MAX_SUMMARY_LENGTH, got " + tailCauseSummary.length(),
        tailCauseSummary.length() <= GeminiErrorFormatter.MAX_SUMMARY_LENGTH);
    assertTrue("Root cause truncated out of outer tail must be preserved in [cause: ...]: " + tailCauseSummary,
        tailCauseSummary.contains("[cause: SocketTimeoutException: Read timed out]"));

    String longOuterWithLeadingCause =
        "SocketTimeoutException: Read timed out - " + "A".repeat(600);
    ServerException wrappedWithLeadingCause = new ServerException(
        longOuterWithLeadingCause,
        new SocketTimeoutException("Read timed out"));
    String leadingCauseSummary = GeminiErrorFormatter.summarizeThrowable(wrappedWithLeadingCause);
    assertTrue("Summary must strictly respect MAX_SUMMARY_LENGTH, got " + leadingCauseSummary.length(),
        leadingCauseSummary.length() <= GeminiErrorFormatter.MAX_SUMMARY_LENGTH);
    assertTrue(leadingCauseSummary.contains("SocketTimeoutException: Read timed out"));
    assertFalse("Cause already retained in prefix must not be duplicated: " + leadingCauseSummary,
        leadingCauseSummary.contains("[cause: SocketTimeoutException: Read timed out]"));

    String longOuterWithWindowCause =
        "Outer: " + "A".repeat(415) + "SocketTimeoutException: Read timed out" + "B".repeat(80);
    ServerException wrappedWithWindowCause = new ServerException(
        longOuterWithWindowCause,
        new SocketTimeoutException("Read timed out"));
    String windowCauseSummary = GeminiErrorFormatter.summarizeThrowable(wrappedWithWindowCause);
    assertEquals(GeminiErrorFormatter.MAX_SUMMARY_LENGTH, windowCauseSummary.length());
    assertTrue("Cause already within first 500 chars must remain intact: " + windowCauseSummary,
        windowCauseSummary.contains("SocketTimeoutException: Read timed out"));
    assertFalse("Cause already within first 500 chars must not be chopped and duplicated: " + windowCauseSummary,
        windowCauseSummary.contains("[cause: SocketTimeoutException: Read timed out]"));
  }

  @Test
  public void sliceHtmlFragment_completeHtmlEndingWithClosingTagIsNotTruncatedBySdkPackageNames() {
    String htmlWithSdkPackageInBody = "<html><head><title>Gateway Error</title></head>"
        + "<body><p>Upstream io.ktor.client call to com.google.ai.generativelanguage failed: "
        + "502 Bad Gateway</p></body></html>";
    String bodySummary = GeminiErrorFormatter.extractHtmlSummary(htmlWithSdkPackageInBody);
    assertEquals(
        "Gateway Error - Upstream io.ktor.client call to com.google.ai.generativelanguage failed: 502 Bad Gateway",
        bodySummary);

    String htmlWithSdkPackageInScript = "<html><head><title>Error 503</title>"
        + "<script>var pkg='com.google.ai.client';</script></head>"
        + "<body><p>Service temporarily unavailable</p></body></html>";
    assertEquals(
        "Error 503 - Service temporarily unavailable",
        GeminiErrorFormatter.extractHtmlSummary(htmlWithSdkPackageInScript));

    String fragmentWithSdkPackageInScript =
        "<div><script>var pkg='com.google.ai.client';</script><p>502 Bad Gateway</p></div>";
    assertEquals(
        "502 Bad Gateway",
        GeminiErrorFormatter.extractHtmlSummary(fragmentWithSdkPackageInScript));

    String bodyOnlyWithSdkPackage =
        "<body><p>Upstream io.ktor.client failed: 502 Bad Gateway</p></body>";
    assertEquals(
        "Upstream io.ktor.client failed: 502 Bad Gateway",
        GeminiErrorFormatter.extractHtmlSummary(bodyOnlyWithSdkPackage));

    String fragmentWithSdkPackageAndTrailingException =
        "<div><script>var pkg='com.google.ai.client';</script><p>502 Bad Gateway</p></div>"
            + " kotlinx.serialization.json.internal.JsonDecodingException: JSON input: <div>echo</div>";
    assertEquals(
        "502 Bad Gateway",
        GeminiErrorFormatter.extractHtmlSummary(fragmentWithSdkPackageAndTrailingException));

    String inlineClosingTagBeforeSdkPackage =
        "<p><b>502.</b> com.google.ai.generativelanguage unavailable</p>";
    assertEquals(
        "502. com.google.ai.generativelanguage unavailable",
        GeminiErrorFormatter.extractHtmlSummary(inlineClosingTagBeforeSdkPackage));

    String styleClosingTagBeforeSdkPackage =
        "<style>body{font-weight:500}</style> com.google.ai.client error 502";
    assertEquals(
        "com.google.ai.client error 502",
        GeminiErrorFormatter.extractHtmlSummary(styleClosingTagBeforeSdkPackage));

    String scriptClosingTagBeforeSdkPackage =
        "<div><script>var a=1;</script>io.ktor.client: 502 Bad Gateway</div>";
    assertEquals(
        "io.ktor.client: 502 Bad Gateway",
        GeminiErrorFormatter.extractHtmlSummary(scriptClosingTagBeforeSdkPackage));
  }

  @Test
  public void formatErrorMessage_ignoresScriptJsonInsideHtmlFragmentWithoutDocumentWrapper() {
    String fragmentWithScriptJson = "<div><script>var cfg = {\"error\": {\"code\": 400, "
        + "\"message\": \"script default\"}};</script><p>502 Bad Gateway</p></div>";
    String formatted = GeminiErrorFormatter.formatErrorMessage(fragmentWithScriptJson);
    assertTrue("HTML fragment should report HTTP 502 instead of script JSON: " + formatted,
        formatted.startsWith("HTML error (HTTP 502): "));
    assertFalse("Script JSON must not hijack HTML fragment formatting: " + formatted,
        formatted.contains("script default"));

    String styleOnlyPrefix = "<style>body{font-weight:500}</style>403 Forbidden";
    assertEquals("HTML error (HTTP 403): 403 Forbidden",
        GeminiErrorFormatter.formatErrorMessage(styleOnlyPrefix));
    assertEquals("403 Forbidden",
        GeminiErrorFormatter.extractCleanTextForClassification(styleOnlyPrefix));

    String scriptOnlyPrefix =
        "<script>var cfg={\"error\":{\"code\":400}};</script>502 Bad Gateway";
    assertEquals("HTML error (HTTP 502): 502 Bad Gateway",
        GeminiErrorFormatter.formatErrorMessage(scriptOnlyPrefix));
  }

  @Test
  public void formatErrorMessage_preservesFormattedHttpErrorsWithDecodedTagLiterals() {
    String htmlWithEscapedTags =
        "<html><body><p>Expected JSON, got &lt;html&gt; document</p></body></html>";
    String httpFormatted = GeminiApiClient.formatHttpErrorMessage(htmlWithEscapedTags, 502);
    assertEquals(
        "HTTP 502: Expected JSON, got <html> document",
        GeminiErrorFormatter.formatErrorMessage(httpFormatted));

    String htmlWithEscapedParagraph =
        "<html><body><p>Expected JSON, got &lt;p&gt;oops&lt;/p&gt; document</p></body></html>";
    String httpParagraphFormatted = GeminiApiClient.formatHttpErrorMessage(htmlWithEscapedParagraph, 502);
    assertEquals(
        "HTTP 502: Expected JSON, got <p>oops</p> document",
        GeminiErrorFormatter.formatErrorMessage(httpParagraphFormatted));

    String jsonWithHtmlEscapedTags =
        "{\"error\": {\"message\": \"<html><body><p>Unexpected &lt;html&gt; token</p></body></html>\"}}";
    String httpJsonFormatted = GeminiApiClient.formatHttpErrorMessage(jsonWithHtmlEscapedTags, 400);
    assertEquals(
        "HTTP 400: Unexpected <html> token",
        GeminiErrorFormatter.formatErrorMessage(httpJsonFormatted));

    assertEquals(
        "HTTP 502: Bad Gateway",
        GeminiErrorFormatter.formatErrorMessage(
            "HTTP 502: <div><style>body{font-weight:500}</style><p>Bad Gateway</p></div>"));
    assertEquals(
        "HTTP 502: Error 502 - Bad Gateway",
        GeminiErrorFormatter.formatErrorMessage(
            "HTTP 502: Unexpected Response:\n<!DOCTYPE html><html><head>"
                + "<style>body{color:red}</style><title>Error 502</title></head>"
                + "<body><p>Bad Gateway</p></body></html>"));
    assertEquals(
        "HTTP 503: Service unavailable",
        GeminiErrorFormatter.formatErrorMessage(
            "HTTP 503: <html><body><p>Service unavailable</p></body></html>"));
    assertEquals(
        "HTTP 403: Forbidden",
        GeminiErrorFormatter.formatErrorMessage(
            "HTTP 403: <style>body{font-weight:500}</style>Forbidden"));
    assertEquals(
        "INVALID_ARGUMENT: Bad payload",
        GeminiErrorFormatter.formatErrorMessage(
            "{\"error\": {\"code\": -1, \"status\": \"INVALID_ARGUMENT\", \"message\": \"Bad payload\"}}"));
  }

  @Test
  public void summarizeThrowable_includesTypeNameForErrorSubclassesWithinMaxLength() {
    String oomSummary = GeminiErrorFormatter.summarizeThrowable(
        new OutOfMemoryError("Java heap space"));
    assertEquals("OutOfMemoryError: Java heap space", oomSummary);

    String longOomSummary = GeminiErrorFormatter.summarizeThrowable(
        new OutOfMemoryError("X".repeat(600)));
    assertTrue("Long Error summary should start with class name: " + longOomSummary,
        longOomSummary.startsWith("OutOfMemoryError: "));
    assertEquals(GeminiErrorFormatter.MAX_SUMMARY_LENGTH, longOomSummary.length());
    assertTrue(longOomSummary.endsWith("…"));
  }

  @Test
  public void formatErrorMessage_stripsHtmlWithLeadingWhitespaceOrNewlines() {
    assertEquals(
        "HTTP 502: Bad Gateway",
        GeminiErrorFormatter.formatErrorMessage("HTTP 502:\n<div><p>Bad Gateway</p></div>"));
    assertEquals(
        "HTTP 502: Bad Gateway",
        GeminiErrorFormatter.formatErrorMessage("HTTP 502: \n <div><p>Bad Gateway</p></div>"));
  }

  @Test
  public void extractCleanTextForClassification_preservesLeadingHttpStatusBeforeHtml() {
    assertEquals(
        "HTTP 502: Temporary error",
        GeminiErrorFormatter.extractCleanTextForClassification(
            "HTTP 502: <html><body><p>Temporary error</p></body></html>"));
    assertEquals(
        "HTTP 429: Try later",
        GeminiErrorFormatter.extractCleanTextForClassification(
            "HTTP 429: <html><body><p>Try later</p></body></html>"));
    assertEquals(
        "HTTP 404: Missing",
        GeminiErrorFormatter.extractCleanTextForClassification(
            "HTTP 404: <html><body><p>Missing</p></body></html>"));
    assertEquals(
        "HTTP 503: Retry",
        GeminiErrorFormatter.extractCleanTextForClassification(
            "Unexpected Response (503): <html><body><p>Retry</p></body></html>"));
    assertEquals(
        "HTTP 502: Expected JSON, got <p>oops</p> document",
        GeminiErrorFormatter.extractCleanTextForClassification(
            "HTTP 502: Expected JSON, got <p>oops</p> document"));
    assertEquals(
        "HTTP 503: Request 50312 failed",
        GeminiErrorFormatter.extractCleanTextForClassification(
            "Unexpected Response (503): <html><body><p>Request 50312 failed</p></body></html>"));
    assertEquals(
        "HTTP 429: Retry 4290ms",
        GeminiErrorFormatter.extractCleanTextForClassification(
            "Unexpected Response (429): <html><body><p>Retry 4290ms</p></body></html>"));
    assertEquals(
        "503 Unavailable",
        GeminiErrorFormatter.extractCleanTextForClassification(
            "Unexpected Response (503): <html><body><p>503 Unavailable</p></body></html>"));
  }
}
