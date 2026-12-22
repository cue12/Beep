package com.whispercpp.java.whisper;

import android.os.Build;
import android.util.Log;

import il.co.bensavit.beep.bean.WhisperToken;

/**
 * Static JNI library loader and native interface wrapper for prebuilt binary libraries (`libwhisper.so`, `libwhisper_vfpv4.so`, `libwhisper_v8fp16_va.so`).
 *
 * <p><b>Architecture Metadata:</b></p>
 * <ul>
 *   <li><b>Threading Model:</b> Multiple Threads / Thread-Safe - Static native method signatures invoked from background inference threads</li>
 *   <li><b>Singleton / Scope:</b> N/A (Static JNI Library Wrapper)</li>
 *   <li><b>Architectural Role:</b> Native JNI Bridge Layer / Native C++ Interface</li>
 *   <li><b>Statefulness:</b> Stateful (Static native binary library loading)</li>
 * </ul>
 */
public class WhisperLib {
  private static final String LOG_TAG = "LibWhisper";

  static {

    Log.d(LOG_TAG, "Primary ABI: " + Build.SUPPORTED_ABIS[0]);
    boolean loadVfpv4 = false;
    boolean loadV8fp16 = false;
    if (WhisperUtils.isArmEabiV7a()) {
      String cpuInfo = WhisperUtils.cpuInfo();
      if (cpuInfo != null) {
        Log.d(LOG_TAG, "CPU info: " + cpuInfo);
        if (cpuInfo.contains("vfpv4")) {
          Log.d(LOG_TAG, "CPU supports vfpv4");
          loadVfpv4 = true;
        }
      }
    } else if (WhisperUtils.isArmEabiV8a()) {
      String cpuInfo = WhisperUtils.cpuInfo();
      if (cpuInfo != null) {
        Log.d(LOG_TAG, "CPU info: " + cpuInfo);
        if (cpuInfo.contains("fphp")) {
          Log.d(LOG_TAG, "CPU supports fp16 arithmetic");
          loadV8fp16 = true;
        }
      }
    }

    boolean loaded = false;
    if (loadVfpv4) {
      try {
        Log.d(LOG_TAG, "Loading libwhisper_vfpv4.so");
        System.loadLibrary("whisper_vfpv4");
        loaded = true;
      } catch (Throwable t) {
        Log.w(LOG_TAG, "Failed to load libwhisper_vfpv4.so, falling back to libwhisper.so", t);
      }
    } else if (loadV8fp16) {
      try {
        Log.d(LOG_TAG, "Loading libwhisper_v8fp16_va.so");
        System.loadLibrary("whisper_v8fp16_va");
        loaded = true;
      } catch (Throwable t) {
        Log.w(LOG_TAG, "Failed to load libwhisper_v8fp16_va.so, falling back to libwhisper.so", t);
      }
    }

    if (!loaded) {
      try {
        Log.d(LOG_TAG, "Loading libwhisper.so");
        System.loadLibrary("whisper");
      } catch (Throwable t) {
        Log.e(LOG_TAG, "Failed to load primary libwhisper.so", t);
      }
    }
  }

  /**
   * JNI call to initialize the Whisper context from a file path.
   * @param modelPath The absolute path to the model file on disk.
   * @return A pointer (long) to the native whisper_context.
   */
  public static native long initContext(String modelPath);

  /**
   * JNI call to free the native Whisper context.
   * @param contextPtr The pointer to the native whisper_context to free.
   */
  public static native void freeContext(long contextPtr);

  /**
   * Callback interface for JNI to report new transcription segments.
   */
  public interface TranscriptionCallback {
    void onNewSegment(String text);
    void onProgress(int progress);
  }

  /**
   * JNI call to perform a full transcription of the provided audio data.
   * @param contextPtr The pointer to the native whisper_context.
   * @param numThreads The number of threads to use for processing.
   * @param language The language code for transcription (e.g., "en", "auto").
   * @param audioData The PCM f32 audio data (16kHz).
   * @param callback The callback to receive partial results.
   */
  public static native void fullTranscribe(long contextPtr, int numThreads, String language, float[] audioData, TranscriptionCallback callback);

  /**
   * JNI call to perform a full transcription of the audio file on disk (low Java heap footprint; loads PCM floats into native RAM).
   * @param contextPtr The pointer to the native whisper_context.
   * @param numThreads The number of threads to use for processing.
   * @param language The language code for transcription (e.g., "en", "auto").
   * @param filePath The absolute path of the 16kHz WAV file on disk.
   * @param callback The callback to receive partial results.
   * @return 0 on success, or a non-zero error code on failure.
   */
  public static native int fullTranscribeFile(long contextPtr, int numThreads, String language, String filePath, TranscriptionCallback callback);

  /**
   * JNI call to get the number of text segments from the last transcription.
   * @param contextPtr The pointer to the native whisper_context.
   * @return The number of segments.
   */
  public static native int getTextSegmentCount(long contextPtr);

  /**
   * JNI call to get the text of a specific segment.
   * @param contextPtr The pointer to the native whisper_context.
   * @param index The index of the segment.
   * @return The text of the segment.
   */
  public static native String getTextSegment(long contextPtr, int index);

  /**
   * JNI call to get structured token data for a specific segment.
   * @param contextPtr The pointer to the native whisper_context.
   * @param index The index of the segment.
   * @return Array of WhisperToken objects for the segment.
   */
  public static native WhisperToken[] getTextSegmentTokens(long contextPtr, int index);

  /**
   * JNI call to get the start time of a specific segment.
   * @param contextPtr The pointer to the native whisper_context.
   * @return The start time in centiseconds.
   */
  public static native long getTextSegmentT0(long contextPtr, int index);

  /**
   * JNI call to get the end time of a specific segment.
   * @param contextPtr The pointer to the native whisper_context.
   * @return The end time in centiseconds.
   */
  public static native long getTextSegmentT1(long contextPtr, int index);
}
