package il.co.bensavit.beep.services.gemini;

import org.junit.Test;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class GeminiModelFallbackPolicyTest {

  @Test
  public void isQuotaOrRateLimitError_handlesPrecedingBracesInContextTags() {
    String rawMsg = "[Task {id=123}] Error: {\"error\": {\"code\": 429, \"status\": \"RESOURCE_EXHAUSTED\"}}";
    Throwable t = new RuntimeException(rawMsg);

    boolean isQuota = GeminiModelFallbackPolicy.INSTANCE.isQuotaOrRateLimitError(t);
    assertTrue("Should detect 429 quota error despite preceding curly braces in context tag", isQuota);
  }

  @Test
  public void isQuotaOrRateLimitError_handlesTrailingBracesInContextTags() {
    String rawMsg = "[Task {id=123}] Error: {\"error\": {\"code\": 429, \"status\": \"RESOURCE_EXHAUSTED\"}} [Metadata {app=beep}]";
    Throwable t = new RuntimeException(rawMsg);

    boolean isQuota = GeminiModelFallbackPolicy.INSTANCE.isQuotaOrRateLimitError(t);
    assertTrue("Should detect 429 quota error despite trailing curly braces in context tag", isQuota);
  }

  @Test
  public void isQuotaOrRateLimitError_handlesBracesInStringLiterals() {
    String rawMsg = "Error payload: {\"error\": {\"code\": 429, \"message\": \"User error: } bracket inside string\"}}";
    Throwable t = new RuntimeException(rawMsg);

    boolean isQuota = GeminiModelFallbackPolicy.INSTANCE.isQuotaOrRateLimitError(t);
    assertTrue("Should correctly parse JSON even with closing braces in string literals", isQuota);
  }

  @Test
  public void isQuotaOrRateLimitError_detectsQuotaInStructuredJsonWithoutMatchingKeywords() {
    String rawMsg = "Context payload: {\"error\": {\"code\": 429, \"status\": \"UNKNOWN_STATUS\"}}";
    Throwable t = new RuntimeException(rawMsg);

    boolean isQuota = GeminiModelFallbackPolicy.INSTANCE.isQuotaOrRateLimitError(t);
    assertTrue("Should detect 429 quota error from JSON code field", isQuota);
  }

  @Test
  public void isQuotaOrRateLimitError_detectsRateLimitInPlainMessage() {
    Throwable t = new RuntimeException("429 Too Many Requests");

    boolean isQuota = GeminiModelFallbackPolicy.INSTANCE.isQuotaOrRateLimitError(t);
    assertTrue("Should detect rate limit in plain message text", isQuota);
  }

  @Test
  public void isQuotaOrRateLimitError_returnsFalseForUnrelatedError() {
    Throwable t = new RuntimeException("Network timeout");

    boolean isQuota = GeminiModelFallbackPolicy.INSTANCE.isQuotaOrRateLimitError(t);
    assertFalse("Should return false for unrelated errors", isQuota);
  }
}
