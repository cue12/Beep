package il.co.bensavit.beep.services;

import android.content.Context;

/**
 * Service package utility methods for safe Context resource handling.
 */
class ServiceUtils {

  private ServiceUtils() {}

  static String getStringSafely(Context context, int resId, String fallback) {
    if (context != null) {
      try {
        return context.getString(resId);
      } catch (Throwable ignored) {}
    }
    return fallback;
  }
}
