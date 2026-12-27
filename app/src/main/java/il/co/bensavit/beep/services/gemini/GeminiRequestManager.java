package il.co.bensavit.beep.services.gemini;

import com.google.common.util.concurrent.ListenableFuture;

import java.net.HttpURLConnection;
import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Future;

import il.co.bensavit.beep.utils.Logger;

/**
 * Single Source of Truth for Gemini request lifecycle management,
 * non-blocking thread-safe request cancellation, and active task tracking.
 */
public class GeminiRequestManager {

  public static final GeminiRequestManager INSTANCE = new GeminiRequestManager();
  private static final String TAG = "GeminiRequestManager";

  public static final class RequestHandle {
    private final String requestId;
    private final IdentityHashMap<ListenableFuture<?>, Boolean> futures = new IdentityHashMap<>();
    private final IdentityHashMap<Future<?>, Boolean> tasks = new IdentityHashMap<>();
    private final Set<HttpURLConnection> connections = ConcurrentHashMap.newKeySet();
    private final Set<Runnable> cancellationCallbacks = ConcurrentHashMap.newKeySet();
    private boolean cancelled;
    private boolean finished;

    private RequestHandle(String requestId) {
      this.requestId = requestId;
    }

    public String getRequestId() {
      return requestId;
    }

    private synchronized boolean isActive() {
      return !cancelled && !finished;
    }

    public synchronized boolean isCancelled() {
      return cancelled || finished;
    }

    private synchronized boolean isFinished() {
      return finished;
    }

    private synchronized boolean addCancellationCallback(Runnable callback) {
      if (cancelled || finished) {
        return false;
      }
      cancellationCallbacks.add(callback);
      return true;
    }

    private synchronized boolean addFuture(ListenableFuture<?> future) {
      if (cancelled || finished) {
        return false;
      }
      futures.put(future, Boolean.TRUE);
      return true;
    }

    private synchronized boolean addTask(Future<?> task) {
      if (cancelled || finished) {
        return false;
      }
      tasks.put(task, Boolean.TRUE);
      return true;
    }

    private synchronized boolean addConnection(HttpURLConnection connection) {
      if (cancelled || finished) {
        return false;
      }
      connections.add(connection);
      return true;
    }

    private synchronized void removeFuture(ListenableFuture<?> future) {
      futures.remove(future);
    }

    private synchronized void removeTask(Future<?> task) {
      tasks.remove(task);
    }

    private void removeConnection(HttpURLConnection connection) {
      connections.remove(connection);
    }

    private void cancel() {
      List<ListenableFuture<?>> futuresToCancel;
      List<Future<?>> tasksToCancel;
      List<HttpURLConnection> connectionsToClose;
      List<Runnable> callbacks;
      synchronized (this) {
        if (cancelled || finished) {
          return;
        }
        cancelled = true;
        futuresToCancel = new ArrayList<>(futures.keySet());
        tasksToCancel = new ArrayList<>(tasks.keySet());
        connectionsToClose = new ArrayList<>(connections);
        callbacks = new ArrayList<>(cancellationCallbacks);
        futures.clear();
        tasks.clear();
        connections.clear();
        cancellationCallbacks.clear();
      }
      cancelResources(futuresToCancel, tasksToCancel, connectionsToClose);
      runCancellationCallbacks(callbacks);
    }

    private boolean finish() {
      List<ListenableFuture<?>> futuresToCancel;
      List<Future<?>> tasksToCancel;
      List<HttpURLConnection> connectionsToClose;
      boolean wasCancelled;
      synchronized (this) {
        if (finished) {
          return true;
        }
        wasCancelled = cancelled;
        finished = true;
        futuresToCancel = new ArrayList<>(futures.keySet());
        tasksToCancel = new ArrayList<>(tasks.keySet());
        connectionsToClose = new ArrayList<>(connections);
        futures.clear();
        tasks.clear();
        connections.clear();
        cancellationCallbacks.clear();
      }
      cancelResources(futuresToCancel, tasksToCancel, connectionsToClose);
      return wasCancelled;
    }

    private static void cancelResources(
        List<ListenableFuture<?>> futures,
        List<Future<?>> tasks,
        List<HttpURLConnection> connections
    ) {
      for (ListenableFuture<?> future : futures) {
        future.cancel(true);
      }
      for (Future<?> task : tasks) {
        task.cancel(true);
      }
      for (HttpURLConnection connection : connections) {
        try {
          connection.disconnect();
        } catch (RuntimeException e) {
          Logger.w(TAG, "Failed to disconnect cancelled Gemini request: " + e.getMessage());
        }
      }
    }

    private static void runCancellationCallbacks(List<Runnable> callbacks) {
      for (Runnable callback : callbacks) {
        try {
          callback.run();
        } catch (RuntimeException e) {
          Logger.e(TAG, "Gemini cancellation callback failed", e);
        }
      }
    }
  }

  private final Map<String, RequestHandle> requestHandles = new ConcurrentHashMap<>();

  public boolean isBusy() {
    for (RequestHandle handle : requestHandles.values()) {
      if (handle.isActive()) {
        return true;
      }
    }
    return false;
  }

  public String startRequest() {
    return startRequest(UUID.randomUUID().toString());
  }

  public String startRequest(String requestId) {
    String id = requestId != null ? requestId : UUID.randomUUID().toString();
    requestHandles.compute(id, (key, handle) ->
        handle == null || handle.isCancelled() ? new RequestHandle(key) : handle);
    return id;
  }

  public RequestHandle getOrStartRequest(String requestId) {
    String id = requestId != null ? requestId : UUID.randomUUID().toString();
    return requestHandles.compute(id, (key, handle) ->
        handle == null || handle.isFinished() ? new RequestHandle(key) : handle);
  }

  public void finishRequest(String requestId) {
    if (requestId == null) {
      return;
    }
    RequestHandle handle = requestHandles.get(requestId);
    if (handle != null) {
      finishRequest(handle);
    }
  }

  public boolean finishRequest(RequestHandle handle) {
    if (handle == null) {
      return false;
    }
    boolean wasCancelled = handle.finish();
    requestHandles.remove(handle.requestId, handle);
    return wasCancelled;
  }

  public boolean isCancelled(String requestId) {
    if (requestId == null) {
      return false;
    }
    RequestHandle handle = requestHandles.get(requestId);
    return handle != null && handle.isCancelled();
  }

  public void cancelRequest(String requestId) {
    if (requestId != null) {
      RequestHandle handle = requestHandles.get(requestId);
      if (handle != null) {
        cancelRequest(handle);
      }
    }
  }

  public void cancelRequest(RequestHandle handle) {
    if (handle != null) {
      handle.cancel();
      finishRequest(handle);
    }
  }

  public void addCancellationCallback(String requestId, Runnable callback) {
    addCancellationCallback(getHandle(requestId), callback);
  }

  public void addCancellationCallback(RequestHandle handle, Runnable callback) {
    if (callback == null) {
      return;
    }
    if (handle == null || !handle.addCancellationCallback(callback)) {
      callback.run();
    }
  }

  public void trackFuture(String requestId, ListenableFuture<?> future) {
    trackFuture(getHandle(requestId), future);
  }

  public void trackFuture(RequestHandle handle, ListenableFuture<?> future) {
    if (future == null) {
      return;
    }
    if (handle == null || !handle.addFuture(future)) {
      future.cancel(true);
    }
  }

  public void untrackFuture(String requestId, ListenableFuture<?> future) {
    untrackFuture(getHandle(requestId), future);
  }

  public void untrackFuture(RequestHandle handle, ListenableFuture<?> future) {
    if (handle != null && future != null) {
      handle.removeFuture(future);
    }
  }

  public void trackTask(String requestId, Future<?> task) {
    trackTask(getHandle(requestId), task);
  }

  public void trackTask(RequestHandle handle, Future<?> task) {
    if (task == null) {
      return;
    }
    if (handle == null || !handle.addTask(task)) {
      task.cancel(true);
    }
  }

  public void untrackTask(String requestId, Future<?> task) {
    untrackTask(getHandle(requestId), task);
  }

  public void untrackTask(RequestHandle handle, Future<?> task) {
    if (handle != null && task != null) {
      handle.removeTask(task);
    }
  }

  public boolean trackConnection(String requestId, HttpURLConnection connection) {
    return trackConnection(getHandle(requestId), connection);
  }

  public boolean trackConnection(RequestHandle handle, HttpURLConnection connection) {
    if (connection == null) {
      return false;
    }
    if (handle == null || !handle.addConnection(connection)) {
      connection.disconnect();
      return false;
    }
    return true;
  }

  public void untrackConnection(String requestId, HttpURLConnection connection) {
    untrackConnection(getHandle(requestId), connection);
  }

  public void untrackConnection(RequestHandle handle, HttpURLConnection connection) {
    if (handle != null && connection != null) {
      handle.removeConnection(connection);
    }
  }

  public void stopCurrentTranscription() {
    for (RequestHandle handle : requestHandles.values()) {
      if (handle.isActive()) {
        handle.cancel();
      }
    }
  }

  public void release() {
    stopCurrentTranscription();
    GeminiModelCooldownTracker.INSTANCE.clearAll();
  }

  private RequestHandle getHandle(String requestId) {
    return requestId != null ? requestHandles.get(requestId) : null;
  }
}
