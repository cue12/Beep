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
                    }
                }
            }
        }
        return sMainHandler;
    }

    public interface LogListener {
        void onLog(String msg);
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
