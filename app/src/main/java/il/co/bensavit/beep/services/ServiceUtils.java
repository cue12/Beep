package il.co.bensavit.beep.services;

import android.content.Context;

/**
 * Service package utility methods for safe Context resource handling.
 *
 * <p><b>Architecture Metadata:</b></p>
 * <ul>
 *   <li><b>Threading Model:</b> Thread-Safe / Utility</li>
 *   <li><b>Singleton / Scope:</b> N/A (Utility Class)</li>
 *   <li><b>Architectural Role:</b> Service Utility</li>
 *   <li><b>Statefulness:</b> Stateless</li>
 * </ul>
 */
class ServiceUtils {

  private ServiceUtils() {}

  static String getStringSafely(Context context, int resId, String fallback) {
    if (context != null) {
      try {
        return context.getString(resId);
      } catch (Throwable ignored) {
        // Fall back to default string if context resources are unavailable.
      }
    }
    return fallback;
  }
}
