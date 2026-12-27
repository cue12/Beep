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

import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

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
}
