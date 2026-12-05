package il.co.bensavit.beep.utils;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;

/**
 * Single-responsibility manager for scheduling and auto-closing task timeouts using ScheduledExecutorService.
 *
 * <p><b>Architecture Metadata:</b></p>
 * <ul>
 *   <li><b>Threading Model:</b> Multiple Threads / Thread-Safe - Driven by daemon ScheduledExecutorService</li>
 *   <li><b>Singleton / Scope:</b> Singleton (`TaskTimeoutScheduler.getInstance()`)</li>
 *   <li><b>Architectural Role:</b> Utility / Task Timeout Scheduler</li>
 *   <li><b>Statefulness:</b> Stateful (Manages active ScheduledFuture map)</li>
 * </ul>
 */
public class TaskTimeoutScheduler {

    private static final String TAG = "TaskTimeoutScheduler";
    private static final TaskTimeoutScheduler INSTANCE = new TaskTimeoutScheduler();

    public static TaskTimeoutScheduler getInstance() {
        return INSTANCE;
    }

    public interface TimeoutRegistration extends AutoCloseable {
        @Override
        void close();
    }

    private final ScheduledExecutorService scheduler = Executors.newSingleThreadScheduledExecutor(r -> {
        Thread thread = new Thread(r, "TaskTimeoutScheduler");
        thread.setDaemon(true);
        return thread;
    });

    private final Map<String, ScheduledFuture<?>> activeTimeouts = new ConcurrentHashMap<>();

    private TaskTimeoutScheduler() {
    }

    public synchronized TimeoutRegistration scheduleTimeout(String requestId, long timeoutMinutes, Runnable onTimeout) {
        if (requestId == null || timeoutMinutes <= 0 || onTimeout == null) {
            return () -> {};
        }

        cancelTimeout(requestId);

        try {
            final ScheduledFuture<?>[] futureHolder = new ScheduledFuture<?>[1];
            ScheduledFuture<?> future = scheduler.schedule(() -> {
                synchronized (TaskTimeoutScheduler.this) {
                    ScheduledFuture<?> scheduled = futureHolder[0];
                    if (scheduled != null) {
                        activeTimeouts.remove(requestId, scheduled);
                    }
                }
                try {
                    onTimeout.run();
                } catch (Throwable t) {
                    Logger.e(TAG, "Error executing timeout action for request: " + requestId, t);
                }
            }, timeoutMinutes, TimeUnit.MINUTES);
            futureHolder[0] = future;

            activeTimeouts.put(requestId, future);

            return () -> cancelTimeout(requestId);
        } catch (Throwable t) {
            Logger.e(TAG, "Failed to schedule timeout for request: " + requestId, t);
            return () -> {};
        }
    }

    public synchronized void cancelTimeout(String requestId) {
        if (requestId != null) {
            ScheduledFuture<?> future = activeTimeouts.remove(requestId);
            if (future != null && !future.isDone()) {
                future.cancel(false);
            }
        }
    }
}
