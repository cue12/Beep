package il.co.bensavit.beep.services.gemini;

import android.app.Application;

import org.junit.After;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import org.robolectric.shadows.ShadowLooper;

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
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

@RunWith(RobolectricTestRunner.class)
@Config(application = Application.class)
public class GeminiApiClientTest {

  @After
  public void tearDown() {
    GeminiApiClient.INSTANCE.clearModelCache(null);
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
  }
}
