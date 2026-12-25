package il.co.bensavit.beep.utils;

import android.os.Handler;
import android.os.Looper;
import android.util.Log;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * Thread-safe logging utility maintaining an in-memory log buffer and listener observer pattern.
 *
 * <p><b>Architecture Metadata:</b></p>
 * <ul>
 *   <li><b>Threading Model:</b> Multiple Threads / Thread-Safe - Synchronized logBuffer and CopyOnWriteArrayList listeners</li>
 *   <li><b>Singleton / Scope:</b> Singleton (Static Log Buffer)</li>
 *   <li><b>Architectural Role:</b> Utility / System Log Buffer & Observer Pattern</li>
 *   <li><b>Statefulness:</b> Stateful (Holds StringBuilder log history buffer)</li>
 * </ul>
 */
public class Logger {
    private static final StringBuilder logBuffer = new StringBuilder();
    private static final CopyOnWriteArrayList<LogListener> listeners = new CopyOnWriteArrayList<>();
    private static final int MAX_BUFFER_LENGTH = 100_000;
    private static volatile Handler sMainHandler;

    private static Handler getMainHandler() {
        if (sMainHandler == null) {
            synchronized (Logger.class) {
                if (sMainHandler == null) {
                    try {
                        Looper mainLooper = Looper.getMainLooper();
                        if (mainLooper != null) {
                            sMainHandler = new Handler(mainLooper);
                        }
                    } catch (Throwable ignored) {
                        // Looper may be unavailable in pure JVM unit tests.
                    }
                }
            }
        }
        return sMainHandler;
    }

    public interface LogListener {
        void onLog(String msg);
    }

    public interface TaskLogListener {
        void onTaskLog(String taskKey, String logLine);
    }

    private static final CopyOnWriteArrayList<TaskLogListener> taskLogListeners = new CopyOnWriteArrayList<>();

    public static void addTaskLogListener(TaskLogListener listener) {
        if (listener != null) {
            taskLogListeners.addIfAbsent(listener);
        }
    }

    public static void removeTaskLogListener(TaskLogListener listener) {
        if (listener != null) {
            taskLogListeners.remove(listener);
        }
    }

    public static void i(String tag, String msg) {
        log(tag, msg, Log.INFO);
    }

    public static void e(String tag, String msg) {
        log(tag, msg, Log.ERROR);
    }

    public static void e(String tag, String msg, Throwable t) {
        log(tag, msg + "\n" + Log.getStackTraceString(t), Log.ERROR);
    }

    public static void w(String tag, String msg) {
        log(tag, msg, Log.WARN);
    }

    public static void d(String tag, String msg) {
        log(tag, msg, Log.DEBUG);
    }

    public static void taskI(String taskKey, String tag, String msg) {
        logTask(taskKey, tag, msg, Log.INFO);
    }

    public static void taskE(String taskKey, String tag, String msg) {
        logTask(taskKey, tag, msg, Log.ERROR);
    }

    public static void taskE(String taskKey, String tag, String msg, Throwable t) {
        logTask(taskKey, tag, msg + "\n" + Log.getStackTraceString(t), Log.ERROR);
    }

    public static void taskW(String taskKey, String tag, String msg) {
        logTask(taskKey, tag, msg, Log.WARN);
    }

    public static void taskD(String taskKey, String tag, String msg) {
        logTask(taskKey, tag, msg, Log.DEBUG);
    }

    private static void logTask(String taskKey, String tag, String msg, int level) {
        if (taskKey == null || taskKey.isEmpty()) {
            log(tag, msg, level);
            return;
        }
        //system log bypassed on purpose with a taskKey
        String line = "[" + tag + "] " + msg + "\n";
        try {
            Log.println(level, tag, msg);
        } catch (Throwable ignored) {
            // android.util.Log is unmocked in pure JVM unit tests.
        }
        for (TaskLogListener listener : taskLogListeners) {
            try {
                listener.onTaskLog(taskKey, line);
            } catch (Throwable t) {
                try {
                    Log.e("Logger", "TaskLogListener error", t);
                } catch (Throwable ignored) {
                    // android.util.Log is unmocked in pure JVM unit tests.
                }
            }
        }
    }

    private static void log(String tag, String msg, int level) {
        String line = "[" + tag + "] " + msg + "\n";
        synchronized (logBuffer) {
            logBuffer.append(line);
            if (logBuffer.length() > MAX_BUFFER_LENGTH) {
                logBuffer.delete(0, logBuffer.length() - MAX_BUFFER_LENGTH);
            }
        }
        try {
            Log.println(level, tag, msg);
        } catch (Throwable ignored) {
            // android.util.Log is unmocked in pure JVM unit tests.
        }

        Looper mainLooper;
        try {
            mainLooper = Looper.getMainLooper();
        } catch (Throwable ignored) {
            mainLooper = null;
        }

        Handler handler = mainLooper != null ? getMainHandler() : null;
        boolean isOnMainThread = mainLooper != null && Looper.myLooper() == mainLooper;

        for (LogListener listener : listeners) {
            try {
                if (isOnMainThread) {
                    listener.onLog(line);
                } else if (handler != null) {
                    handler.post(() -> {
                        try {
                            if (listeners.contains(listener)) {
                                listener.onLog(line);
                            }
                        } catch (Throwable t) {
                            try {
                                Log.e("Logger", "Listener thrown exception", t);
                            } catch (Throwable ignored) {
                                // android.util.Log is unmocked in pure JVM unit tests.
                            }
                        }
                    });
                } else {
                    listener.onLog(line);
                }
            } catch (Throwable t) {
                try {
                    Log.e("Logger", "Listener thrown exception", t);
                } catch (Throwable ignored) {
                    // android.util.Log is unmocked in pure JVM unit tests.
                }
            }
        }
    }

    public static String getLogs() {
        synchronized (logBuffer) {
            return logBuffer.toString();
        }
    }

    public static void clear() {
        synchronized (logBuffer) {
            logBuffer.setLength(0);
        }
    }

    public static void addListener(LogListener listener) {
        listeners.add(listener);
    }

    public static void removeListener(LogListener listener) {
        listeners.remove(listener);
    }
}
