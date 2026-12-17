package il.co.bensavit.beep.services.gemini;

import android.app.Application;
import android.content.Context;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

@RunWith(RobolectricTestRunner.class)
@Config(application = Application.class)
public class GeminiModelFallbackPolicyTest {

  private final GeminiModelFallbackPolicy policy = GeminiModelFallbackPolicy.INSTANCE;

  @Test
  public void getPrioritizedModels_sortsByVersionAndVariantWithoutHardcodedPins() {
    List<String> input = Arrays.asList(
        "gemini-2.0-flash",
        "gemini-2.5-flash-lite",
        "gemini-2.5-pro-latest",
        "gemini-flash-latest",
        "gemini-1.5-flash-8b-latest",
        "gemini-1.5-flash",
        "gemini-2.5-flash-latest",
        "gemini-2.5-flash",
        "gemini-3.0-flash",
        "gemini-2.5-flash",
        null,
        "  "
    );

    List<String> result = policy.getPrioritizedModels(input);

    assertEquals(Arrays.asList(
        "gemini-3.0-flash",
        "gemini-2.5-flash",
        "gemini-2.5-flash-latest",
        "gemini-2.5-flash-lite",
        "gemini-2.0-flash",
        "gemini-1.5-flash",
        "gemini-1.5-flash-8b-latest",
        "gemini-flash-latest",
        "gemini-2.5-pro-latest"
    ), result);
  }

  @Test
  public void getPrioritizedModels_comparesNumericVersionsNotLexicographically() {
    List<String> input = Arrays.asList("gemini-2.9-flash", "gemini-2.10-flash", "gemini-10.0-flash");

    assertEquals(
        Arrays.asList("gemini-10.0-flash", "gemini-2.10-flash", "gemini-2.9-flash"),
        policy.getPrioritizedModels(input));
  }

  @Test
  public void getPrioritizedModels_returnsEmptyForNullOrEmpty() {
    assertEquals(Collections.emptyList(), policy.getPrioritizedModels(null));
    assertEquals(Collections.emptyList(), policy.getPrioritizedModels(Collections.emptyList()));
  }

  @Test
  public void getPrioritizedModels_deduplicatesByNormalizedLowercaseId() {
    List<String> input = Arrays.asList(
        "models/gemini-2.5-flash",
        "gemini-2.5-flash",
        "GEMINI-2.5-FLASH",
        "models/",
        "gemini-2.0-flash"
    );

    assertEquals(
        Arrays.asList("models/gemini-2.5-flash", "gemini-2.0-flash"),
        policy.getPrioritizedModels(input));
  }

  @Test
  public void isQuotaOrRateLimitError_handlesPrecedingBracesInContextTags() {
    String rawMsg = "[Task {id=123}] Error: {\"error\": {\"code\": 429, \"status\": \"RESOURCE_EXHAUSTED\"}}";
    assertTrue(policy.isQuotaOrRateLimitError(new RuntimeException(rawMsg)));
  }

  @Test
  public void isQuotaOrRateLimitError_handlesTrailingBracesInContextTags() {
    String rawMsg = "[Task {id=123}] Error: {\"error\": {\"code\": 429, \"status\": \"RESOURCE_EXHAUSTED\"}} [Metadata {app=beep}]";
    assertTrue(policy.isQuotaOrRateLimitError(new RuntimeException(rawMsg)));
  }

  @Test
  public void isQuotaOrRateLimitError_handlesBracesInStringLiterals() {
    String rawMsg = "Error payload: {\"error\": {\"code\": 429, \"message\": \"User error: } bracket inside string\"}}";
    assertTrue(policy.isQuotaOrRateLimitError(new RuntimeException(rawMsg)));
  }

  @Test
  public void isQuotaOrRateLimitError_detectsQuotaInStructuredJsonWithoutMatchingStatus() {
    String rawMsg = "Context payload: {\"error\": {\"code\": 429, \"status\": \"UNKNOWN_STATUS\"}}";
    assertTrue(policy.isQuotaOrRateLimitError(new RuntimeException(rawMsg)));
  }

  @Test
  public void isQuotaOrRateLimitError_detectsRateLimitInPlainMessage() {
    assertTrue(policy.isQuotaOrRateLimitError(new RuntimeException("429 Too Many Requests")));
    assertTrue(policy.isQuotaOrRateLimitError(new RuntimeException("503 Service Unavailable")));
  }

  @Test
  public void isQuotaOrRateLimitError_avoidsFalsePositivesFromSubstringsAndNonQuotaJson() {
    assertFalse(policy.isQuotaOrRateLimitError(new RuntimeException("Request id 429123 failed")));
    assertFalse(policy.isQuotaOrRateLimitError(new RuntimeException("Transferred 50300 bytes")));
    assertFalse(policy.isQuotaOrRateLimitError(new RuntimeException(
        "{\"error\": {\"code\": 400, \"status\": \"INVALID_ARGUMENT\", \"message\": \"quota=0 code 429\"}}")));
    assertFalse(policy.isQuotaOrRateLimitError(new RuntimeException("Network timeout")));
  }

  @Test
  public void shouldFallback_autoModeHandlesQuota404And5xxOnly() {
    assertTrue(policy.shouldFallback(new RuntimeException("429 Too Many Requests"), true));
    assertTrue(policy.shouldFallback(new RuntimeException("503 Service Unavailable"), true));
    assertTrue(policy.shouldFallback(new RuntimeException("{\"error\": {\"code\": 404, \"status\": \"NOT_FOUND\"}}"), true));
    assertTrue(policy.shouldFallback(new RuntimeException("{\"error\": {\"code\": 500, \"status\": \"INTERNAL\"}}"), true));
    assertTrue(policy.shouldFallback(new RuntimeException("HTTP 502 Bad Gateway"), true));
    assertTrue(policy.shouldFallback(new RuntimeException("HTTP 504 Gateway Timeout"), true));

    assertFalse(policy.shouldFallback(new RuntimeException("{\"error\": {\"code\": 400, \"status\": \"INVALID_ARGUMENT\"}}"), true));
    assertFalse(policy.shouldFallback(new RuntimeException("{\"error\": {\"code\": 401, \"status\": \"UNAUTHENTICATED\"}}"), true));
    assertFalse(policy.shouldFallback(new RuntimeException("{\"error\": {\"code\": 403, \"status\": \"PERMISSION_DENIED\"}}"), true));
    assertFalse(policy.shouldFallback(new RuntimeException("Network timeout"), true));
  }

  @Test
  public void shouldFallback_explicitModeHandlesQuotaAnd404ButNot500() {
    assertTrue(policy.shouldFallback(new RuntimeException("429 Too Many Requests"), false));
    assertTrue(policy.shouldFallback(new RuntimeException("{\"error\": {\"code\": 404, \"status\": \"NOT_FOUND\"}}"), false));
    assertTrue(policy.shouldFallback(new RuntimeException("503 Service Unavailable"), false));

    assertFalse(policy.shouldFallback(new RuntimeException("{\"error\": {\"code\": 500, \"status\": \"INTERNAL\"}}"), false));
    assertFalse(policy.shouldFallback(new RuntimeException("HTTP 502 Bad Gateway"), false));
    assertFalse(policy.shouldFallback(new RuntimeException("{\"error\": {\"code\": 400, \"status\": \"INVALID_ARGUMENT\"}}"), false));
  }

  @Test
  public void shouldFallback_walksCauseChainSafely() {
    RuntimeException root = new RuntimeException("{\"error\": {\"code\": 404}}");
    RuntimeException wrapper = new RuntimeException("Outer failure", root);
    assertTrue(policy.isNotFoundError(wrapper));
    assertTrue(policy.shouldFallback(wrapper, false));

    RuntimeException a = new RuntimeException("A");
    RuntimeException b = new RuntimeException("B", a);
    a.initCause(b);
    assertFalse(policy.shouldFallback(a, true));
  }

  @Test
  public void jsonNullStatusAndMessage_areTreatedAsEmpty() {
    assertTrue(policy.isQuotaOrRateLimitError(
        new RuntimeException("{\"error\": {\"status\": null, \"message\": \"429 Too Many Requests\"}}")));
    assertTrue(policy.isNotFoundError(
        new RuntimeException("{\"error\": {\"status\": null, \"message\": \"404 not found\"}}")));
    assertTrue(policy.isServerError(
        new RuntimeException("{\"error\": {\"status\": null, \"message\": \"502 Bad Gateway\"}}")));

    Context context = RuntimeEnvironment.getApplication();
    assertNull(policy.getGeminiErrorMessage(
        "{\"error\": {\"code\": 400, \"message\": null}}", "gemini-2.5-flash", context));
  }
}
