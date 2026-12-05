package com.whispercpp.java.whisper;

import android.os.Build;

import androidx.annotation.RequiresApi;

/**
 * Helper class calculating optimal thread counts for native C++ Whisper inference based on hardware CPU features.
 *
 * <p><b>Architecture Metadata:</b></p>
 * <ul>
 *   <li><b>Threading Model:</b> Thread-Safe / Utility</li>
 *   <li><b>Singleton / Scope:</b> N/A (Utility Class)</li>
 *   <li><b>Architectural Role:</b> Native JNI Bridge / CPU Thread Configurator</li>
 *   <li><b>Statefulness:</b> Stateless</li>
 * </ul>
 */
public class WhisperCpuConfig {
  @RequiresApi(api = Build.VERSION_CODES.N)
  public static int getPreferredThreadCount() {
    return Math.max(CpuInfo.getHighPerfCpuCount(), 2);
  }
}
