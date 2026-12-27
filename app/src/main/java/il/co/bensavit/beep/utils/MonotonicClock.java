package il.co.bensavit.beep.utils;

import android.annotation.SuppressLint;
import android.os.Build;
import android.os.SystemClock;

/**
 * Monotonic millisecond clock backed by {@link SystemClock#elapsedRealtime()} on Android,
 * with a safe {@link System#nanoTime()} fallback for pure JVM unit tests.
 */
public final class MonotonicClock {
    private static final long JVM_ORIGIN_NANOS = System.nanoTime();

    private MonotonicClock() {}

    @SuppressLint("ObsoleteSdkInt")
    public static long elapsedRealtimeMs() {
        try {
            if (Build.VERSION.SDK_INT > 0) {
                return SystemClock.elapsedRealtime();
            }
        } catch (RuntimeException | LinkageError ignored) {
            // Fall back to System.nanoTime() when Android framework classes are unavailable.
        }
        return Math.max(0L, (System.nanoTime() - JVM_ORIGIN_NANOS) / 1_000_000L);
    }

    /**
     * Returns a strictly positive monotonic timestamp ({@code >= 1L}) suitable for fields
     * where {@code 0L} is used as the unset sentinel.
     */
    public static long positiveElapsedRealtimeMs() {
        return Math.max(1L, elapsedRealtimeMs());
    }
}
