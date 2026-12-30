package il.co.bensavit.beep.services.gemini;

import android.app.Application;
import android.content.Context;

import com.google.ai.client.generativeai.type.QuotaExceededException;
import com.google.ai.client.generativeai.type.RequestTimeoutException;
import com.google.ai.client.generativeai.type.UnknownException;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;

import java.io.EOFException;
import java.io.FileNotFoundException;
import java.io.IOException;
import java.io.InterruptedIOException;
import java.net.ConnectException;
import java.net.SocketException;
import java.net.SocketTimeoutException;
import java.net.UnknownHostException;
import java.net.UnknownServiceException;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.TimeoutException;
import java.util.function.Predicate;

import javax.net.ssl.SSLHandshakeException;

import il.co.bensavit.beep.R;
import il.co.bensavit.beep.services.gemini.GeminiModelFallbackPolicy.FallbackReason;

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

  @Test
  public void classifyFallbackReason_distinguishesQuotaBusyNotFoundAndSdkTimeout() {
    assertEquals(
        GeminiModelFallbackPolicy.FallbackReason.QUOTA_OR_RATE_LIMIT,
        policy.classifyFallbackReason(new QuotaExceededException("Quota depleted", null), true));
    assertEquals(
        GeminiModelFallbackPolicy.FallbackReason.QUOTA_OR_RATE_LIMIT,
        policy.classifyFallbackReason(new RuntimeException("429 Too Many Requests"), false));
    assertEquals(
        GeminiModelFallbackPolicy.FallbackReason.SERVER_ERROR,
        policy.classifyFallbackReason(new RuntimeException("503 Service Unavailable"), false));
    assertEquals(
        GeminiModelFallbackPolicy.FallbackReason.SERVER_ERROR,
        policy.classifyFallbackReason(new RuntimeException("{\"error\": {\"code\": 500, \"status\": \"INTERNAL\"}}"), true));
    assertEquals(
        GeminiModelFallbackPolicy.FallbackReason.MODEL_NOT_FOUND,
        policy.classifyFallbackReason(new RuntimeException("{\"error\": {\"code\": 404, \"status\": \"NOT_FOUND\"}}"), false));
    assertEquals(
        GeminiModelFallbackPolicy.FallbackReason.REQUEST_TIMEOUT,
        policy.classifyFallbackReason(new RequestTimeoutException("Timed out", null), true));
    assertEquals(
        GeminiModelFallbackPolicy.FallbackReason.NONE,
        policy.classifyFallbackReason(new RequestTimeoutException("Timed out", null), false));
  }

  @Test
  public void selectFallbackCandidates_prioritizesDistinctFamiliesHealthyFirstAndCapsLimit() {
    List<String> discovered = Arrays.asList(
        "gemini-2.5-flash",
        "gemini-2.5-flash-latest",
        "gemini-2.5-flash-preview-05-20",
        "gemini-2.5-flash-lite",
        "gemini-2.0-flash",
        "gemini-2.0-flash-001",
        "gemini-2.0-flash-lite",
        "gemini-1.5-flash"
    );

    // gemini-2.5-flash is in cooldown; distinct healthy families come first, then unblocked secondary aliases, then blocked-family aliases, then cooled-down
    List<String> selected = policy.selectFallbackCandidates(
        discovered,
        "gemini-2.5-flash"::equals,
        5
    );

    assertEquals(5, selected.size());
    assertEquals(Arrays.asList(
        "gemini-2.5-flash-lite",
        "gemini-2.0-flash",
        "gemini-2.0-flash-lite",
        "gemini-1.5-flash",
        "gemini-2.0-flash-001"
    ), selected);

    // Explicit deprioritizedFamilies also demote same-family aliases behind distinct healthy families
    List<String> afterExplicitFailure = policy.selectFallbackCandidates(
        Arrays.asList("gemini-2.5-flash-latest", "gemini-2.5-flash-lite", "gemini-2.0-flash"),
        model -> false,
        Collections.singleton("gemini-2.5-flash"),
        3
    );
    assertEquals(Arrays.asList(
        "gemini-2.5-flash-lite",
        "gemini-2.0-flash",
        "gemini-2.5-flash-latest"
    ), afterExplicitFailure);

    // Soft deprioritization: when all models are in cooldown, still returns prioritized candidates instead of empty
    List<String> allCooled = policy.selectFallbackCandidates(
        Arrays.asList("gemini-2.5-flash", "gemini-2.0-flash"),
        model -> true,
        5
    );
    assertEquals(Arrays.asList("gemini-2.5-flash", "gemini-2.0-flash"), allCooled);
  }

  @Test
  public void selectFallbackCandidates_evaluatesCooldownPredicateOncePerModel() {
    List<String> discovered = Arrays.asList(
        "gemini-2.5-flash",
        "gemini-2.5-flash-latest",
        "gemini-2.5-flash-lite",
        "gemini-2.0-flash"
    );
    Map<String, Integer> callCounts = new HashMap<>();
    Predicate<String> togglingPredicate = model -> {
      int count = callCounts.merge(model, 1, Integer::sum);
      // Flip result on a hypothetical second evaluation to catch double evaluation.
      return "gemini-2.5-flash".equals(model) ? (count == 1) : (count > 1);
    };

    List<String> selected = policy.selectFallbackCandidates(discovered, togglingPredicate, 4);

    assertEquals(Arrays.asList(
        "gemini-2.5-flash-lite",
        "gemini-2.0-flash",
        "gemini-2.5-flash-latest",
        "gemini-2.5-flash"
    ), selected);
    for (String model : discovered) {
      assertEquals("Predicate should be evaluated once for " + model, Integer.valueOf(1), callCounts.get(model));
    }
  }

  @Test
  public void selectFallbackCandidates_canonicalizesDeprioritizedFamilies() {
    List<String> discovered = Arrays.asList(
        "gemini-2.5-flash",
        "gemini-2.5-flash-lite",
        "gemini-2.0-flash",
        "gemini-1.5-flash"
    );
    Set<String> deprioritized = new HashSet<>(Arrays.asList(
        "models/gemini-2.5-flash-latest",
        "  GEMINI-2.0-FLASH-001  "
    ));

    List<String> selected = policy.selectFallbackCandidates(discovered, model -> false, deprioritized, 4);

    assertEquals(Arrays.asList(
        "gemini-2.5-flash-lite",
        "gemini-1.5-flash",
        "gemini-2.5-flash",
        "gemini-2.0-flash"
    ), selected);
  }

  @Test
  public void classifyFallbackReason_detectsWrappedSocketTimeoutAndSdkTimeoutExceptions() throws Exception {
    UnknownException wrappedSocketTimeout = new UnknownException(
        "Something unexpected happened.",
        new SocketTimeoutException("Read timed out"));
    UnknownException wrappedJdkTimeout = new UnknownException(
        "Something unexpected happened.",
        new TimeoutException("Timed out"));

    assertEquals(
        GeminiModelFallbackPolicy.FallbackReason.REQUEST_TIMEOUT,
        policy.classifyFallbackReason(wrappedSocketTimeout, true));
    assertEquals(
        GeminiModelFallbackPolicy.FallbackReason.NONE,
        policy.classifyFallbackReason(wrappedSocketTimeout, false));
    assertEquals(
        GeminiModelFallbackPolicy.FallbackReason.REQUEST_TIMEOUT,
        policy.classifyFallbackReason(wrappedJdkTimeout, true));
    assertEquals(
        GeminiModelFallbackPolicy.FallbackReason.NONE,
        policy.classifyFallbackReason(wrappedJdkTimeout, false));

    // Also verify Ktor HttpRequestTimeoutException wrapped inside UnknownException
    Class<?> ktorTimeoutClass = Class.forName("io.ktor.client.plugins.HttpRequestTimeoutException");
    Throwable ktorTimeout = (Throwable) ktorTimeoutClass
        .getConstructor(String.class, Long.class)
        .newInstance("https://generativelanguage.googleapis.com", 75_000L);
    UnknownException wrappedKtorTimeout = new UnknownException("Something unexpected happened.", ktorTimeout);
    assertEquals(
        GeminiModelFallbackPolicy.FallbackReason.REQUEST_TIMEOUT,
        policy.classifyFallbackReason(wrappedKtorTimeout, true));
    assertEquals(
        GeminiModelFallbackPolicy.FallbackReason.NONE,
        policy.classifyFallbackReason(wrappedKtorTimeout, false));

    // Also verify Ktor ConnectTimeoutException wrapped inside UnknownException
    Class<?> ktorConnectTimeoutClass = Class.forName("io.ktor.client.network.sockets.ConnectTimeoutException");
    Throwable ktorConnectTimeout = (Throwable) ktorConnectTimeoutClass
        .getConstructor(String.class, Throwable.class)
        .newInstance("Connect timeout has expired", null);
    UnknownException wrappedKtorConnectTimeout =
        new UnknownException("Something unexpected happened.", ktorConnectTimeout);
    assertEquals(
        GeminiModelFallbackPolicy.FallbackReason.REQUEST_TIMEOUT,
        policy.classifyFallbackReason(wrappedKtorConnectTimeout, true));
    assertEquals(
        GeminiModelFallbackPolicy.FallbackReason.NONE,
        policy.classifyFallbackReason(wrappedKtorConnectTimeout, false));
  }

  @Test
  public void selectFallbackCandidates_notFoundCooldownDoesNotDemoteHealthyGaSibling() {
    List<String> discovered = Arrays.asList(
        "gemini-2.5-flash",
        "gemini-2.5-flash-preview-05-20",
        "gemini-2.5-flash-lite",
        "gemini-2.0-flash"
    );

    // Retired preview alias is in 404 cooldown (model cooled, family NOT blocked)
    List<String> selected = policy.selectFallbackCandidates(
        discovered,
        "gemini-2.5-flash-preview-05-20"::equals,
        model -> false,
        Collections.emptySet(),
        4
    );

    assertEquals(Arrays.asList(
        "gemini-2.5-flash",
        "gemini-2.5-flash-lite",
        "gemini-2.0-flash",
        "gemini-2.5-flash-preview-05-20"
    ), selected);
  }

  @Test
  public void classifyFallbackReason_handlesHtmlErrorPagesWithoutCssFalsePositives() {
    String html502 = "Unexpected Response:\n<!DOCTYPE html><html><head>"
        + "<title>Error 502 (Server Error)!!1</title></head>"
        + "<body><p><b>502.</b> That's an error.</p></body></html>";
    assertEquals(
        GeminiModelFallbackPolicy.FallbackReason.SERVER_ERROR,
        policy.classifyFallbackReason(new RuntimeException(html502), true));
    assertEquals(
        GeminiModelFallbackPolicy.FallbackReason.NONE,
        policy.classifyFallbackReason(new RuntimeException(html502), false));

    String html403WithCss500 = "Unexpected Response:\n<!DOCTYPE html><html><head>"
        + "<title>Error 403 (Forbidden)!!1</title>"
        + "<style>body { font-weight: 500; margin: 503 0; z-index: 404; }</style></head>"
        + "<body><p><b>403.</b> Access denied.</p></body></html>";
    assertEquals(
        "CSS numbers like 500/503/404 inside <style> must not trigger false fallback classification",
        GeminiModelFallbackPolicy.FallbackReason.NONE,
        policy.classifyFallbackReason(new RuntimeException(html403WithCss500), true));
    Context context = RuntimeEnvironment.getApplication();
    assertNull(
        "CSS 404 inside <style> must not trigger model-retired message",
        policy.getGeminiErrorMessage(html403WithCss500, "gemini-2.5-flash", context));

    String styleScriptOnly = "<!DOCTYPE html><html><head>"
        + "<style>body{font-weight:500;z-index:404}</style>"
        + "<script>window.location='/login'</script></head><body></body></html>";
    assertEquals(
        "Style/script-only HTML must not trigger fallback from CSS tokens",
        GeminiModelFallbackPolicy.FallbackReason.NONE,
        policy.classifyFallbackReason(new RuntimeException(styleScriptOnly), true));
    assertNull(
        "Style/script-only HTML must not trigger model-retired message",
        policy.getGeminiErrorMessage(styleScriptOnly, "gemini-2.5-flash", context));
  }

  @Test
  public void classifyFallbackReason_handlesInlineHtmlFragmentsAndNestedOrScriptJson() {
    assertEquals(
        GeminiModelFallbackPolicy.FallbackReason.SERVER_ERROR,
        policy.classifyFallbackReason(
            new RuntimeException("HTTP 502 Bad Gateway: <p>Temporary error</p>"), true));
    assertEquals(
        GeminiModelFallbackPolicy.FallbackReason.MODEL_NOT_FOUND,
        policy.classifyFallbackReason(
            new RuntimeException("404 Not Found<div>Model retired</div>"), true));

    String nestedBeforeError = "{\"meta\": {\"id\": 1}, \"error\": {\"code\": 429, \"status\": \"RESOURCE_EXHAUSTED\"}}";
    assertEquals(
        GeminiModelFallbackPolicy.FallbackReason.QUOTA_OR_RATE_LIMIT,
        policy.classifyFallbackReason(new RuntimeException(nestedBeforeError), true));

    String proseWithError = "Failed to decode \"error\": {\"error\": {\"code\": 503, \"status\": \"UNAVAILABLE\"}}";
    assertEquals(
        GeminiModelFallbackPolicy.FallbackReason.SERVER_ERROR,
        policy.classifyFallbackReason(new RuntimeException(proseWithError), true));

    String html502WithScriptJson = "Unexpected Response:\n<!DOCTYPE html><html><head>"
        + "<script>var cfg = {\"error\": {\"code\": 400, \"status\": \"INVALID_ARGUMENT\"}};</script>"
        + "<title>Error 502 (Bad Gateway)</title></head>"
        + "<body><p>Temporary backend failure</p></body></html>";
    assertEquals(
        GeminiModelFallbackPolicy.FallbackReason.SERVER_ERROR,
        policy.classifyFallbackReason(new RuntimeException(html502WithScriptJson), true));
    String fragment502WithScriptJson = "<div><script>var cfg = {\"error\": {\"code\": 400, "
        + "\"status\": \"INVALID_ARGUMENT\"}};</script><p>502 Bad Gateway</p></div>";
    assertEquals(
        GeminiModelFallbackPolicy.FallbackReason.SERVER_ERROR,
        policy.classifyFallbackReason(new RuntimeException(fragment502WithScriptJson), true));

    String styleOnly403 = "<style>body{font-weight:500}</style>403 Forbidden";
    assertEquals(
        GeminiModelFallbackPolicy.FallbackReason.NONE,
        policy.classifyFallbackReason(new RuntimeException(styleOnly403), true));

    String scriptOnly502 = "<script>var cfg={\"error\":{\"code\":400}};</script>502 Bad Gateway";
    assertEquals(
        GeminiModelFallbackPolicy.FallbackReason.SERVER_ERROR,
        policy.classifyFallbackReason(new RuntimeException(scriptOnly502), true));

    assertEquals(
        GeminiModelFallbackPolicy.FallbackReason.MODEL_NOT_FOUND,
        policy.classifyFallbackReason(
            new RuntimeException("{\"error\": {\"status\": \"  NOT_FOUND  \", \"message\": \"Model not found\"}}"),
            true));
    assertEquals(
        GeminiModelFallbackPolicy.FallbackReason.QUOTA_OR_RATE_LIMIT,
        policy.classifyFallbackReason(
            new RuntimeException("{\"error\": {\"status\": \"  RESOURCE_EXHAUSTED  \"}}"),
            true));
    assertEquals(
        GeminiModelFallbackPolicy.FallbackReason.SERVER_ERROR,
        policy.classifyFallbackReason(
            new RuntimeException("{\"error\": {\"status\": \"  UNAVAILABLE  \"}}"),
            false));
    assertEquals(
        GeminiModelFallbackPolicy.FallbackReason.SERVER_ERROR,
        policy.classifyFallbackReason(
            new RuntimeException("{\"error\": {\"status\": \"  INTERNAL  \"}}"),
            true));
    assertEquals(
        GeminiModelFallbackPolicy.FallbackReason.QUOTA_OR_RATE_LIMIT,
        policy.classifyFallbackReason(
            new RuntimeException("{\"error\": {\"status\": \"   \", \"message\": \"429 Too Many Requests\"}}"),
            true));
  }

  @Test
  public void getGeminiErrorMessage_sanitizesHtmlAndIgnoresBlankJsonMessages() {
    Context context = RuntimeEnvironment.getApplication();
    String jsonWithHtmlMessage = "{\"error\": {\"code\": 502, "
        + "\"message\": \"<html><head><title>502</title><style>body{color:red}</style></head>"
        + "<body><p>Bad Gateway</p></body></html>\"}}";

    String formatted = policy.getGeminiErrorMessage(jsonWithHtmlMessage, "gemini-2.5-flash", context);
    assertTrue("Should include status code and sanitized HTML summary: " + formatted,
        formatted != null && formatted.contains("502") && formatted.contains("Bad Gateway"));
    assertFalse("Must not leak raw HTML tags: " + formatted, formatted.contains("<html>"));
    assertFalse("Must not leak CSS rules: " + formatted, formatted.contains("color:red"));

    assertNull(
        "Whitespace-only JSON error message should return null",
        policy.getGeminiErrorMessage("{\"error\": {\"code\": 400, \"message\": \"   \\n\\t  \"}}",
            "gemini-2.5-flash", context));

    assertNull(
        "Non-404 JSON error with blank message and 404 in another field must not fall through to 404 retired message",
        policy.getGeminiErrorMessage(
            "{\"error\": {\"code\": 400, \"status\": \"INVALID_ARGUMENT\", \"message\": \"   \", "
                + "\"details\": [{\"id\": 404}]}}",
            "gemini-2.5-flash",
            context));

    assertNull(
        "Non-404 JSON error with style-only HTML message and 404 in another field must return null",
        policy.getGeminiErrorMessage(
            "{\"error\": {\"code\": 403, \"message\": \"<html><style>body{color:red}</style><body></body></html>\", "
                + "\"requestId\": \"404\"}}",
            "gemini-2.5-flash",
            context));

    assertEquals(
        context.getString(R.string.error_gemini_model_not_found, "gemini-2.5-flash"),
        policy.getGeminiErrorMessage(
            "{\"error\": {\"status\": \"NOT_FOUND\", \"message\": \"Model not found\"}}",
            "gemini-2.5-flash",
            context));

    assertEquals(
        context.getString(R.string.error_gemini_model_not_found, "gemini-2.5-flash"),
        policy.getGeminiErrorMessage(
            "{\"error\": {\"status\": \"  NOT_FOUND  \", \"message\": \"Model not found\"}}",
            "gemini-2.5-flash",
            context));

    assertNull(
        "JSON error omitting code must not format Gemini Error (0)",
        policy.getGeminiErrorMessage(
            "{\"error\": {\"status\": \"INVALID_ARGUMENT\", \"message\": \"Invalid audio format\"}}",
            "gemini-2.5-flash",
            context));

    assertEquals(
        context.getString(R.string.error_gemini_model_not_found, "gemini-2.5-flash"),
        policy.getGeminiErrorMessage(
            "Model gemini-2.5-flash not found",
            "gemini-2.5-flash",
            context));
  }

  @Test
  public void classifyFallbackReason_andGetGeminiErrorMessage_ignoreGenericLocalNotFoundErrors() {
    Context context = RuntimeEnvironment.getApplication();

    assertEquals(
        FallbackReason.NONE,
        policy.classifyFallbackReason(new FileNotFoundException("File not found: /tmp/audio.wav"), true));
    assertEquals(
        FallbackReason.NONE,
        policy.classifyFallbackReason(new RuntimeException("API key not found"), true));
    assertEquals(
        FallbackReason.NONE,
        policy.classifyFallbackReason(new RuntimeException("API key is missing"), true));
    assertEquals(
        FallbackReason.NONE,
        policy.classifyFallbackReason(new RuntimeException("API key is not found"), true));
    assertEquals(
        FallbackReason.NONE,
        policy.classifyFallbackReason(new RuntimeException("No API key found"), true));
    assertEquals(
        FallbackReason.NONE,
        policy.classifyFallbackReason(new RuntimeException("API key required"), true));
    assertEquals(
        FallbackReason.NONE,
        policy.classifyFallbackReason(new RuntimeException("API key not set"), true));
    assertEquals(
        FallbackReason.NONE,
        policy.classifyFallbackReason(new RuntimeException("Failed to load local model: file not found at /tmp/audio.wav"), true));
    assertEquals(
        FallbackReason.NONE,
        policy.classifyFallbackReason(new RuntimeException("Model manager: API key not found"), true));
    assertEquals(
        FallbackReason.NONE,
        policy.classifyFallbackReason(new RuntimeException("Local model path not found"), true));
    assertEquals(
        FallbackReason.NONE,
        policy.classifyFallbackReason(new RuntimeException("API_KEY_NOT_FOUND"), true));
    assertEquals(
        FallbackReason.NONE,
        policy.classifyFallbackReason(new RuntimeException("file_not_found"), true));
    assertEquals(
        FallbackReason.NONE,
        policy.classifyFallbackReason(new RuntimeException("path_not_found"), true));
    assertEquals(
        FallbackReason.NONE,
        policy.classifyFallbackReason(new RuntimeException("{\"error\": {\"code\": 404, \"message\": \"API_KEY_NOT_FOUND\"}}"), true));
    assertEquals(
        FallbackReason.NONE,
        policy.classifyFallbackReason(new RuntimeException("{\"error\": {\"code\": 404, \"message\": \"File not found: model asset\"}}"), true));

    assertNull(policy.getGeminiErrorMessage("File not found: /tmp/audio.wav", "gemini-2.5-flash", context));
    assertNull(policy.getGeminiErrorMessage("API key not found", "gemini-2.5-flash", context));
    assertNull(policy.getGeminiErrorMessage("API key is missing", "gemini-2.5-flash", context));
    assertNull(policy.getGeminiErrorMessage("API key is not found", "gemini-2.5-flash", context));
    assertNull(policy.getGeminiErrorMessage("No API key found", "gemini-2.5-flash", context));
    assertNull(policy.getGeminiErrorMessage("Failed to load local model: file not found at /tmp/audio.wav", "gemini-2.5-flash", context));
    assertNull(policy.getGeminiErrorMessage("Model manager: API key not found", "gemini-2.5-flash", context));
    assertNull(policy.getGeminiErrorMessage("Local model path not found", "gemini-2.5-flash", context));
    assertNull(policy.getGeminiErrorMessage("API_KEY_NOT_FOUND", "gemini-2.5-flash", context));
    assertNull(policy.getGeminiErrorMessage("file_not_found", "gemini-2.5-flash", context));
    assertNull(policy.getGeminiErrorMessage("{\"error\": {\"code\": 404, \"message\": \"File not found: model asset\"}}", "gemini-2.5-flash", context));
    assertNull(policy.getGeminiErrorMessage("{\"error\": {\"code\": 404, \"message\": \"API_KEY_NOT_FOUND\"}}", "gemini-2.5-flash", context));

    // Verify non-404 API key JSON errors are formatted normally via error_gemini_response_code
    assertEquals(
        context.getString(R.string.error_gemini_response_code, 400, "Invalid API key provided"),
        policy.getGeminiErrorMessage("{\"error\": {\"code\": 400, \"message\": \"Invalid API key provided\"}}", "gemini-2.5-flash", context));
    assertEquals(
        context.getString(R.string.error_gemini_response_code, 400, "API key required"),
        policy.getGeminiErrorMessage("{\"error\": {\"code\": 400, \"message\": \"API key required\"}}", "gemini-2.5-flash", context));
    assertEquals(
        context.getString(R.string.error_gemini_response_code, 403, "API key is missing"),
        policy.getGeminiErrorMessage("{\"error\": {\"code\": 403, \"message\": \"API key is missing\"}}", "gemini-2.5-flash", context));
  }

  @Test
  public void classifyFallbackReason_andGetGeminiErrorMessage_preservePrefixHttpStatusBeforeHtml() {
    Context context = RuntimeEnvironment.getApplication();

    assertEquals(
        FallbackReason.SERVER_ERROR,
        policy.classifyFallbackReason(
            new RuntimeException("HTTP 502: <html><body><p>Temporary error</p></body></html>"),
            true));
    assertEquals(
        FallbackReason.QUOTA_OR_RATE_LIMIT,
        policy.classifyFallbackReason(
            new RuntimeException("HTTP 429: <html><body><p>Try later</p></body></html>"),
            false));
    assertEquals(
        FallbackReason.MODEL_NOT_FOUND,
        policy.classifyFallbackReason(
            new RuntimeException("HTTP 404: <html><body><p>Missing</p></body></html>"),
            false));
    assertEquals(
        FallbackReason.SERVER_ERROR,
        policy.classifyFallbackReason(
            new RuntimeException("Unexpected Response (503): <html><body><p>Retry</p></body></html>"),
            false));
    assertEquals(
        FallbackReason.SERVER_ERROR,
        policy.classifyFallbackReason(
            new RuntimeException(
                "Unexpected Response (503): <html><body><p>Request 50312 failed</p></body></html>"),
            false));
    assertEquals(
        FallbackReason.QUOTA_OR_RATE_LIMIT,
        policy.classifyFallbackReason(
            new RuntimeException(
                "Unexpected Response (429): <html><body><p>Retry 4290ms</p></body></html>"),
            false));
    assertEquals(
        context.getString(R.string.error_gemini_model_not_found, "gemini-2.5-flash"),
        policy.getGeminiErrorMessage(
            "HTTP 404: <html><body><p>Missing</p></body></html>",
            "gemini-2.5-flash",
            context));

    // CSS-only numbers inside <style> with a non-retryable HTTP prefix must remain NONE
    assertEquals(
        FallbackReason.NONE,
        policy.classifyFallbackReason(
            new RuntimeException(
                "HTTP 403: <html><head><style>body{font-weight:500;z-index:404}</style></head>"
                    + "<body><p>Forbidden</p></body></html>"),
            true));
  }

  @Test
  public void selectFallbackCandidates_ranksUnblockedSecondaryAliasesAheadOfBlockedFamilyAliases() {
    List<String> discovered = Arrays.asList(
        "gemini-2.5-flash",
        "gemini-2.5-flash-latest",
        "gemini-2.5-flash-preview-05-20",
        "gemini-2.0-flash",
        "gemini-2.0-flash-001"
    );

    List<String> selected = policy.selectFallbackCandidates(
        discovered,
        "gemini-2.5-flash"::equals,
        5
    );

    assertEquals(Arrays.asList(
        "gemini-2.0-flash",
        "gemini-2.0-flash-001",
        "gemini-2.5-flash-preview-05-20",
        "gemini-2.5-flash-latest",
        "gemini-2.5-flash"
    ), selected);
  }

  @Test
  public void selectFallbackCandidates_preservesFamilyDiversityAcrossMultipleBlockedFamilies() {
    List<String> discovered = Arrays.asList(
        "gemini-2.5-flash",
        "gemini-2.5-flash-preview-05-20",
        "gemini-2.5-flash-latest",
        "gemini-2.0-flash",
        "gemini-2.0-flash-001",
        "gemini-2.0-flash-latest"
    );
    Set<String> cooled = new HashSet<>(Arrays.asList("gemini-2.5-flash", "gemini-2.0-flash"));

    List<String> selected = policy.selectFallbackCandidates(
        discovered,
        cooled::contains,
        6
    );

    assertEquals(Arrays.asList(
        "gemini-2.5-flash-preview-05-20",
        "gemini-2.0-flash-001",
        "gemini-2.5-flash-latest",
        "gemini-2.0-flash-latest",
        "gemini-2.5-flash",
        "gemini-2.0-flash"
    ), selected);
  }

  @Test
  public void classifyFallbackReason_doesNotMisclassifyTransportTcpIpErrorsAsHttpStatusErrors() {
    // IPv6 address containing :404:, :429:, or :503: must never trigger HTTP status classification
    UnknownException ipv6404 = new UnknownException(
        "Something unexpected happened.",
        new ConnectException("Failed to connect to generativelanguage.googleapis.com/2607:f8b0:404:80b::200a:443"));
    assertEquals(FallbackReason.NONE, policy.classifyFallbackReason(ipv6404, true));
    assertFalse(policy.isNotFoundError(ipv6404));

    UnknownException ipv6429 = new UnknownException(
        "Something unexpected happened.",
        new ConnectException("Failed to connect to generativelanguage.googleapis.com/2607:f8b0:429:80b::200a:443"));
    assertEquals(FallbackReason.NONE, policy.classifyFallbackReason(ipv6429, true));
    assertFalse(policy.isQuotaOrRateLimitError(ipv6429));

    UnknownException ipv6503 = new UnknownException(
        "Something unexpected happened.",
        new ConnectException("Failed to connect to generativelanguage.googleapis.com/2607:f8b0:503:80b::200a:443"));
    assertEquals(FallbackReason.NONE, policy.classifyFallbackReason(ipv6503, true));
    assertFalse(policy.isServerError(ipv6503));

    // EOFException with Okio "\n not found" mentioning request URL "/models/..." must not be HTTP 404
    UnknownException eofWithModelsUrl = new UnknownException(
        "Something unexpected happened.",
        new EOFException("\\n not found while reading https://generativelanguage.googleapis.com/v1beta/models/gemini-2.5-flash:generateContent"));
    assertEquals(FallbackReason.NONE, policy.classifyFallbackReason(eofWithModelsUrl, true));
    assertFalse(policy.isNotFoundError(eofWithModelsUrl));

    // Network/DNS/TLS transport errors containing "unavailable" must not be classified as HTTP 503
    UnknownException networkUnavailable = new UnknownException(
        "Something unexpected happened.",
        new SocketException("Network is unavailable"));
    assertEquals(FallbackReason.NONE, policy.classifyFallbackReason(networkUnavailable, true));

    UnknownException dnsUnavailable = new UnknownException(
        "Something unexpected happened.",
        new UnknownHostException("Name service unavailable"));
    assertEquals(FallbackReason.NONE, policy.classifyFallbackReason(dnsUnavailable, true));

    UnknownException tlsFailure = new UnknownException(
        "Something unexpected happened.",
        new SSLHandshakeException("Handshake failed on 2607:f8b0:502::1"));
    assertEquals(FallbackReason.NONE, policy.classifyFallbackReason(tlsFailure, true));

    // Wrapped transport exceptions (IOException/RuntimeException(cause)) copy cause.toString() into detailMessage
    IOException wrappedConnect404 = new IOException(
        new ConnectException("Failed to connect to generativelanguage.googleapis.com/2607:f8b0:404:80b::200a:443"));
    assertEquals(FallbackReason.NONE, policy.classifyFallbackReason(wrappedConnect404, true));
    assertFalse(policy.isNotFoundError(wrappedConnect404));

    RuntimeException wrappedEof = new RuntimeException(
        new EOFException("\\n not found while reading https://generativelanguage.googleapis.com/v1beta/models/gemini-2.5-flash:generateContent"));
    assertEquals(FallbackReason.NONE, policy.classifyFallbackReason(wrappedEof, true));
    assertFalse(policy.isNotFoundError(wrappedEof));

    IOException wrappedSocketUnavailable = new IOException(new SocketException("Network is unavailable"));
    assertEquals(FallbackReason.NONE, policy.classifyFallbackReason(wrappedSocketUnavailable, true));

    UnknownServiceException cleartextPolicy = new UnknownServiceException(
        "CLEARTEXT communication to 2607:f8b0:404::1 not permitted");
    assertEquals(FallbackReason.NONE, policy.classifyFallbackReason(cleartextPolicy, true));

    // Plain OkHttp IOException mentioning IPv6 :404:/:429:/:503: must not match HTTP status regexes
    IOException plainOkHttpIpv6 = new IOException(
        "unexpected end of stream on Connection{generativelanguage.googleapis.com:443, hostAddress=2607:f8b0:404:80b::200a:443}");
    assertEquals(FallbackReason.NONE, policy.classifyFallbackReason(plainOkHttpIpv6, true));
    assertFalse(policy.isNotFoundError(plainOkHttpIpv6));
    assertNull(policy.getGeminiErrorMessage(plainOkHttpIpv6.getMessage(), "gemini-2.5-flash",
        RuntimeEnvironment.getApplication()));

    // Valid HTTP status errors with colon after code still classify properly
    assertEquals(FallbackReason.MODEL_NOT_FOUND,
        policy.classifyFallbackReason(new RuntimeException("HTTP 404: Model not found"), true));
    assertEquals(FallbackReason.QUOTA_OR_RATE_LIMIT,
        policy.classifyFallbackReason(new RuntimeException("HTTP 429: Quota exceeded"), true));
    assertEquals(FallbackReason.SERVER_ERROR,
        policy.classifyFallbackReason(new RuntimeException("HTTP 503: Service Unavailable"), false));

    // Leading-hextet IPv6 addresses (404:f8b0::1, 404::1, 429:f8b0::1, 503:f8b0::1) must not trigger HTTP codes
    IOException leadingIpv6404 = new IOException("Failed to reach 404:f8b0::1 on port 443");
    assertEquals(FallbackReason.NONE, policy.classifyFallbackReason(leadingIpv6404, true));
    assertFalse(policy.isNotFoundError(leadingIpv6404));
    assertNull(policy.getGeminiErrorMessage(leadingIpv6404.getMessage(), "gemini-2.5-flash",
        RuntimeEnvironment.getApplication()));

    IOException compressedIpv6404 = new IOException("Failed to reach 404::1 on port 443");
    assertEquals(FallbackReason.NONE, policy.classifyFallbackReason(compressedIpv6404, true));
    assertFalse(policy.isNotFoundError(compressedIpv6404));

    assertEquals(FallbackReason.NONE,
        policy.classifyFallbackReason(new IOException("Failed to reach 429:f8b0::1"), true));
    assertEquals(FallbackReason.NONE,
        policy.classifyFallbackReason(new IOException("Failed to reach 503:f8b0::1"), true));
    assertEquals(FallbackReason.NONE,
        policy.classifyFallbackReason(new IOException("Failed to reach 404:f8b0:4004:c07:0:0:0:5f"), true));
    assertEquals(FallbackReason.NONE,
        policy.classifyFallbackReason(new IOException("Failed to reach 404:: on port 443"), true));
    assertEquals(FallbackReason.NONE,
        policy.classifyFallbackReason(new IOException("Failed to reach 404:0:0:0:0:ffff:192.0.2.1"), true));
    assertEquals(FallbackReason.NONE,
        policy.classifyFallbackReason(
            new RuntimeException("Failed to reach 404::1: <html><body><p>Connection refused</p></body></html>"),
            true));
    assertEquals(FallbackReason.MODEL_NOT_FOUND,
        policy.classifyFallbackReason(
            new RuntimeException("Unexpected Response (404): <html><body><p>Failed to reach 404::1</p></body></html>"),
            true));

    // Compact colon-delimited HTTP errors with 0-4 and 5+ hex/numeric IDs must still classify properly
    assertEquals(FallbackReason.MODEL_NOT_FOUND,
        policy.classifyFallbackReason(new RuntimeException("HTTP 404:123456:Model not found"), true));
    assertEquals(FallbackReason.SERVER_ERROR,
        policy.classifyFallbackReason(new RuntimeException("HTTP 500:deadbeef:Internal error"), true));
    assertEquals(FallbackReason.QUOTA_OR_RATE_LIMIT,
        policy.classifyFallbackReason(new RuntimeException("HTTP 429:12345:Quota exceeded"), true));
    assertEquals(FallbackReason.SERVER_ERROR,
        policy.classifyFallbackReason(new RuntimeException("HTTP 502:bad:gateway"), true));
    assertEquals(FallbackReason.MODEL_NOT_FOUND,
        policy.classifyFallbackReason(new RuntimeException("HTTP 404:1234:Model missing"), true));
    assertEquals(FallbackReason.SERVER_ERROR,
        policy.classifyFallbackReason(new RuntimeException("HTTP 500:cafe:Backend crash"), true));
    assertEquals(FallbackReason.SERVER_ERROR,
        policy.classifyFallbackReason(new RuntimeException("HTTP 500::Backend crash"), true));
    assertEquals(FallbackReason.QUOTA_OR_RATE_LIMIT,
        policy.classifyFallbackReason(new RuntimeException("HTTP 429:0001:Slow down"), true));
    assertEquals(FallbackReason.SERVER_ERROR,
        policy.classifyFallbackReason(new RuntimeException("HTTP 502:1234:Bad upstream"), true));
    assertEquals(FallbackReason.MODEL_NOT_FOUND,
        policy.classifyFallbackReason(new RuntimeException("HTTP 404:1234:A model failed"), true));
    assertEquals(FallbackReason.QUOTA_OR_RATE_LIMIT,
        policy.classifyFallbackReason(new RuntimeException("HTTP 429:0001:Add billing"), true));
    assertEquals(FallbackReason.MODEL_NOT_FOUND,
        policy.classifyFallbackReason(new RuntimeException("HTTP 404::12345:Missing"), true));
    assertEquals(FallbackReason.SERVER_ERROR,
        policy.classifyFallbackReason(new RuntimeException("HTTP 500::_internal"), true));
    assertEquals(FallbackReason.MODEL_NOT_FOUND,
        policy.classifyFallbackReason(new RuntimeException("HTTP 404:1234::12345:Missing"), true));
    assertEquals(FallbackReason.SERVER_ERROR,
        policy.classifyFallbackReason(new RuntimeException("HTTP 500:cafe::Backend crash"), true));
    assertEquals(FallbackReason.MODEL_NOT_FOUND,
        policy.classifyFallbackReason(new RuntimeException("HTTP 404:1234:0001:Model missing"), true));
  }

  @Test
  public void classifyFallbackReason_handlesOkHttpRouteExceptionAndSuppressedTimeout() throws Exception {
    Class<?> routeExceptionClass = Class.forName("okhttp3.internal.connection.RouteException");
    ConnectException ipv6Connect = new ConnectException(
        "Failed to connect to generativelanguage.googleapis.com/2607:f8b0:404:80b::200a:443");
    Throwable routeException = (Throwable) routeExceptionClass
        .getConstructor(IOException.class)
        .newInstance(ipv6Connect);

    assertTrue(policy.isTransportNetworkException(routeException));
    assertEquals(FallbackReason.NONE, policy.classifyFallbackReason(routeException, true));
    assertFalse(policy.isNotFoundError(routeException));

    ConnectException connectWithTimeout = new ConnectException("Failed to connect to /2607:f8b0:4004::5f:443");
    connectWithTimeout.addSuppressed(new SocketTimeoutException("connect timed out"));
    Throwable timedOutRoute = (Throwable) routeExceptionClass
        .getConstructor(IOException.class)
        .newInstance(connectWithTimeout);

    assertTrue(policy.isTransportNetworkException(timedOutRoute));
    assertTrue(policy.isRequestTimeoutError(timedOutRoute));
    assertEquals(FallbackReason.REQUEST_TIMEOUT, policy.classifyFallbackReason(timedOutRoute, true));
    assertEquals(FallbackReason.NONE, policy.classifyFallbackReason(timedOutRoute, false));
  }

  @Test
  public void isRequestTimeoutError_detectsSuppressedSocketTimeoutAndInterruptedIoTimeout() {
    ConnectException ipv6Connect = new ConnectException("Failed to connect to /2607:f8b0:4004::5f:443");
    ipv6Connect.addSuppressed(new SocketTimeoutException("failed to connect to /142.250.74.106:443 after 10000ms"));
    UnknownException wrappedMultiRoute = new UnknownException("Something unexpected happened.", ipv6Connect);

    assertTrue(policy.isRequestTimeoutError(wrappedMultiRoute));
    assertEquals(FallbackReason.REQUEST_TIMEOUT, policy.classifyFallbackReason(wrappedMultiRoute, true));
    assertEquals(FallbackReason.NONE, policy.classifyFallbackReason(wrappedMultiRoute, false));

    UnknownException okhttpAsyncTimeout = new UnknownException(
        "Something unexpected happened.",
        new InterruptedIOException("timeout"));
    assertTrue(policy.isRequestTimeoutError(okhttpAsyncTimeout));
    assertEquals(FallbackReason.REQUEST_TIMEOUT, policy.classifyFallbackReason(okhttpAsyncTimeout, true));

    UnknownException okioDeadlineReached = new UnknownException(
        "Something unexpected happened.",
        new InterruptedIOException("deadline reached"));
    assertTrue(policy.isRequestTimeoutError(okioDeadlineReached));
    assertEquals(FallbackReason.REQUEST_TIMEOUT, policy.classifyFallbackReason(okioDeadlineReached, true));

    UnknownException timedOutIo = new UnknownException(
        "Something unexpected happened.",
        new InterruptedIOException("request timed out"));
    assertTrue(policy.isRequestTimeoutError(timedOutIo));
    assertEquals(FallbackReason.REQUEST_TIMEOUT, policy.classifyFallbackReason(timedOutIo, true));

    UnknownException nonTimeoutInterruptedIo = new UnknownException(
        "Something unexpected happened.",
        new InterruptedIOException("thread interrupted"));
    assertFalse(policy.isRequestTimeoutError(nonTimeoutInterruptedIo));
    assertEquals(FallbackReason.NONE, policy.classifyFallbackReason(nonTimeoutInterruptedIo, true));
  }
}
