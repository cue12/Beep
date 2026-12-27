package il.co.bensavit.beep.services.gemini;

import java.util.Locale;
import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.LongSupplier;

import il.co.bensavit.beep.utils.MonotonicClock;

/**
 * Thread-safe in-memory cooldown registry that temporarily deprioritizes Gemini models
 * after retryable failures (429 quota, 503/5xx/timeout, 404) so consecutive auto-mode
 * transcriptions immediately favor healthy candidates instead of repeatedly stalling on
 * known-exhausted models.
 *
 * <p><b>Architecture Metadata:</b></p>
 * <ul>
 *   <li><b>Threading Model:</b> Multiple Threads / Thread-Safe - Backed by ConcurrentHashMap</li>
 *   <li><b>Singleton / Scope:</b> Singleton (Static Instance `GeminiModelCooldownTracker.INSTANCE`)</li>
 *   <li><b>Architectural Role:</b> Domain Service / In-Memory Model Health &amp; Cooldown Registry</li>
 *   <li><b>Statefulness:</b> Stateful (Holds transient per-API-key model cooldown deadlines)</li>
 * </ul>
 */
public class GeminiModelCooldownTracker {

  public static final GeminiModelCooldownTracker INSTANCE = new GeminiModelCooldownTracker();

  static final long COOLDOWN_QUOTA_MS = 2 * 60 * 1000L;
  static final long COOLDOWN_TRANSIENT_MS = 60 * 1000L;
  static final long COOLDOWN_NOT_FOUND_MS = GeminiApiClient.MODEL_CACHE_TTL_MS;

  private static final class CooldownKey {
    final String apiKey;
    final String normalizedModelId;

    CooldownKey(String apiKey, String normalizedModelId) {
      this.apiKey = apiKey;
      this.normalizedModelId = normalizedModelId;
    }

    @Override
    public boolean equals(Object o) {
      if (this == o) return true;
      if (!(o instanceof CooldownKey that)) return false;
      return Objects.equals(apiKey, that.apiKey)
          && Objects.equals(normalizedModelId, that.normalizedModelId);
    }

    @Override
    public int hashCode() {
      return Objects.hash(apiKey, normalizedModelId);
    }
  }

  private static final class CooldownEntry {
    final long deadlineMs;
    final boolean hasFamilyBlock;
    final long familyBlockedUntilMs;

    CooldownEntry(long deadlineMs, boolean hasFamilyBlock, long familyBlockedUntilMs) {
      this.deadlineMs = deadlineMs;
      this.hasFamilyBlock = hasFamilyBlock;
      this.familyBlockedUntilMs = familyBlockedUntilMs;
    }
  }

  private final ConcurrentHashMap<CooldownKey, CooldownEntry> cooldownUntilMs = new ConcurrentHashMap<>();
  private final LongSupplier clockMs;

  private GeminiModelCooldownTracker() {
    this(MonotonicClock::elapsedRealtimeMs);
  }

  GeminiModelCooldownTracker(LongSupplier clockMs) {
    this.clockMs = clockMs != null ? clockMs : MonotonicClock::elapsedRealtimeMs;
  }

  public void recordFailure(
      String apiKey,
      String modelId,
      GeminiModelFallbackPolicy.FallbackReason reason
  ) {
    if (reason == null || reason == GeminiModelFallbackPolicy.FallbackReason.NONE) {
      return;
    }
    CooldownKey key = buildKey(apiKey, modelId);
    if (key == null) {
      return;
    }
    long durationMs = durationForReason(reason);
    if (durationMs <= 0L) {
      return;
    }
    long now = clockMs.getAsLong();
    long newDeadline = now + durationMs;
    boolean blocksFamily = isFamilyBlockingReason(reason);
    CooldownEntry incomingEntry = new CooldownEntry(newDeadline, blocksFamily, blocksFamily ? newDeadline : 0L);
    cooldownUntilMs.merge(key, incomingEntry, (existing, incoming) -> {
      long mergedDeadline = Math.max(existing.deadlineMs, incoming.deadlineMs);
      boolean existingFamilyActive = existing.hasFamilyBlock && now < existing.familyBlockedUntilMs;
      boolean mergedHasFamilyBlock = existingFamilyActive || incoming.hasFamilyBlock;
      long mergedFamilyDeadline;
      if (existingFamilyActive && incoming.hasFamilyBlock) {
        mergedFamilyDeadline = Math.max(existing.familyBlockedUntilMs, incoming.familyBlockedUntilMs);
      } else if (existingFamilyActive) {
        mergedFamilyDeadline = existing.familyBlockedUntilMs;
      } else {
        mergedFamilyDeadline = incoming.familyBlockedUntilMs;
      }
      return new CooldownEntry(mergedDeadline, mergedHasFamilyBlock, mergedFamilyDeadline);
    });
  }

  public void recordSuccess(String apiKey, String modelId) {
    CooldownKey key = buildKey(apiKey, modelId);
    if (key != null) {
      cooldownUntilMs.remove(key);
    }
  }

  public boolean isInCooldown(String apiKey, String modelId) {
    CooldownKey key = buildKey(apiKey, modelId);
    if (key == null) {
      return false;
    }
    CooldownEntry entry = cooldownUntilMs.get(key);
    if (entry == null) {
      return false;
    }
    long now = clockMs.getAsLong();
    if (now >= entry.deadlineMs) {
      cooldownUntilMs.remove(key, entry);
      return false;
    }
    return true;
  }

  public boolean isFamilyCooldownActive(String apiKey, String modelId) {
    CooldownKey key = buildKey(apiKey, modelId);
    if (key == null) {
      return false;
    }
    CooldownEntry entry = cooldownUntilMs.get(key);
    if (entry == null) {
      return false;
    }
    long now = clockMs.getAsLong();
    if (now >= entry.deadlineMs) {
      cooldownUntilMs.remove(key, entry);
      return false;
    }
    return entry.hasFamilyBlock && now < entry.familyBlockedUntilMs;
  }

  public void clearForApiKey(String apiKey) {
    if (apiKey == null) {
      cooldownUntilMs.clear();
      return;
    }
    String cleanKey = apiKey.trim();
    cooldownUntilMs.keySet().removeIf(k -> cleanKey.equals(k.apiKey));
  }

  public void clearAll() {
    cooldownUntilMs.clear();
  }

  static boolean isFamilyBlockingReason(GeminiModelFallbackPolicy.FallbackReason reason) {
    return reason != null
        && reason != GeminiModelFallbackPolicy.FallbackReason.NONE
        && reason != GeminiModelFallbackPolicy.FallbackReason.MODEL_NOT_FOUND;
  }

  private static long durationForReason(GeminiModelFallbackPolicy.FallbackReason reason) {
    return switch (reason) {
      case QUOTA_OR_RATE_LIMIT -> COOLDOWN_QUOTA_MS;
      case SERVER_ERROR, REQUEST_TIMEOUT -> COOLDOWN_TRANSIENT_MS;
      case MODEL_NOT_FOUND -> COOLDOWN_NOT_FOUND_MS;
      case NONE -> 0L;
    };
  }

  private static CooldownKey buildKey(String apiKey, String modelId) {
    if (apiKey == null) {
      return null;
    }
    String cleanKey = apiKey.trim();
    String normalized = GeminiModelCatalog.normalizeModelId(modelId);
    if (cleanKey.isEmpty() || normalized == null || normalized.isEmpty()) {
      return null;
    }
    return new CooldownKey(cleanKey, normalized.toLowerCase(Locale.ROOT));
  }
}
