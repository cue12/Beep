package il.co.bensavit.beep.services.gemini;

import com.google.ai.client.generativeai.type.GenerateContentResponse;
import com.google.common.util.concurrent.ListenableFuture;

import java.util.Collections;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

import il.co.bensavit.beep.utils.Logger;

/**
 * Single Source of Truth for Gemini request lifecycle management,
 * non-blocking thread-safe request cancellation, and active task tracking.
 *
 * <p><b>Architecture Metadata:</b></p>
 * <ul>
 *   <li><b>Threading Model:</b> Multiple Threads / Thread-Safe - Uses ConcurrentHashMap for lock-free tracking</li>
 *   <li><b>Singleton / Scope:</b> Singleton (Static Instance `GeminiRequestManager.INSTANCE`)</li>
 *   <li><b>Architectural Role:</b> Domain Service / Lock-Free Request Lifecycle Tracker</li>
 *   <li><b>Statefulness:</b> Stateful (Manages maps of active request futures and cancelled IDs)</li>
 * </ul>
 */
public class GeminiRequestManager {

  public static final GeminiRequestManager INSTANCE = new GeminiRequestManager();
  private static final String TAG = "GeminiRequestManager";

  private final Map<String, Set<ListenableFuture<GenerateContentResponse>>> requestFuturesMap = new ConcurrentHashMap<>();
  private final Set<String> activeRequestIds = Collections.newSetFromMap(new ConcurrentHashMap<>());
  private final Set<String> cancelledRequestIds = Collections.newSetFromMap(new ConcurrentHashMap<>());

  public boolean isBusy() {
    return !activeRequestIds.isEmpty() || !requestFuturesMap.isEmpty();
  }

  public String startRequest() {
    return startRequest(UUID.randomUUID().toString());
  }

  public String startRequest(String requestId) {
    String id = requestId != null ? requestId : UUID.randomUUID().toString();
    activeRequestIds.add(id);
    cancelledRequestIds.remove(id);
    return id;
  }

  public void finishRequest(String requestId) {
    if (requestId != null) {
      activeRequestIds.remove(requestId);
      cancelledRequestIds.remove(requestId);
      requestFuturesMap.remove(requestId);
    }
  }

  public boolean isCancelled(String requestId) {
    return requestId != null && cancelledRequestIds.contains(requestId);
  }

  public void cancelRequest(String requestId) {
    if (requestId != null) {
      cancelledRequestIds.add(requestId);
      Set<ListenableFuture<GenerateContentResponse>> futures = requestFuturesMap.remove(requestId);
      if (futures != null) {
        for (ListenableFuture<GenerateContentResponse> future : futures) {
          if (future != null) {
            future.cancel(true);
          }
        }
      }
    }
  }

  public void trackFuture(String requestId, ListenableFuture<GenerateContentResponse> future) {
    if (requestId == null || future == null) return;
    if (isCancelled(requestId)) {
      future.cancel(true);
      return;
    }
    requestFuturesMap.compute(requestId, (k, existingSet) -> {
      if (isCancelled(requestId)) {
        return existingSet;
      }
      Set<ListenableFuture<GenerateContentResponse>> set = existingSet != null ? existingSet : Collections.newSetFromMap(new ConcurrentHashMap<>());
      set.add(future);
      return set;
    });
    if (isCancelled(requestId)) {
      future.cancel(true);
      untrackFuture(requestId, future);
    }
  }

  public void untrackFuture(String requestId, ListenableFuture<?> future) {
    if (requestId == null || future == null) return;
    requestFuturesMap.computeIfPresent(requestId, (k, set) -> {
      set.remove(future);
      return set.isEmpty() ? null : set;
    });
  }

  public void stopCurrentTranscription() {
    cancelledRequestIds.addAll(activeRequestIds);
    activeRequestIds.clear();
    if (!requestFuturesMap.isEmpty()) {
      Logger.i(TAG, "Cancelling active Gemini futures for all requests");
      for (Set<ListenableFuture<GenerateContentResponse>> futures : requestFuturesMap.values()) {
        if (futures != null) {
          for (ListenableFuture<GenerateContentResponse> future : futures) {
            if (future != null) {
              future.cancel(true);
            }
          }
        }
      }
      requestFuturesMap.clear();
    }
  }

  public void release() {
    stopCurrentTranscription();
  }
}
