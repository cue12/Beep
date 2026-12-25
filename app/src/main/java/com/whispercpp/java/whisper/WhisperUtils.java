package com.whispercpp.java.whisper;

import android.os.Build;
import android.util.Log;

import androidx.annotation.RequiresApi;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;

/**
 * Utility class providing primary CPU ABI detection and `/proc/cpuinfo` parsing for native binary selection.
 *
 * <p><b>Architecture Metadata:</b></p>
 * <ul>
 *   <li><b>Threading Model:</b> Thread-Safe / Utility</li>
 *   <li><b>Singleton / Scope:</b> N/A (Utility Class)</li>
 *   <li><b>Architectural Role:</b> Native JNI Bridge / System ABI & CPU Feature Resolver</li>
 *   <li><b>Statefulness:</b> Stateless</li>
 * </ul>
 */
public class WhisperUtils {
  private static final String LOG_TAG = "LibWhisper";


  public static boolean isArmEabiV7a() {
    return Build.SUPPORTED_ABIS[0].equals("armeabi-v7a");
  }

  public static boolean isArmEabiV8a() {
    return Build.SUPPORTED_ABIS[0].equals("arm64-v8a");
  }

  @RequiresApi(api = Build.VERSION_CODES.O)
  public static String cpuInfo() {
    try {
      Path path = new File("/proc/cpuinfo").toPath();
      return new String(java.nio.file.Files.readAllBytes(path), StandardCharsets.UTF_8);
    } catch (Exception e) {
      Log.w(LOG_TAG, "Couldn't read /proc/cpuinfo", e);
      return null;
    }

  }
}