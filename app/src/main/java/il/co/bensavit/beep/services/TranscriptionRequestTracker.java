package il.co.bensavit.beep.services;

import java.util.Collections;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Thread-safe manager for tracking active transcription requests, active counters, and cancellation states.
 *
 * <p><b>Architecture Metadata:</b></p>
 * <ul>
 *   <li><b>Threading Model:</b> Multiple Threads / Thread-Safe - Uses ConcurrentHashMap for lock-free set operations</li>
 *   <li><b>Singleton / Scope:</b> Not a Singleton (Request state manager instance)</li>
 *   <li><b>Architectural Role:</b> Domain Service / Request Lifecycle Manager</li>
 *   <li><b>Statefulness:</b> Stateful (Manages set of active and cancelled request IDs)</li>
 * </ul>
 */
public class TranscriptionRequestTracker {

  private final Set<String> activeRequestIds = Collections.newSetFromMap(new ConcurrentHashMap<>());
  private final Set<String> cancelledRequestIds = Collections.newSetFromMap(new ConcurrentHashMap<>());
  private volatile boolean released = false;

  public class ActiveTrackingCallback implements TranscriptionCallback {
    private final TranscriptionCallback delegate;
    private final String requestId;
    private boolean completed = false;

    public ActiveTrackingCallback(TranscriptionCallback delegate, String requestId) {
      this.delegate = delegate;
      this.requestId = requestId;
    }

    @Override
    public void onProgress(String message) {
      synchronized (this) {
        if (completed || isCancelled(requestId)) {
          return;
        }
      }
      if (delegate != null) delegate.onProgress(message);
    }

    @Override
    public void onLog(String message) {
      synchronized (this) {
        if (completed || isCancelled(requestId)) {
          return;
        }
      }
      if (delegate != null) delegate.onLog(message);
    }

    @Override
    public void onSuccess(String result) {
      boolean shouldInvoke;
      synchronized (this) {
        shouldInvoke = !completed;
        if (shouldInvoke) {
          completed = true;
        }
      }
      if (shouldInvoke) {
        finishRequest(requestId);
        if (delegate != null) delegate.onSuccess(result);
      }
    }

    @Override
    public void onError(String error) {
      boolean shouldInvoke;
      synchronized (this) {
        shouldInvoke = !completed;
        if (shouldInvoke) {
          completed = true;
        }
      }
      if (shouldInvoke) {
        finishRequest(requestId);
        if (delegate != null) delegate.onError(error);
      }
    }
  }

  public synchronized boolean isBusy() {
    return !activeRequestIds.isEmpty() || GeminiService.INSTANCE.isBusy();
  }

  public synchronized String startRequest(String requestId) {
    if (!activeRequestIds.isEmpty()) {
      il.co.bensavit.beep.utils.Logger.w("TranscriptionRequestTracker",
          "startRequest: Concurrent request initiated while another transcription is active. Sequential execution queue policy active.");
    }
    released = false;
    String effectiveRequestId = (requestId != null && !requestId.trim().isEmpty()) ? requestId : UUID.randomUUID().toString();
    activeRequestIds.add(effectiveRequestId);
    cancelledRequestIds.remove(effectiveRequestId);
    GeminiService.INSTANCE.startRequest(effectiveRequestId);
    return effectiveRequestId;
  }

  public synchronized void finishRequest(String requestId) {
    if (requestId != null) {
      activeRequestIds.remove(requestId);
      cancelledRequestIds.remove(requestId);
      GeminiService.INSTANCE.finishRequest(requestId);
    }
  }

  public boolean isCancelled(String requestId) {
    return released
        || (requestId != null && cancelledRequestIds.contains(requestId))
        || GeminiService.INSTANCE.isCancelled(requestId);
  }

  public synchronized void cancelRequest(String requestId) {
    if (requestId != null) {
      cancelledRequestIds.add(requestId);
      GeminiService.INSTANCE.cancelRequest(requestId);
    }
  }

  public synchronized void stopCurrentTranscription() {
    cancelledRequestIds.addAll(activeRequestIds);
    GeminiService.INSTANCE.stopCurrentTranscription();
  }

  public synchronized void release() {
    released = true;
    stopCurrentTranscription();
    activeRequestIds.clear();
    GeminiService.INSTANCE.release();
  }

  public TranscriptionCallback wrapCallback(TranscriptionCallback callback, String requestId) {
    return new ActiveTrackingCallback(callback, requestId);
  }
}
