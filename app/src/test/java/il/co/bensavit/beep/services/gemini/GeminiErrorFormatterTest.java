package il.co.bensavit.beep.services.gemini;

import android.app.Application;

import com.google.ai.client.generativeai.type.QuotaExceededException;
import com.google.ai.client.generativeai.type.ServerException;
import com.google.ai.client.generativeai.type.UnknownException;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import java.net.ConnectException;
import java.net.SocketException;
import java.net.SocketTimeoutException;
import java.nio.channels.UnresolvedAddressException;
import java.util.concurrent.CancellationException;

import javax.net.ssl.SSLHandshakeException;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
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
    assertEquals(
        "HTTP 404: Failed to reach 404::1",
        GeminiErrorFormatter.extractCleanTextForClassification(
            "Unexpected Response (404): <html><body><p>Failed to reach 404::1</p></body></html>"));
    assertEquals(
        "HTTP 404: Failed to reach 2607:f8b0:404::1",
        GeminiErrorFormatter.extractCleanTextForClassification(
            "Unexpected Response (404): <html><body><p>Failed to reach 2607:f8b0:404::1</p></body></html>"));
    assertEquals(
        "Failed to reach 404::1 - 404 Not Found",
        GeminiErrorFormatter.extractCleanTextForClassification(
            "Unexpected Response (404): <html><body><p>Failed to reach 404::1 - 404 Not Found</p></body></html>"));
    assertEquals(
        "502 proxy - 404 Not Found",
        GeminiErrorFormatter.extractCleanTextForClassification(
            "Unexpected Response (404): <html><body><p>502 proxy - 404 Not Found</p></body></html>"));
    assertEquals(
        "HTTP 502: Connect failed to host:502",
        GeminiErrorFormatter.extractCleanTextForClassification(
            "Unexpected Response (502): <html><body><p>Connect failed to host:502</p></body></html>"));
  }

  @Test
  public void htmlHttpCodeExtraction_ignoresLeadingHextetIpv6AndPreservesCompactHttpCodes() {
    assertEquals(
        "HTML error: Failed to reach 404::1",
        GeminiErrorFormatter.formatErrorMessage(
            "<html><body><p>Failed to reach 404::1</p></body></html>"));
    assertEquals(
        "HTML error: Failed to reach 404:0:0:0:0:ffff:192.0.2.1",
        GeminiErrorFormatter.formatErrorMessage(
            "<html><body><p>Failed to reach 404:0:0:0:0:ffff:192.0.2.1</p></body></html>"));
    assertEquals(
        "HTML error: Failed to reach 404:f8b0:4004:c07:0:0:0:5f",
        GeminiErrorFormatter.formatErrorMessage(
            "<html><body><p>Failed to reach 404:f8b0:4004:c07:0:0:0:5f</p></body></html>"));
    assertEquals(
        "HTML error (HTTP 500): HTTP 500:cafe::Backend crash",
        GeminiErrorFormatter.formatErrorMessage(
            "<html><body><p>HTTP 500:cafe::Backend crash</p></body></html>"));
    assertEquals(
        "HTML error (HTTP 404): HTTP 404:1234:0001:Model missing",
        GeminiErrorFormatter.formatErrorMessage(
            "<html><body><p>HTTP 404:1234:0001:Model missing</p></body></html>"));

    assertEquals(
        "Connection refused",
        GeminiErrorFormatter.extractCleanTextForClassification(
            "Failed to reach 404::1: <html><body><p>Connection refused</p></body></html>"));
    assertEquals(
        "Connection refused",
        GeminiErrorFormatter.extractCleanTextForClassification(
            "Failed to reach 404:0:0:0:0:ffff:192.0.2.1: <html><body><p>Connection refused</p></body></html>"));
    assertEquals(
        "Connection refused",
        GeminiErrorFormatter.extractCleanTextForClassification(
            "Failed to reach 404:f8b0:4004:c07:0:0:0:5f: <html><body><p>Connection refused</p></body></html>"));
    assertEquals(
        "HTML error (HTTP 404): Failed to reach 404::1",
        GeminiErrorFormatter.formatErrorMessage(
            "Unexpected Response (404): <html><body><p>Failed to reach 404::1</p></body></html>"));
    assertEquals(
        "HTML error: Connection refused",
        GeminiErrorFormatter.formatErrorMessage(
            "Failed to reach 404::1: <html><body><p>Connection refused</p></body></html>"));
    assertEquals(
        "HTML error (HTTP 503)",
        GeminiErrorFormatter.formatErrorMessage(
            "Unexpected Response (503): <html><head><style>body{color:red}</style></head><body></body></html>"));
    assertEquals(
        "HTML error (HTTP 404): 502 proxy - 404 Not Found",
        GeminiErrorFormatter.formatErrorMessage(
            "Unexpected Response (404): <html><body><p>502 proxy - 404 Not Found</p></body></html>"));
    assertEquals(
        "HTML error (HTTP 503): Upstream returned 404",
        GeminiErrorFormatter.formatErrorMessage(
            "Unexpected Response (503): <html><body><p>Upstream returned 404</p></body></html>"));
  }

  @Test
  public void htmlPrefixHttpCodeExtraction_stopsAtLeadingMarkupAndComments() {
    String leadingStyle = "<style>body{font-weight: 500}</style><body><p>403 Forbidden</p></body>";
    assertEquals("HTML error (HTTP 403): 403 Forbidden", GeminiErrorFormatter.formatErrorMessage(leadingStyle));
    assertEquals("403 Forbidden", GeminiErrorFormatter.extractCleanTextForClassification(leadingStyle));

    String leadingScript =
        "Unexpected Response:\n<script>const fallback = 500;</script><body><p>403 Forbidden</p></body>";
    assertEquals("HTML error (HTTP 403): 403 Forbidden", GeminiErrorFormatter.formatErrorMessage(leadingScript));
    assertEquals("403 Forbidden", GeminiErrorFormatter.extractCleanTextForClassification(leadingScript));

    String leadingComment = "<!-- template 500 --><html><body><p>403 Forbidden</p></body></html>";
    assertEquals("HTML error (HTTP 403): 403 Forbidden", GeminiErrorFormatter.formatErrorMessage(leadingComment));
    assertEquals("403 Forbidden", GeminiErrorFormatter.extractCleanTextForClassification(leadingComment));

    String prefixBeforeLeadingStyle =
        "Unexpected Response (503): <style>body{font-weight: 500}</style><body><p>Upstream returned 404</p></body>";
    assertEquals(
        "HTML error (HTTP 503): Upstream returned 404",
        GeminiErrorFormatter.formatErrorMessage(prefixBeforeLeadingStyle));
    assertEquals(
        "HTTP 503: Upstream returned 404",
        GeminiErrorFormatter.extractCleanTextForClassification(prefixBeforeLeadingStyle));

    String leadingMainWrapper = "<main style=\"font-weight: 500\"><p>403 Forbidden</p></main>";
    assertEquals("HTML error (HTTP 403): 403 Forbidden", GeminiErrorFormatter.formatErrorMessage(leadingMainWrapper));
    assertEquals("403 Forbidden", GeminiErrorFormatter.extractCleanTextForClassification(leadingMainWrapper));

    String leadingTableWrapper = "<table width=\"500\"><tr><td><p>403 Forbidden</p></td></tr></table>";
    assertEquals("HTML error (HTTP 403): 403 Forbidden", GeminiErrorFormatter.formatErrorMessage(leadingTableWrapper));
    assertEquals("403 Forbidden", GeminiErrorFormatter.extractCleanTextForClassification(leadingTableWrapper));

    String leadingSvgWrapper = "<svg width=\"500\"><title>Error</title></svg><p>403 Forbidden</p>";
    assertEquals(
        "HTML error (HTTP 403): Error - 403 Forbidden",
        GeminiErrorFormatter.formatErrorMessage(leadingSvgWrapper));
    assertEquals(
        "Error - 403 Forbidden",
        GeminiErrorFormatter.extractCleanTextForClassification(leadingSvgWrapper));

    String leadingBaseTag = "<base href=\"/err/500/\"><html><body><p>403 Forbidden</p></body></html>";
    assertEquals("HTML error (HTTP 403): 403 Forbidden", GeminiErrorFormatter.formatErrorMessage(leadingBaseTag));
    assertEquals("403 Forbidden", GeminiErrorFormatter.extractCleanTextForClassification(leadingBaseTag));

    String leadingXmlPrologue = "<?xml version=\"1.0\" code=\"500\"?><html><body><p>403 Forbidden</p></body></html>";
    assertEquals("HTML error (HTTP 403): 403 Forbidden", GeminiErrorFormatter.formatErrorMessage(leadingXmlPrologue));
    assertEquals("403 Forbidden", GeminiErrorFormatter.extractCleanTextForClassification(leadingXmlPrologue));

    String leadingCdata = "<![CDATA[ fallback 500 ]]><html><body><p>403 Forbidden</p></body></html>";
    assertEquals("HTML error (HTTP 403): 403 Forbidden", GeminiErrorFormatter.formatErrorMessage(leadingCdata));
    assertEquals("403 Forbidden", GeminiErrorFormatter.extractCleanTextForClassification(leadingCdata));

    String prefixBeforeMainFragment =
        "Unexpected Response (503): <main style=\"font-weight: 500\"><p>Upstream returned 404</p></main>";
    assertEquals(
        "HTML error (HTTP 503): Unexpected Response (503): Upstream returned 404",
        GeminiErrorFormatter.formatErrorMessage(prefixBeforeMainFragment));
    assertEquals(
        "Unexpected Response (503): Upstream returned 404",
        GeminiErrorFormatter.extractCleanTextForClassification(prefixBeforeMainFragment));

    String prefixBeforeMainWithBody =
        "Unexpected Response (503): <main style=\"font-weight: 500\"><body><p>Upstream returned 404</p></body></main>";
    assertEquals(
        "HTML error (HTTP 503): Upstream returned 404",
        GeminiErrorFormatter.formatErrorMessage(prefixBeforeMainWithBody));
    assertEquals(
        "HTTP 503: Upstream returned 404",
        GeminiErrorFormatter.extractCleanTextForClassification(prefixBeforeMainWithBody));

    String nonHtmlMetaTokenPrefix =
        "Invalid <meta=empty> (503): <html><body><p>Upstream returned 404</p></body></html>";
    assertEquals(
        "HTML error (HTTP 503): Upstream returned 404",
        GeminiErrorFormatter.formatErrorMessage(nonHtmlMetaTokenPrefix));
    assertEquals(
        "HTTP 503: Upstream returned 404",
        GeminiErrorFormatter.extractCleanTextForClassification(nonHtmlMetaTokenPrefix));

    String nonHtmlPValuePrefix =
        "Invalid <p-value=0.05> (503): <html><body><p>Upstream returned 404</p></body></html>";
    assertEquals(
        "HTML error (HTTP 503): Upstream returned 404",
        GeminiErrorFormatter.formatErrorMessage(nonHtmlPValuePrefix));
    assertEquals(
        "HTTP 503: Upstream returned 404",
        GeminiErrorFormatter.extractCleanTextForClassification(nonHtmlPValuePrefix));

    String genericTypePrefix =
        "Expected List<Item> (503): <html><body><p>Upstream returned 404</p></body></html>";
    assertEquals(
        "HTML error (HTTP 503): Upstream returned 404",
        GeminiErrorFormatter.formatErrorMessage(genericTypePrefix));
    assertEquals(
        "HTTP 503: Upstream returned 404",
        GeminiErrorFormatter.extractCleanTextForClassification(genericTypePrefix));

    String bracketedUrlPrefix =
        "Failed to reach <https://api.example.com> (503): <html><body><p>Upstream returned 404</p></body></html>";
    assertEquals(
        "HTML error (HTTP 503): Upstream returned 404",
        GeminiErrorFormatter.formatErrorMessage(bracketedUrlPrefix));
    assertEquals(
        "HTTP 503: Upstream returned 404",
        GeminiErrorFormatter.extractCleanTextForClassification(bracketedUrlPrefix));

    String prosePlaceholderPrefix =
        "Invalid <access token> (503): <html><body><p>Upstream returned 404</p></body></html>";
    assertEquals(
        "HTML error (HTTP 503): Upstream returned 404",
        GeminiErrorFormatter.formatErrorMessage(prosePlaceholderPrefix));
    assertEquals(
        "HTTP 503: Upstream returned 404",
        GeminiErrorFormatter.extractCleanTextForClassification(prosePlaceholderPrefix));

    String apiKeyPlaceholderPrefix =
        "Missing <api key> (401): <html><body><p>Retry 503</p></body></html>";
    assertEquals(
        "HTML error (HTTP 401): Retry 503",
        GeminiErrorFormatter.formatErrorMessage(apiKeyPlaceholderPrefix));
    assertEquals(
        "HTTP 401: Retry 503",
        GeminiErrorFormatter.extractCleanTextForClassification(apiKeyPlaceholderPrefix));

    String genericBoundPrefix =
        "Expected <T extends Response> (503): <html><body><p>Upstream returned 404</p></body></html>";
    assertEquals(
        "HTML error (HTTP 503): Upstream returned 404",
        GeminiErrorFormatter.formatErrorMessage(genericBoundPrefix));
    assertEquals(
        "HTTP 503: Upstream returned 404",
        GeminiErrorFormatter.extractCleanTextForClassification(genericBoundPrefix));

    String gluedMainWrapper =
        "Service Unavailable<main style=\"font-weight: 500\"><p>403 Forbidden</p></main>";
    assertEquals(
        "HTML error (HTTP 403): Service Unavailable 403 Forbidden",
        GeminiErrorFormatter.formatErrorMessage(gluedMainWrapper));
    assertEquals(
        "Service Unavailable 403 Forbidden",
        GeminiErrorFormatter.extractCleanTextForClassification(gluedMainWrapper));

    String gluedTableWrapper =
        "ProxyError<table width=\"500\"><tr><td><p>403 Forbidden</p></td></tr></table>";
    assertEquals(
        "HTML error (HTTP 403): ProxyError 403 Forbidden",
        GeminiErrorFormatter.formatErrorMessage(gluedTableWrapper));
    assertEquals(
        "ProxyError 403 Forbidden",
        GeminiErrorFormatter.extractCleanTextForClassification(gluedTableWrapper));

    String booleanBeforeValuedAttr =
        "<section hidden data-code=\"500\"><p>403 Forbidden</p></section>";
    assertEquals(
        "HTML error (HTTP 403): 403 Forbidden",
        GeminiErrorFormatter.formatErrorMessage(booleanBeforeValuedAttr));
    assertEquals(
        "403 Forbidden",
        GeminiErrorFormatter.extractCleanTextForClassification(booleanBeforeValuedAttr));

    for (String genericTagCollision : new String[] {
        "Expected List<Link> (503): <html><body><p>Upstream returned 404</p></body></html>",
        "Expected Optional<Meta> (503): <html><body><p>Upstream returned 404</p></body></html>",
        "Expected Class<Base> (503): <html><body><p>Upstream returned 404</p></body></html>",
        "Expected Result<P> (503): <html><body><p>Upstream returned 404</p></body></html>",
        "Expected View<Template> (503): <html><body><p>Upstream returned 404</p></body></html>"
    }) {
      assertEquals(
          "HTML error (HTTP 503): Upstream returned 404",
          GeminiErrorFormatter.formatErrorMessage(genericTagCollision));
      assertEquals(
          "HTTP 503: Upstream returned 404",
          GeminiErrorFormatter.extractCleanTextForClassification(genericTagCollision));
    }
  }

  @Test
  public void formattedHttpErrors_stripLeadingWrapperAndPrologueFragmentsConsistently() {
    String httpWithMain = "HTTP 403: <main style=\"font-weight: 500\"><p>Forbidden</p></main>";
    assertEquals("HTTP 403: Forbidden", GeminiErrorFormatter.formatErrorMessage(httpWithMain));
    assertEquals("HTTP 403: Forbidden", GeminiErrorFormatter.extractCleanTextForClassification(httpWithMain));

    String httpWithTable = "HTTP 403: <table width=\"500\"><tr><td><p>Forbidden</p></td></tr></table>";
    assertEquals("HTTP 403: Forbidden", GeminiErrorFormatter.formatErrorMessage(httpWithTable));
    assertEquals("HTTP 403: Forbidden", GeminiErrorFormatter.extractCleanTextForClassification(httpWithTable));

    String httpWithComment = "HTTP 403: <!-- template 500 --><p>Forbidden</p>";
    assertEquals("HTTP 403: Forbidden", GeminiErrorFormatter.formatErrorMessage(httpWithComment));
    assertEquals("HTTP 403: Forbidden", GeminiErrorFormatter.extractCleanTextForClassification(httpWithComment));

    String httpWithNonHtmlPrefixToken = "HTTP 502: <p-value=0.05> <p>oops</p>";
    assertEquals(
        "HTTP 502: <p-value=0.05> <p>oops</p>",
        GeminiErrorFormatter.formatErrorMessage(httpWithNonHtmlPrefixToken));
    assertEquals(
        "HTTP 502: <p-value=0.05> <p>oops</p>",
        GeminiErrorFormatter.extractCleanTextForClassification(httpWithNonHtmlPrefixToken));
  }

  @Test
  public void extractHtmlSummary_stripsInertTemplateElements() {
    String leadingTemplate =
        "<template><p>500 fallback</p></template><html><body><p>403 Forbidden</p></body></html>";
    assertEquals("403 Forbidden", GeminiErrorFormatter.extractHtmlSummary(leadingTemplate));
    assertEquals("HTML error (HTTP 403): 403 Forbidden", GeminiErrorFormatter.formatErrorMessage(leadingTemplate));
    assertEquals("403 Forbidden", GeminiErrorFormatter.extractCleanTextForClassification(leadingTemplate));

    String bodyNestedTemplate =
        "<html><body><template><p>500 Internal Server Error</p></template><p>403 Forbidden</p></body></html>";
    assertEquals("403 Forbidden", GeminiErrorFormatter.extractHtmlSummary(bodyNestedTemplate));
    assertEquals("HTML error (HTTP 403): 403 Forbidden", GeminiErrorFormatter.formatErrorMessage(bodyNestedTemplate));
    assertEquals("403 Forbidden", GeminiErrorFormatter.extractCleanTextForClassification(bodyNestedTemplate));

    String fragmentTemplate =
        "<div><template><p>500 fallback</p></template><p>403 Forbidden</p></div>";
    assertEquals("403 Forbidden", GeminiErrorFormatter.extractHtmlSummary(fragmentTemplate));
    assertEquals("HTML error (HTTP 403): 403 Forbidden", GeminiErrorFormatter.formatErrorMessage(fragmentTemplate));
    assertEquals("403 Forbidden", GeminiErrorFormatter.extractCleanTextForClassification(fragmentTemplate));

    String emptyBodyTemplate = "<template>500 fallback</template><p></p>";
    assertEquals("", GeminiErrorFormatter.extractHtmlSummary(emptyBodyTemplate));
    assertEquals("", GeminiErrorFormatter.extractCleanTextForClassification(emptyBodyTemplate));
    assertEquals("HTML error", GeminiErrorFormatter.formatErrorMessage(emptyBodyTemplate));
  }

  @Test
  public void extractErrorObject_stopsAtLeadingHtmlCommentsAndMetadata() {
    String commentJsonHtml =
        "<!-- {\"error\": {\"code\": 500, \"message\": \"template\"}} --><html><body><p>403 Forbidden</p></body></html>";
    assertNull(GeminiErrorFormatter.extractErrorObject(commentJsonHtml));
    assertEquals("HTML error (HTTP 403): 403 Forbidden", GeminiErrorFormatter.formatErrorMessage(commentJsonHtml));

    String metaJsonHtml =
        "<meta name=\"cfg\" content='{\"error\":{\"code\":500,\"message\":\"default\"}}'><html><body><p>403 Forbidden</p></body></html>";
    assertNull(GeminiErrorFormatter.extractErrorObject(metaJsonHtml));
    assertEquals("HTML error (HTTP 403): 403 Forbidden", GeminiErrorFormatter.formatErrorMessage(metaJsonHtml));

    String noscriptJsonHtml =
        "<noscript>{\"error\":{\"code\":500,\"message\":\"js disabled\"}}</noscript><html><body><p>403 Forbidden</p></body></html>";
    assertNull(GeminiErrorFormatter.extractErrorObject(noscriptJsonHtml));
    assertEquals("HTML error (HTTP 403): 403 Forbidden", GeminiErrorFormatter.formatErrorMessage(noscriptJsonHtml));

    for (String leadingHtmlJson : new String[] {
        "<template>{\"error\":{\"code\":500,\"message\":\"template\"}}</template><html><body><p>403 Forbidden</p></body></html>",
        "<![CDATA[ {\"error\":{\"code\":500,\"message\":\"fallback\"}} ]]><html><body><p>403 Forbidden</p></body></html>",
        "<?xml version=\"1.0\" data='{\"error\":{\"code\":500,\"message\":\"xml\"}}'?><html><body><p>403 Forbidden</p></body></html>",
        "<base href=\"/\" data-cfg='{\"error\":{\"code\":500,\"message\":\"base\"}}'><html><body><p>403 Forbidden</p></body></html>",
        "<!DOCTYPE svg [<!ENTITY e '{\"error\":{\"code\":500,\"message\":\"dtd\"}}'>]><html><body><p>403 Forbidden</p></body></html>",
        "<link rel=\"cfg\" data-json='{\"error\":{\"code\":500,\"message\":\"link\"}}'><html><body><p>403 Forbidden</p></body></html>",
        "<main data-state='{\"error\":{\"code\":500,\"message\":\"hydrated\"}}'><p>403 Forbidden</p></main>",
        "<div data-props='{\"error\":{\"code\":500,\"message\":\"hydrated\"}}'><p>403 Forbidden</p></div>"
    }) {
      assertNull("HTML boundary must block JSON extraction for: " + leadingHtmlJson,
          GeminiErrorFormatter.extractErrorObject(leadingHtmlJson));
      assertEquals("HTML error (HTTP 403): 403 Forbidden",
          GeminiErrorFormatter.formatErrorMessage(leadingHtmlJson));
    }

    String jsonContainingHtmlComment =
        "{\"error\": {\"code\": 400, \"message\": \"Invalid input <!-- note -->\"}}";
    assertNotNull(GeminiErrorFormatter.extractErrorObject(jsonContainingHtmlComment));
    assertEquals(
        "HTTP 400: Invalid input <!-- note -->",
        GeminiErrorFormatter.formatErrorMessage(jsonContainingHtmlComment));

    String nonHtmlMetaPrefixJson =
        "Invalid <meta=empty>: {\"error\": {\"code\": 400, \"status\": \"INVALID_ARGUMENT\", \"message\": \"Bad request\"}}";
    assertNotNull(GeminiErrorFormatter.extractErrorObject(nonHtmlMetaPrefixJson));
    assertEquals(
        "HTTP 400 (INVALID_ARGUMENT): Bad request",
        GeminiErrorFormatter.formatErrorMessage(nonHtmlMetaPrefixJson));

    String nonHtmlMetaPrefixHtmlJson =
        "Invalid <meta=empty>: {\"error\": {\"code\": 400, \"message\": \"<html><body><p>Upstream failed</p></body></html>\"}}";
    assertNotNull(GeminiErrorFormatter.extractErrorObject(nonHtmlMetaPrefixHtmlJson));
    assertEquals(
        "HTTP 400: Upstream failed",
        GeminiErrorFormatter.formatErrorMessage(nonHtmlMetaPrefixHtmlJson));

    String genericBodyPrefixHtmlJson =
        "Expected Response<Body>: {\"error\": {\"code\": 400, \"message\": \"<html><body><p>Upstream failed</p></body></html>\"}}";
    assertNotNull(GeminiErrorFormatter.extractErrorObject(genericBodyPrefixHtmlJson));
    assertEquals(
        "HTTP 400: Upstream failed",
        GeminiErrorFormatter.formatErrorMessage(genericBodyPrefixHtmlJson));

    String nonHtmlCommentPrefixJson =
        "Error parsing <!-- comment -->: {\"error\": {\"code\": 400, \"status\": \"INVALID_ARGUMENT\", \"message\": \"Unexpected 503\"}}";
    assertNotNull(GeminiErrorFormatter.extractErrorObject(nonHtmlCommentPrefixJson));
    assertEquals(
        "HTTP 400 (INVALID_ARGUMENT): Unexpected 503",
        GeminiErrorFormatter.formatErrorMessage(nonHtmlCommentPrefixJson));

    String nonHtmlLinkPrefixJson =
        "Failed on <link> header: {\"error\": {\"code\": 400, \"message\": \"Malformed link\"}}";
    assertNotNull(GeminiErrorFormatter.extractErrorObject(nonHtmlLinkPrefixJson));
    assertEquals(
        "HTTP 400: Malformed link",
        GeminiErrorFormatter.formatErrorMessage(nonHtmlLinkPrefixJson));

    String bareParagraphJson = "<p>{\"error\": {\"code\": 429, \"message\": \"Quota exceeded\"}}</p>";
    assertNotNull(GeminiErrorFormatter.extractErrorObject(bareParagraphJson));
    assertEquals(
        "HTTP 429: Quota exceeded",
        GeminiErrorFormatter.formatErrorMessage(bareParagraphJson));
  }

  @Test
  public void summarizeThrowable_preservesSuppressedMultiRouteTcpIpErrorsAndNestedCauses() {
    ConnectException ipv6Failure = new ConnectException(
        "Failed to connect to generativelanguage.googleapis.com/2607:f8b0:4004:c07::5f:443");
    ipv6Failure.initCause(new SocketException("ENETUNREACH (Network is unreachable)"));

    SocketTimeoutException ipv4Failure = new SocketTimeoutException(
        "failed to connect to generativelanguage.googleapis.com/142.250.74.106 (port 443) after 10000ms");
    ipv4Failure.initCause(new SocketException("ETIMEDOUT (Connection timed out)"));
    ipv6Failure.addSuppressed(ipv4Failure);

    SSLHandshakeException tlsRetryFailure = new SSLHandshakeException("Connection closed by peer");
    ipv6Failure.addSuppressed(tlsRetryFailure);

    UnknownException wrapped = new UnknownException("Something unexpected happened.", ipv6Failure);

    String uiSummary = GeminiErrorFormatter.summarizeThrowable(wrapped);
    assertTrue("UI summary must respect MAX_SUMMARY_LENGTH, got " + uiSummary.length(),
        uiSummary.length() <= GeminiErrorFormatter.MAX_SUMMARY_LENGTH);
    assertTrue("UI summary must preserve primary ConnectException: " + uiSummary,
        uiSummary.contains("ConnectException"));
    assertTrue("UI summary must preserve ENETUNREACH root cause: " + uiSummary,
        uiSummary.contains("ENETUNREACH"));
    assertTrue("UI summary must preserve suppressed IPv4 timeout: " + uiSummary,
        uiSummary.contains("[suppressed: SocketTimeoutException:"));
    assertTrue("UI summary must preserve suppressed TLS error: " + uiSummary,
        uiSummary.contains("[suppressed: SSLHandshakeException: Connection closed by peer]"));

    String taskLogSummary = GeminiErrorFormatter.summarizeThrowableForTaskLog(wrapped);
    assertTrue("Task log summary must fit within MAX_TASK_LOG_SUMMARY_LENGTH",
        taskLogSummary.length() <= GeminiErrorFormatter.MAX_TASK_LOG_SUMMARY_LENGTH);
    assertTrue("Task log summary must preserve full IPv6 failure: " + taskLogSummary,
        taskLogSummary.contains("2607:f8b0:4004:c07::5f:443"));
    assertTrue("Task log summary must preserve full ENETUNREACH cause: " + taskLogSummary,
        taskLogSummary.contains("[cause: SocketException: ENETUNREACH (Network is unreachable)]"));
    assertTrue("Task log summary must preserve full suppressed IPv4 failure: " + taskLogSummary,
        taskLogSummary.contains("[suppressed: SocketTimeoutException: failed to connect to generativelanguage.googleapis.com/142.250.74.106 (port 443) after 10000ms]"));
    assertTrue("Task log summary must preserve suppressed IPv4 nested cause: " + taskLogSummary,
        taskLogSummary.contains("[cause: SocketException: ETIMEDOUT (Connection timed out)]"));
    assertTrue("Task log summary must preserve suppressed TLS error: " + taskLogSummary,
        taskLogSummary.contains("[suppressed: SSLHandshakeException: Connection closed by peer]"));
  }

  @Test
  public void summarizeThrowable_handlesCyclicSuppressedAndTopLevelNetworkExceptionTypes() {
    SocketException first = new SocketException("Connection reset");
    SocketException second = new SocketException("Broken pipe");
    first.addSuppressed(second);
    second.addSuppressed(first);

    String cycleSummary = GeminiErrorFormatter.summarizeThrowableForTaskLog(first);
    assertEquals("SocketException: Connection reset [suppressed: SocketException: Broken pipe]", cycleSummary);

    assertEquals(
        "SecurityException: Permission denied (missing INTERNET permission?)",
        GeminiErrorFormatter.summarizeThrowable(
            new SecurityException("Permission denied (missing INTERNET permission?)")));
    assertEquals(
        "UnresolvedAddressException",
        GeminiErrorFormatter.summarizeThrowable(new UnresolvedAddressException()));
    assertEquals(
        "CancellationException: Channel was cancelled",
        GeminiErrorFormatter.summarizeThrowable(new CancellationException("Channel was cancelled")));

    String longTcpMessage = "ConnectException: " + "A".repeat(700) + " [suppressed: ECONNREFUSED]";
    assertEquals(GeminiErrorFormatter.MAX_SUMMARY_LENGTH,
        GeminiErrorFormatter.formatErrorMessage(longTcpMessage).length());
    assertTrue(
        GeminiErrorFormatter.formatErrorMessageForTaskLog(longTcpMessage).contains("[suppressed: ECONNREFUSED]"));
  }

  @Test
  public void formatErrorMessageForTaskLog_preservesLongFormattedHttpHtmlBodyBeyondUiLimit() {
    String longBody = "A".repeat(700);
    String formattedHttpHtml = "HTTP 502: <html><body><p>" + longBody + "</p></body></html>";

    String uiFormatted = GeminiErrorFormatter.formatErrorMessage(formattedHttpHtml);
    assertEquals(GeminiErrorFormatter.MAX_SUMMARY_LENGTH, uiFormatted.length());
    assertTrue(uiFormatted.startsWith("HTTP 502: "));

    String taskLogFormatted = GeminiErrorFormatter.formatErrorMessageForTaskLog(formattedHttpHtml);
    assertTrue("Task log HTTP+HTML formatting must not clip at 500 chars, got " + taskLogFormatted.length(),
        taskLogFormatted.length() > GeminiErrorFormatter.MAX_SUMMARY_LENGTH);
    assertTrue(taskLogFormatted.length() <= GeminiErrorFormatter.MAX_TASK_LOG_SUMMARY_LENGTH);
    assertEquals("HTTP 502: " + longBody, taskLogFormatted);
  }

  @Test
  public void summarizeThrowable_capsAndFairlyAllocatesWhenManySuppressedRoutesExceedMinTokenBudget() {
    ConnectException primaryRoute = new ConnectException(
        "Failed to connect to /2607:f8b0:4004:c07::5f:443 " + "x".repeat(420));
    primaryRoute.initCause(new SocketException("ENETUNREACH"));
    for (int i = 0; i < 25; i++) {
      primaryRoute.addSuppressed(new SocketTimeoutException("route-" + i + " timed out"));
    }
    UnknownException wrapped = new UnknownException("Something unexpected happened.", primaryRoute);

    String uiSummary = GeminiErrorFormatter.summarizeThrowable(wrapped);
    assertTrue("UI summary must respect MAX_SUMMARY_LENGTH, got " + uiSummary.length(),
        uiSummary.length() <= GeminiErrorFormatter.MAX_SUMMARY_LENGTH);
    assertTrue("UI summary must preserve first ConnectException cause with host info: " + uiSummary,
        uiSummary.contains("[cause: ConnectException: Failed to connect to /2607:f8b0:4004:c07::5f:443"));
    assertTrue("UI summary must preserve nested SocketException ENETUNREACH root cause intact: " + uiSummary,
        uiSummary.contains("[cause: SocketException: ENETUNREACH]"));
    assertTrue("UI summary must preserve readable suppressed route details instead of stubbing: " + uiSummary,
        uiSummary.contains("[suppressed: SocketTimeoutException: route-0 timed out]"));
  }

  @Test
  public void summarizeThrowable_shortEarlyEntriesDoNotWasteBudgetAndTightSingleEntryClosesBracket() {
    // 1. Short early entries must not prematurely cap later entries when remaining budget fits them
    RuntimeException root = new RuntimeException("outer");
    for (int i = 0; i < 5; i++) {
      root.addSuppressed(new RuntimeException("r" + i));
    }
    root.addSuppressed(new SocketException("ENETUNREACH (Network is unreachable)"));
    root.addSuppressed(new SocketTimeoutException("late-route " + "z".repeat(200)));

    String mediumBudget = GeminiErrorFormatter.summarizeThrowable(root, 260);
    assertTrue("Medium budget summary must respect maxLength, got " + mediumBudget.length(),
        mediumBudget.length() <= 260);
    assertTrue("Short early suppressed entries must leave budget for subsequent SocketException: " + mediumBudget,
        mediumBudget.contains("[suppressed: SocketException: ENETUNREACH (Network is unreachable)]"));

    // 2. Small budget where only one related entry fits must format a cleanly closed bracket
    ConnectException longCause = new ConnectException(
        "Failed to connect to /2607:f8b0:4004:c07::5f:443 " + "x".repeat(120));
    longCause.addSuppressed(new SocketTimeoutException("secondary route timed out"));
    UnknownException tightWrapped = new UnknownException("Fail", longCause);

    String tightSummary = GeminiErrorFormatter.summarizeThrowable(tightWrapped, 70);
    assertTrue("Tight summary must respect maxLength, got " + tightSummary.length(),
        tightSummary.length() <= 70);
    assertTrue("Single-entry fallback must close related bracket cleanly: " + tightSummary,
        tightSummary.contains("[cause: ConnectException:") && tightSummary.endsWith("…]"));
  }

  @Test
  public void isOutOfMemoryError_handlesNullDirectWrappedCyclicAndDeepChains() {
    assertFalse(GeminiErrorFormatter.isOutOfMemoryError(null));
    assertFalse(GeminiErrorFormatter.isOutOfMemoryError(new RuntimeException("regular failure")));
    assertTrue(GeminiErrorFormatter.isOutOfMemoryError(new OutOfMemoryError("heap")));
    assertTrue(GeminiErrorFormatter.isOutOfMemoryError(
        new RuntimeException("outer", new IllegalStateException("mid", new OutOfMemoryError("inner")))));

    // Cyclic cause chain without OOM must terminate safely and return false
    RuntimeException a = new RuntimeException("a");
    RuntimeException b = new RuntimeException("b", a);
    a.initCause(b);
    assertFalse(GeminiErrorFormatter.isOutOfMemoryError(a));

    // Depth exceeding MAX_RELATED_TRAVERSAL_DEPTH (16) stops safely
    Throwable deep = new OutOfMemoryError("too deep");
    for (int i = 0; i < 17; i++) {
      deep = new RuntimeException("wrap-" + i, deep);
    }
    assertFalse(GeminiErrorFormatter.isOutOfMemoryError(deep));
  }
}
