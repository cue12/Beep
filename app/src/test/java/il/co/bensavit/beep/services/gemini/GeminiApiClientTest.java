package il.co.bensavit.beep.services.gemini;

import android.app.Application;
import android.os.SystemClock;

import org.junit.After;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.Implementation;
import org.robolectric.annotation.Implements;
import org.robolectric.annotation.Resetter;
import org.robolectric.shadows.ShadowLooper;
import org.robolectric.shadows.ShadowPausedSystemClock;
import org.robolectric.shadows.ShadowSystemClock;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.SocketException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import il.co.bensavit.beep.services.TranscriptionCallback;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

@RunWith(RobolectricTestRunner.class)
@Config(application = Application.class)
public class GeminiApiClientTest {

  @After
  public void tearDown() {
    GeminiApiClient.INSTANCE.clearModelCache(null);
    GeminiModelCooldownTracker.INSTANCE.clearAll();
  }

  @Test
  public void checkModelAvailability_nullCallback_doesNotThrowNpe() {
    GeminiApiClient.INSTANCE.checkModelAvailability(null, "valid_key", null);
    GeminiApiClient.INSTANCE.checkModelAvailability("gemini-1.5-flash", null, null);
    GeminiApiClient.INSTANCE.checkModelAvailability("gemini-1.5-flash", "   ", null);
    GeminiApiClient.INSTANCE.checkModelAvailability("auto", "valid_key", null);
    GeminiApiClient.INSTANCE.checkModelAvailability("gemini-1.5-flash", "valid_key", null);
  }

  @Test
  public void checkModelAvailability_autoModel_invokesOnSuccess() throws Exception {
    CountDownLatch latch = new CountDownLatch(1);
    boolean[] successCalled = new boolean[1];
    GeminiApiClient.INSTANCE.checkModelAvailability("auto", "valid_key", new TranscriptionCallback() {
      @Override
      public void onSuccess(String result) {
        successCalled[0] = true;
        latch.countDown();
      }

      @Override
      public void onError(String error) {}
    });
    ShadowLooper.idleMainLooper();
    assertTrue("Auto model callback should complete", latch.await(2, TimeUnit.SECONDS));
    assertTrue("Auto model should immediately trigger onSuccess", successCalled[0]);
  }

  @Test
  public void getCachedModels_respectsTtlAndApiKeyIsolation() {
    long now = System.currentTimeMillis();
    GeminiApiClient.INSTANCE.cacheModels("key-a", Collections.singletonList("gemini-2.5-flash"), now);

    assertEquals(Collections.singletonList("gemini-2.5-flash"), GeminiApiClient.INSTANCE.getCachedModels("key-a"));
    assertEquals(Collections.emptyList(), GeminiApiClient.INSTANCE.getCachedModels("key-b"));

    long expired = now - GeminiApiClient.MODEL_CACHE_TTL_MS - 1_000L;
    GeminiApiClient.INSTANCE.cacheModels("key-a", Collections.singletonList("gemini-2.5-flash"), expired);
    assertEquals(Collections.emptyList(), GeminiApiClient.INSTANCE.getCachedModels("key-a"));

    long future = now + 60_000L;
    GeminiApiClient.INSTANCE.cacheModels("key-a", Collections.singletonList("gemini-2.5-flash"), future);
    assertEquals(Collections.emptyList(), GeminiApiClient.INSTANCE.getCachedModels("key-a"));
  }

  @Test
  public void clearModelCache_onlyClearsMatchingApiKey() {
    long now = System.currentTimeMillis();
    GeminiApiClient.INSTANCE.cacheModels("key-a", Collections.singletonList("gemini-2.5-flash"), now);

    GeminiApiClient.INSTANCE.clearModelCache("key-b");
    assertEquals(Collections.singletonList("gemini-2.5-flash"), GeminiApiClient.INSTANCE.getCachedModels("key-a"));

    GeminiApiClient.INSTANCE.clearModelCache("key-a");
    assertEquals(Collections.emptyList(), GeminiApiClient.INSTANCE.getCachedModels("key-a"));
  }

  @Test
  public void clearModelCache_preservesActiveCooldownEntries() {
    long now = System.currentTimeMillis();
    GeminiApiClient.INSTANCE.cacheModels("key-a", Collections.singletonList("gemini-2.5-flash"), now);
    GeminiModelCooldownTracker.INSTANCE.recordFailure(
        "key-a", "gemini-2.5-flash", GeminiModelFallbackPolicy.FallbackReason.QUOTA_OR_RATE_LIMIT);
    GeminiModelCooldownTracker.INSTANCE.recordFailure(
        "key-a", "gemini-retired-flash", GeminiModelFallbackPolicy.FallbackReason.MODEL_NOT_FOUND);

    GeminiApiClient.INSTANCE.clearModelCache("key-a");

    assertEquals(Collections.emptyList(), GeminiApiClient.INSTANCE.getCachedModels("key-a"));
    assertTrue(GeminiModelCooldownTracker.INSTANCE.isInCooldown("key-a", "gemini-2.5-flash"));
    assertTrue(GeminiModelCooldownTracker.INSTANCE.isInCooldown("key-a", "gemini-retired-flash"));
  }

  @Test
  public void cooldownTracker_defaultClock_advancesWithElapsedRealtime() {
    GeminiModelCooldownTracker.INSTANCE.recordFailure(
        "key-rt", "gemini-2.5-flash", GeminiModelFallbackPolicy.FallbackReason.QUOTA_OR_RATE_LIMIT);
    assertTrue(GeminiModelCooldownTracker.INSTANCE.isInCooldown("key-rt", "gemini-2.5-flash"));

    ShadowSystemClock.advanceBy(Duration.ofMillis(GeminiModelCooldownTracker.COOLDOWN_QUOTA_MS));
    assertFalse(GeminiModelCooldownTracker.INSTANCE.isInCooldown("key-rt", "gemini-2.5-flash"));
  }

  @Implements(SystemClock.class)
  public static class ZeroStartSystemClockShadow extends ShadowPausedSystemClock {
    private static long offsetMs;

    static void resetElapsedRealtimeToZero() {
      offsetMs = ShadowPausedSystemClock.elapsedRealtime();
    }

    @Implementation
    protected static long elapsedRealtime() {
      return ShadowPausedSystemClock.elapsedRealtime() - offsetMs;
    }

    @Resetter
    public static void reset() {
      offsetMs = 0L;
      ShadowPausedSystemClock.reset();
    }
  }

  @Test
  @Config(shadows = ZeroStartSystemClockShadow.class)
  public void cooldownTracker_defaultClock_handlesZeroElapsedRealtimeWithoutMixingClocks() {
    ZeroStartSystemClockShadow.resetElapsedRealtimeToZero();
    assertEquals(0L, SystemClock.elapsedRealtime());

    GeminiModelCooldownTracker.INSTANCE.recordFailure(
        "key-zero", "gemini-2.5-flash", GeminiModelFallbackPolicy.FallbackReason.QUOTA_OR_RATE_LIMIT);
    assertTrue(GeminiModelCooldownTracker.INSTANCE.isInCooldown("key-zero", "gemini-2.5-flash"));

    ShadowSystemClock.advanceBy(Duration.ofMillis(GeminiModelCooldownTracker.COOLDOWN_QUOTA_MS));
    assertFalse(GeminiModelCooldownTracker.INSTANCE.isInCooldown("key-zero", "gemini-2.5-flash"));
  }

  @Test
  public void parseModelsPage_handlesNextPageTokenDeduplicationAndJsonNull() throws Exception {
    Set<String> modelIds = new LinkedHashSet<>();
    String page1 = "{"
        + "\"models\": ["
        + "  {\"name\": \"models/gemini-2.5-flash\", \"supportedGenerationMethods\": [\"generateContent\"]},"
        + "  {\"name\": \"models/text-embedding-004\", \"supportedGenerationMethods\": [\"embedContent\"]},"
        + "  {\"name\": \"models/\", \"supportedGenerationMethods\": [\"generateContent\"]}"
        + "],"
        + "\"nextPageToken\": \"token-2\""
        + "}";
    String page2 = "{"
        + "\"models\": ["
        + "  {\"name\": \"models/gemini-2.5-flash\", \"supportedGenerationMethods\": [\"generateContent\"]},"
        + "  {\"name\": \"models/gemini-2.0-flash\", \"supportedGenerationMethods\": [\"generateContent\", \"countTokens\"]}"
        + "],"
        + "\"nextPageToken\": null"
        + "}";

    assertEquals("token-2", GeminiApiClient.parseModelsPage(page1, modelIds, () -> false));
    assertEquals("", GeminiApiClient.parseModelsPage(page2, modelIds, () -> false));
    assertEquals(Arrays.asList("gemini-2.5-flash", "gemini-2.0-flash"), new ArrayList<>(modelIds));
  }

  @Test
  public void parseModelsPage_returnsNullWhenCancelledAndHandlesMissingModels() throws Exception {
    Set<String> modelIds = new LinkedHashSet<>();
    assertEquals("", GeminiApiClient.parseModelsPage("{}", modelIds, () -> false));
    assertTrue(modelIds.isEmpty());

    assertNull(GeminiApiClient.parseModelsPage("{}", modelIds, () -> true));
    assertNull(GeminiApiClient.parseModelsPage("{\"models\": [], \"nextPageToken\": \"tok\"}", modelIds, () -> true));
    assertTrue(modelIds.isEmpty());

    String page = "{\"models\": [{\"name\": \"models/gemini-2.5-flash\", \"supportedGenerationMethods\": [\"generateContent\"]}]}";
    assertNull(GeminiApiClient.parseModelsPage(page, modelIds, () -> true));
    assertNull(GeminiApiClient.parseModelsPage("not-json", modelIds, () -> true));
    assertTrue(modelIds.isEmpty());

    String twoModelsPage = "{"
        + "\"models\": ["
        + "  {\"name\": \"models/gemini-2.5-flash\", \"supportedGenerationMethods\": [\"generateContent\"]},"
        + "  {\"name\": \"models/gemini-2.0-flash\", \"supportedGenerationMethods\": [\"generateContent\"]}"
        + "]"
        + "}";
    AtomicInteger checks = new AtomicInteger();
    assertNull(GeminiApiClient.parseModelsPage(twoModelsPage, modelIds, () -> checks.incrementAndGet() >= 3));
    assertEquals(3, checks.get());
    assertEquals(Collections.singletonList("gemini-2.5-flash"), new ArrayList<>(modelIds));
  }

  @Test
  public void parseModelsPage_skipsMalformedAndNullNameEntries() throws Exception {
    Set<String> modelIds = new LinkedHashSet<>();
    String page = "{"
        + "\"models\": ["
        + "  null,"
        + "  \"not-an-object\","
        + "  {\"supportedGenerationMethods\": [\"generateContent\"]},"
        + "  {\"name\": null, \"supportedGenerationMethods\": [\"generateContent\"]},"
        + "  {\"name\": 123, \"supportedGenerationMethods\": [\"generateContent\"]},"
        + "  {\"name\": true, \"supportedGenerationMethods\": [\"generateContent\"]},"
        + "  {\"name\": {}, \"supportedGenerationMethods\": [\"generateContent\"]},"
        + "  {\"name\": [], \"supportedGenerationMethods\": [\"generateContent\"]},"
        + "  {\"name\": \"models/gemini-2.5-flash\", \"supportedGenerationMethods\": [\"generateContent\"]}"
        + "],"
        + "\"nextPageToken\": {\"bad\": true}"
        + "}";

    assertEquals("", GeminiApiClient.parseModelsPage(page, modelIds, () -> false));
    assertEquals(Collections.singletonList("gemini-2.5-flash"), new ArrayList<>(modelIds));
  }

  @Test
  public void parseErrorMessage_extractsApiMessageAndHandlesNullOrPlainText() {
    assertEquals(
        "API key not valid",
        GeminiApiClient.parseErrorMessage("{\"error\": {\"message\": \"API key not valid\"}}", 400));
    assertEquals(
        "Server responded with 400",
        GeminiApiClient.parseErrorMessage("{\"error\": {\"message\": null}}", 400));
    assertEquals(
        "Server responded with 400",
        GeminiApiClient.parseErrorMessage("{\"error\": {\"message\": \"   \"}}", 400));
    assertEquals(
        "Server responded with 400",
        GeminiApiClient.parseErrorMessage("{\"error\": null}", 400));
    assertEquals(
        "Server responded with 400",
        GeminiApiClient.parseErrorMessage("{\"error\": \"oops\"}", 400));
    assertEquals(
        "Server responded with 400",
        GeminiApiClient.parseErrorMessage("{\"error\": {\"message\": 123}}", 400));
    assertEquals(
        "Server responded with 400",
        GeminiApiClient.parseErrorMessage("{\"error\": {\"message\": {\"detail\": \"x\"}}}", 400));
    assertEquals(
        "Server responded with 400",
        GeminiApiClient.parseErrorMessage("{\"error\": {\"message\": [\"a\"]}}", 400));
    assertEquals(
        "Bad Gateway",
        GeminiApiClient.parseErrorMessage("  Bad Gateway  ", 502));
    assertEquals(
        "Server responded with 500",
        GeminiApiClient.parseErrorMessage("", 500));
    assertEquals(
        "Server responded with 500",
        GeminiApiClient.parseErrorMessage(null, 500));

    String html502 = "<!DOCTYPE html><html><head><title>Error 502 (Server Error)!!1</title>"
        + "<style>body{font-weight:500}</style></head>"
        + "<body><p><b>502.</b> That's an error.</p></body></html>";
    assertEquals(
        "Error 502 (Server Error)!!1 - 502. That's an error.",
        GeminiApiClient.parseErrorMessage(html502, 502));
  }

  @Test
  public void formatHttpErrorMessage_preservesHttpStatusCodeForJsonHtmlAndEmptyBodies() {
    assertEquals(
        "HTTP 400: API key not valid",
        GeminiApiClient.formatHttpErrorMessage("{\"error\": {\"message\": \"API key not valid\"}}", 400));
    assertEquals(
        "HTTP 403: Permission denied",
        GeminiApiClient.formatHttpErrorMessage("{\"error\": {\"message\": \"Permission denied\"}}", 403));
    assertEquals(
        "HTTP 502: Error 502 (Bad Gateway) - Temporary error",
        GeminiApiClient.formatHttpErrorMessage(
            "<!DOCTYPE html><html><head><title>Error 502 (Bad Gateway)</title></head>"
                + "<body><p>Temporary error</p></body></html>",
            502));
    assertEquals(
        "HTTP 503 (Server responded with 503)",
        GeminiApiClient.formatHttpErrorMessage("", 503));
    assertEquals(
        "HTTP 500 (Server responded with 500)",
        GeminiApiClient.formatHttpErrorMessage(null, 500));

    String styleScriptOnlyHtml = "<!DOCTYPE html><html><head>"
        + "<style>body{font-weight:500;z-index:404}</style>"
        + "<script>location='/login'</script></head><body></body></html>";
    assertEquals(
        "Server responded with 502",
        GeminiApiClient.parseErrorMessage(styleScriptOnlyHtml, 502));
    assertEquals(
        "HTTP 502 (Server responded with 502)",
        GeminiApiClient.formatHttpErrorMessage(styleScriptOnlyHtml, 502));

    String htmlWithEscapedTags =
        "<html><body><p>Expected JSON, got &lt;html&gt; document</p></body></html>";
    assertEquals(
        "HTTP 502: Expected JSON, got <html> document",
        GeminiApiClient.formatHttpErrorMessage(htmlWithEscapedTags, 502));

    String jsonWithHtmlEscapedTags =
        "{\"error\": {\"message\": \"<html><body><p>Unexpected &lt;html&gt; token</p></body></html>\"}}";
    assertEquals(
        "HTTP 400: Unexpected <html> token",
        GeminiApiClient.formatHttpErrorMessage(jsonWithHtmlEscapedTags, 400));
  }

  @Test
  public void readErrorMessage_preservesTcpIpErrorWhenErrorStreamFails() throws Exception {
    HttpURLConnection failingConn = new HttpURLConnection(URI.create("https://generativelanguage.googleapis.com/v1beta/models").toURL()) {
      @Override
      public void disconnect() {}

      @Override
      public boolean usingProxy() {
        return false;
      }

      @Override
      public void connect() {}

      @Override
      public InputStream getErrorStream() {
        return new InputStream() {
          @Override
          public int read() throws IOException {
            throw new SocketException("Connection reset by peer");
          }
        };
      }
    };

    String errorMessage = GeminiApiClient.readErrorMessage(failingConn, 502);
    assertTrue("Should preserve HTTP 502 status: " + errorMessage,
        errorMessage.startsWith("HTTP 502:"));
    assertTrue("Should preserve TCP/IP SocketException from error stream read: " + errorMessage,
        errorMessage.contains("SocketException: Connection reset by peer"));
  }

  @Test
  public void readErrorMessages_budgetsPrefixOnceSoLongStreamReadErrorPreservesNestedCause() throws Exception {
    String longDetail = "Failed to read upstream error stream " + "x".repeat(480);
    IOException nestedReadFailure = new IOException(
        longDetail,
        new SocketException("ENETUNREACH (Network is unreachable)"));

    HttpURLConnection failingConn = new HttpURLConnection(
        URI.create("https://generativelanguage.googleapis.com/v1beta/models").toURL()) {
      @Override
      public void disconnect() {}

      @Override
      public boolean usingProxy() {
        return false;
      }

      @Override
      public void connect() {}

      @Override
      public InputStream getErrorStream() {
        return new InputStream() {
          @Override
          public int read() throws IOException {
            throw nestedReadFailure;
          }
        };
      }
    };

    GeminiApiClient.HttpErrorResult result = GeminiApiClient.readErrorMessages(failingConn, 502);
    assertTrue("UI error must stay within MAX_SUMMARY_LENGTH, got " + result.uiError.length(),
        result.uiError.length() <= GeminiErrorFormatter.MAX_SUMMARY_LENGTH);
    assertTrue("UI error must start with HTTP 502: " + result.uiError,
        result.uiError.startsWith("HTTP 502: failed to read error body: "));
    assertTrue("UI error must preserve nested SocketException without double-truncation: " + result.uiError,
        result.uiError.contains("[cause: SocketException: ENETUNREACH (Network is unreachable)]"));

    assertTrue("Task log error must stay within MAX_TASK_LOG_SUMMARY_LENGTH",
        result.taskLogError.length() <= GeminiErrorFormatter.MAX_TASK_LOG_SUMMARY_LENGTH);
    assertTrue("Task log error must preserve full message beyond 500 chars: " + result.taskLogError,
        result.taskLogError.length() > GeminiErrorFormatter.MAX_SUMMARY_LENGTH);
    assertTrue("Task log error must preserve nested SocketException: " + result.taskLogError,
        result.taskLogError.contains("[cause: SocketException: ENETUNREACH (Network is unreachable)]"));
  }

  @Test
  public void readErrorMessages_parsesLongHtmlErrorBodyIntoUiAndTaskLogBudgets() throws Exception {
    String longBody = "Upstream gateway timeout detail " + "A".repeat(700);
    String htmlBody = "<html><head><title>Error 502</title><style>body{color:red}</style></head>"
        + "<body><p>" + longBody + "</p></body></html>";

    HttpURLConnection htmlConn = new HttpURLConnection(
        URI.create("https://generativelanguage.googleapis.com/v1beta/models").toURL()) {
      @Override
      public void disconnect() {}

      @Override
      public boolean usingProxy() {
        return false;
      }

      @Override
      public void connect() {}

      @Override
      public InputStream getErrorStream() {
        return new ByteArrayInputStream(htmlBody.getBytes(StandardCharsets.UTF_8));
      }
    };

    GeminiApiClient.HttpErrorResult result = GeminiApiClient.readErrorMessages(htmlConn, 502);
    assertEquals(GeminiErrorFormatter.MAX_SUMMARY_LENGTH, result.uiError.length());
    assertTrue(result.uiError.startsWith("HTTP 502: Error 502 - Upstream gateway timeout detail "));
    assertTrue(result.uiError.endsWith("…"));
    assertEquals("HTTP 502: Error 502 - " + longBody, result.taskLogError);
  }

  @Test
  public void handleModelFetchFailure_handlesOomWrappedOomPartialFormattingFailureAndCancellation() {
    // 1. Direct OutOfMemoryError
    AtomicReference<String> uiRef = new AtomicReference<>();
    AtomicReference<String> logRef = new AtomicReference<>();
    GeminiApiClient.INSTANCE.handleModelFetchFailure(
        null, null, (ui, log) -> {
          uiRef.set(ui);
          logRef.set(log);
        }, "Error fetching Gemini models", new OutOfMemoryError("heap"));
    ShadowLooper.idleMainLooper();
    assertEquals("OutOfMemoryError", uiRef.get());
    assertEquals("OutOfMemoryError", logRef.get());

    // 2. Wrapped OutOfMemoryError
    uiRef.set(null);
    logRef.set(null);
    GeminiApiClient.INSTANCE.handleModelFetchFailure(
        null, null, (ui, log) -> {
          uiRef.set(ui);
          logRef.set(log);
        }, "Error fetching Gemini models", new RuntimeException(new OutOfMemoryError("wrapped heap")));
    ShadowLooper.idleMainLooper();
    assertEquals("OutOfMemoryError", uiRef.get());
    assertEquals("OutOfMemoryError", logRef.get());

    // 3. Non-OOM Error
    uiRef.set(null);
    logRef.set(null);
    GeminiApiClient.INSTANCE.handleModelFetchFailure(
        null, null, (ui, log) -> {
          uiRef.set(ui);
          logRef.set(log);
        }, "Error fetching Gemini models", new AssertionError("bad state"));
    ShadowLooper.idleMainLooper();
    assertEquals("AssertionError: bad state", uiRef.get());
    assertEquals("AssertionError: bad state", logRef.get());

    // 4. Partial formatting failure (summarizeThrowableForTaskLog throws) falls back taskLogSummary to uiSummary
    uiRef.set(null);
    logRef.set(null);
    Throwable flakyMsgError = new RuntimeException() {
      @Override
      public String getMessage() {
        for (StackTraceElement frame : Thread.currentThread().getStackTrace()) {
          if ("summarizeThrowableForTaskLog".equals(frame.getMethodName())) {
            throw new RuntimeException("boom on task-log format");
          }
        }
        return "Transient discovery error";
      }
    };
    GeminiApiClient.INSTANCE.handleModelFetchFailure(
        null, null, (ui, log) -> {
          uiRef.set(ui);
          logRef.set(log);
        }, "Error fetching Gemini models", flakyMsgError);
    ShadowLooper.idleMainLooper();
    assertEquals("Transient discovery error", uiRef.get());
    assertEquals("Transient discovery error", logRef.get());

    // 5. Always-throwing getMessage falls back to Unknown error without dropping callback
    uiRef.set(null);
    logRef.set(null);
    Throwable alwaysThrowsError = new RuntimeException() {
      @Override
      public String getMessage() {
        throw new RuntimeException("always fails");
      }
    };
    GeminiApiClient.INSTANCE.handleModelFetchFailure(
        null, null, (ui, log) -> {
          uiRef.set(ui);
          logRef.set(log);
        }, "Error fetching Gemini models", alwaysThrowsError);
    ShadowLooper.idleMainLooper();
    assertEquals("Unknown error", uiRef.get());
    assertEquals("Unknown error", logRef.get());

    // 6. Cancelled RequestHandle suppresses handleModelFetchFailure callback
    AtomicBoolean called = new AtomicBoolean(false);
    GeminiRequestManager.RequestHandle cancelledHandle =
        GeminiRequestManager.INSTANCE.getOrStartRequest("req-cancelled-handle-" + System.nanoTime());
    GeminiRequestManager.INSTANCE.cancelRequest(cancelledHandle);
    GeminiApiClient.INSTANCE.handleModelFetchFailure(
        null, cancelledHandle, (ui, log) -> called.set(true), "Error fetching Gemini models", new IOException("fail"));
    ShadowLooper.idleMainLooper();
    assertFalse("Cancelled handle must suppress error callback", called.get());

    // 7. Secondary OutOfMemoryError thrown during formatting surfaces OutOfMemoryError
    uiRef.set(null);
    logRef.set(null);
    Throwable oomDuringFormatError = new RuntimeException() {
      @Override
      public String getMessage() {
        throw new OutOfMemoryError("heap exhausted while formatting");
      }
    };
    GeminiApiClient.INSTANCE.handleModelFetchFailure(
        null, null, (ui, log) -> {
          uiRef.set(ui);
          logRef.set(log);
        }, "Error fetching Gemini models", oomDuringFormatError);
    ShadowLooper.idleMainLooper();
    assertEquals("OutOfMemoryError", uiRef.get());
    assertEquals("OutOfMemoryError", logRef.get());

    // 8. Cancelled requestId via cancelRequest(requestId) suppresses handleModelFetchFailure callback
    AtomicBoolean cancelledIdCalled = new AtomicBoolean(false);
    String cancelledReqId = GeminiRequestManager.INSTANCE.startRequest("req-cancelled-id-" + System.nanoTime());
    GeminiRequestManager.INSTANCE.cancelRequest(cancelledReqId);
    GeminiApiClient.INSTANCE.handleModelFetchFailure(
        cancelledReqId, null, (ui, log) -> cancelledIdCalled.set(true), "Error fetching Gemini models",
        new IOException("fail"));
    ShadowLooper.idleMainLooper();
    assertFalse("Cancelled requestId must suppress error callback", cancelledIdCalled.get());

    // 9. Secondary OutOfMemoryError thrown only during summarizeThrowableForTaskLog preserves uiSummary
    uiRef.set(null);
    logRef.set(null);
    Throwable oomOnTaskLogOnlyError = new RuntimeException() {
      @Override
      public String getMessage() {
        for (StackTraceElement frame : Thread.currentThread().getStackTrace()) {
          if ("summarizeThrowableForTaskLog".equals(frame.getMethodName())) {
            throw new OutOfMemoryError("heap exhausted on task-log format");
          }
        }
        return "Transient discovery error";
      }
    };
    GeminiApiClient.INSTANCE.handleModelFetchFailure(
        null, null, (ui, log) -> {
          uiRef.set(ui);
          logRef.set(log);
        }, "Error fetching Gemini models", oomOnTaskLogOnlyError);
    ShadowLooper.idleMainLooper();
    assertEquals("Transient discovery error", uiRef.get());
    assertEquals("Transient discovery error", logRef.get());
  }

  @Test
  public void postModelError_suppressesCallbackWhenCancelledBeforeMainThreadExecution() {
    // 1. Cancellation via RequestHandle after posting to main looper
    AtomicBoolean handleCallbackCalled = new AtomicBoolean(false);
    GeminiRequestManager.RequestHandle handle =
        GeminiRequestManager.INSTANCE.getOrStartRequest("req-post-cancel-handle-" + System.nanoTime());
    GeminiApiClient.INSTANCE.postModelError(
        null, handle, (ui, log) -> handleCallbackCalled.set(true), "HTTP 502", "HTTP 502");
    GeminiRequestManager.INSTANCE.cancelRequest(handle);
    ShadowLooper.idleMainLooper();
    assertFalse("postModelError must suppress callback if handle cancelled before main looper runs",
        handleCallbackCalled.get());

    // 2. Cancellation via requestId (stopCurrentTranscription marks handle cancelled while tracked)
    AtomicBoolean idCallbackCalled = new AtomicBoolean(false);
    String requestId = GeminiRequestManager.INSTANCE.startRequest("req-post-cancel-id-" + System.nanoTime());
    try {
      GeminiApiClient.INSTANCE.postModelError(
          requestId, null, (ui, log) -> idCallbackCalled.set(true), "HTTP 502", "HTTP 502");
      GeminiRequestManager.INSTANCE.stopCurrentTranscription();
      ShadowLooper.idleMainLooper();
      assertFalse("postModelError must suppress callback if requestId cancelled before main looper runs",
          idCallbackCalled.get());
    } finally {
      GeminiRequestManager.INSTANCE.finishRequest(requestId);
    }

    // 3. Cancellation via cancelRequest(requestId) removes handle from map and still suppresses callback
    AtomicBoolean cancelIdCallbackCalled = new AtomicBoolean(false);
    String cancelRequestId = GeminiRequestManager.INSTANCE.startRequest("req-post-cancel-remove-" + System.nanoTime());
    GeminiApiClient.INSTANCE.postModelError(
        cancelRequestId, null, (ui, log) -> cancelIdCallbackCalled.set(true), "HTTP 502", "HTTP 502");
    GeminiRequestManager.INSTANCE.cancelRequest(cancelRequestId);
    ShadowLooper.idleMainLooper();
    assertFalse("postModelError must suppress callback if cancelRequest(requestId) ran before main looper runs",
        cancelIdCallbackCalled.get());
  }

  @Test
  public void fetchGeminiModels_pinsRequestHandleAndShortCircuitsCancelledRequests() {
    // 1. Unknown requestId returns early without invoking callbacks
    AtomicBoolean unknownCalled = new AtomicBoolean(false);
    GeminiApiClient.INSTANCE.fetchGeminiModels(
        "valid-key",
        "req-unknown-" + System.nanoTime(),
        models -> unknownCalled.set(true),
        error -> unknownCalled.set(true));
    ShadowLooper.idleMainLooper();
    assertFalse("Unknown requestId must return early without invoking callbacks", unknownCalled.get());

    // 2. Already-cancelled requestId returns early without invoking callbacks
    AtomicBoolean cancelledIdCalled = new AtomicBoolean(false);
    String cancelledReqId = GeminiRequestManager.INSTANCE.startRequest("req-fetch-cancelled-" + System.nanoTime());
    GeminiRequestManager.INSTANCE.cancelRequest(cancelledReqId);
    GeminiApiClient.INSTANCE.fetchGeminiModels(
        "valid-key",
        cancelledReqId,
        models -> cancelledIdCalled.set(true),
        error -> cancelledIdCalled.set(true));
    ShadowLooper.idleMainLooper();
    assertFalse("Already-cancelled requestId must return early without invoking callbacks", cancelledIdCalled.get());

    // 3. Already-cancelled RequestHandle short-circuits before scheduling work (both valid and empty keys)
    AtomicBoolean cancelledHandleCalled = new AtomicBoolean(false);
    GeminiRequestManager.RequestHandle cancelledHandle =
        GeminiRequestManager.INSTANCE.getOrStartRequest("req-fetch-cancelled-handle-" + System.nanoTime());
    GeminiRequestManager.INSTANCE.cancelRequest(cancelledHandle);
    GeminiApiClient.INSTANCE.fetchGeminiModels(
        "valid-key",
        cancelledHandle,
        models -> cancelledHandleCalled.set(true),
        error -> cancelledHandleCalled.set(true));
    GeminiApiClient.INSTANCE.fetchGeminiModels(
        "",
        cancelledHandle,
        models -> cancelledHandleCalled.set(true),
        (ui, log) -> cancelledHandleCalled.set(true));
    assertTrue("Cancelled RequestHandle must short-circuit without posting to main looper",
        ShadowLooper.shadowMainLooper().isIdle());
    ShadowLooper.idleMainLooper();
    assertFalse("Already-cancelled RequestHandle must return early without invoking callbacks",
        cancelledHandleCalled.get());

    // 4. Pinned handle suppresses stale callback even when requestId is cancelled and immediately reused
    AtomicBoolean reusedIdCalled = new AtomicBoolean(false);
    String reusedRequestId = GeminiRequestManager.INSTANCE.startRequest("req-fetch-reused-" + System.nanoTime());
    try {
      GeminiApiClient.INSTANCE.fetchGeminiModels(
          "",
          reusedRequestId,
          models -> reusedIdCalled.set(true),
          error -> reusedIdCalled.set(true));
      GeminiRequestManager.INSTANCE.cancelRequest(reusedRequestId);
      GeminiRequestManager.INSTANCE.startRequest(reusedRequestId);
      ShadowLooper.idleMainLooper();
      assertFalse("Pinned RequestHandle must suppress stale callback after requestId reuse",
          reusedIdCalled.get());
    } finally {
      GeminiRequestManager.INSTANCE.finishRequest(reusedRequestId);
    }
  }
}
