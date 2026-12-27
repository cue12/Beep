package il.co.bensavit.beep.services.gemini;

import org.junit.Test;

import java.util.concurrent.atomic.AtomicLong;

import il.co.bensavit.beep.services.gemini.GeminiModelFallbackPolicy.FallbackReason;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class GeminiModelCooldownTrackerTest {

  @Test
  public void recordFailure_appliesReasonSpecificTtlsAndExpiresCleanly() {
    AtomicLong clock = new AtomicLong(1_000L);
    GeminiModelCooldownTracker tracker = new GeminiModelCooldownTracker(clock::get);

    tracker.recordFailure("key-1", "models/gemini-2.5-flash", FallbackReason.QUOTA_OR_RATE_LIMIT);
    tracker.recordFailure("key-1", "gemini-2.0-flash", FallbackReason.SERVER_ERROR);
    tracker.recordFailure("key-1", "gemini-1.5-flash", FallbackReason.REQUEST_TIMEOUT);
    tracker.recordFailure("key-1", "gemini-retired-flash", FallbackReason.MODEL_NOT_FOUND);

    assertTrue(tracker.isInCooldown("key-1", "gemini-2.5-flash"));
    assertTrue(tracker.isInCooldown("key-1", "GEMINI-2.5-FLASH"));
    assertTrue(tracker.isInCooldown("key-1", "gemini-2.0-flash"));
    assertTrue(tracker.isInCooldown("key-1", "gemini-1.5-flash"));
    assertTrue(tracker.isInCooldown("key-1", "gemini-retired-flash"));

    // After 1 minute: transient server error & timeout expire; quota & 404 remain active
    clock.addAndGet(GeminiModelCooldownTracker.COOLDOWN_TRANSIENT_MS);
    assertFalse(tracker.isInCooldown("key-1", "gemini-2.0-flash"));
    assertFalse(tracker.isInCooldown("key-1", "gemini-1.5-flash"));
    assertTrue(tracker.isInCooldown("key-1", "gemini-2.5-flash"));
    assertTrue(tracker.isInCooldown("key-1", "gemini-retired-flash"));

    // After 2 minutes total: quota expires; 404 remains active
    clock.set(1_000L + GeminiModelCooldownTracker.COOLDOWN_QUOTA_MS);
    assertFalse(tracker.isInCooldown("key-1", "gemini-2.5-flash"));
    assertTrue(tracker.isInCooldown("key-1", "gemini-retired-flash"));

    // After 30 minutes total: 404 expires
    clock.set(1_000L + GeminiModelCooldownTracker.COOLDOWN_NOT_FOUND_MS);
    assertFalse(tracker.isInCooldown("key-1", "gemini-retired-flash"));
  }

  @Test
  public void recordSuccessAndApiKeyIsolation_clearOnlyMatchingEntries() {
    AtomicLong clock = new AtomicLong(10_000L);
    GeminiModelCooldownTracker tracker = new GeminiModelCooldownTracker(clock::get);

    tracker.recordFailure("key-a", "gemini-2.5-flash", FallbackReason.QUOTA_OR_RATE_LIMIT);
    tracker.recordFailure("key-b", "gemini-2.5-flash", FallbackReason.QUOTA_OR_RATE_LIMIT);

    assertTrue(tracker.isInCooldown("key-a", "gemini-2.5-flash"));
    assertTrue(tracker.isInCooldown("key-b", "gemini-2.5-flash"));
    assertFalse(tracker.isInCooldown("key-c", "gemini-2.5-flash"));

    tracker.recordSuccess("key-a", "models/gemini-2.5-flash");
    assertFalse(tracker.isInCooldown("key-a", "gemini-2.5-flash"));
    assertTrue(tracker.isInCooldown("key-b", "gemini-2.5-flash"));

    tracker.clearForApiKey("key-b");
    assertFalse(tracker.isInCooldown("key-b", "gemini-2.5-flash"));
  }

  @Test
  public void ignoresNullEmptyAndNoneReason() {
    GeminiModelCooldownTracker tracker = new GeminiModelCooldownTracker(() -> 5_000L);
    tracker.recordFailure("key-a", "gemini-2.5-flash", FallbackReason.NONE);
    tracker.recordFailure("key-a", "gemini-2.5-flash", null);
    tracker.recordFailure(null, "gemini-2.5-flash", FallbackReason.QUOTA_OR_RATE_LIMIT);
    tracker.recordFailure("   ", "gemini-2.5-flash", FallbackReason.QUOTA_OR_RATE_LIMIT);
    tracker.recordFailure("key-a", "  ", FallbackReason.QUOTA_OR_RATE_LIMIT);

    assertFalse(tracker.isInCooldown("key-a", "gemini-2.5-flash"));
    assertFalse(tracker.isInCooldown(null, "gemini-2.5-flash"));
    assertFalse(tracker.isInCooldown("key-a", null));
  }

  @Test
  public void defaultClock_tracksAndClearsCooldownInPureJvm() {
    GeminiModelCooldownTracker tracker = new GeminiModelCooldownTracker(null);
    tracker.recordFailure("key-default", "gemini-2.5-flash", FallbackReason.QUOTA_OR_RATE_LIMIT);
    assertTrue(tracker.isInCooldown("key-default", "gemini-2.5-flash"));
    assertTrue(tracker.isFamilyCooldownActive("key-default", "gemini-2.5-flash"));

    tracker.recordSuccess("key-default", "gemini-2.5-flash");
    assertFalse(tracker.isInCooldown("key-default", "gemini-2.5-flash"));
    assertFalse(tracker.isFamilyCooldownActive("key-default", "gemini-2.5-flash"));
  }

  @Test
  public void isFamilyCooldownActive_excludesNotFoundAndPreservesShorterQuotaFamilyTtl() {
    AtomicLong clock = new AtomicLong(1_000L);
    GeminiModelCooldownTracker tracker = new GeminiModelCooldownTracker(clock::get);

    tracker.recordFailure("key-1", "gemini-2.5-flash-preview-05-20", FallbackReason.MODEL_NOT_FOUND);
    assertTrue(tracker.isInCooldown("key-1", "gemini-2.5-flash-preview-05-20"));
    assertFalse("404 cooldown must not block healthy siblings in the same family",
        tracker.isFamilyCooldownActive("key-1", "gemini-2.5-flash-preview-05-20"));

    // Quota failure followed by 404 keeps family block only for the 2-minute quota TTL
    tracker.recordFailure("key-1", "gemini-2.5-flash", FallbackReason.QUOTA_OR_RATE_LIMIT);
    tracker.recordFailure("key-1", "gemini-2.5-flash", FallbackReason.MODEL_NOT_FOUND);
    assertTrue(tracker.isInCooldown("key-1", "gemini-2.5-flash"));
    assertTrue(tracker.isFamilyCooldownActive("key-1", "gemini-2.5-flash"));

    clock.set(1_000L + GeminiModelCooldownTracker.COOLDOWN_QUOTA_MS);
    assertTrue("404 model cooldown should remain active for 30 minutes",
        tracker.isInCooldown("key-1", "gemini-2.5-flash"));
    assertFalse("Family block should expire once the 2-minute quota TTL elapses",
        tracker.isFamilyCooldownActive("key-1", "gemini-2.5-flash"));
  }
}
