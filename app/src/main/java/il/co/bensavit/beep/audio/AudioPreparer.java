package il.co.bensavit.beep.audio;

import android.content.Context;

import il.co.bensavit.beep.utils.AudioConverter;
import il.co.bensavit.beep.utils.Logger;
import il.co.bensavit.beep.utils.WavHeaderValidator;

import java.io.File;
import java.io.IOException;

/**
 * Encapsulates audio file format inspection, conversion, and temporary WAV file lifecycle management.
 *
 * <p><b>Architecture Metadata:</b></p>
 * <ul>
 *   <li><b>Threading Model:</b> Background Thread - Executes format validation and conversion off main thread</li>
 *   <li><b>Singleton / Scope:</b> Not a Singleton (Helper instance)</li>
 *   <li><b>Architectural Role:</b> Audio Pipeline / Preparation & Formatting Helper</li>
 *   <li><b>Statefulness:</b> Stateless</li>
 * </ul>
 */
public class AudioPreparer {

  private static final String TAG = "AudioPreparer";

  /**
   * Container holding prepared audio file and optional temporary WAV file reference.
   */
  public static class PreparedAudio {
    private final File fileToTranscribe;
    private final File tempWavFile;

    public PreparedAudio(File fileToTranscribe, File tempWavFile) {
      this.fileToTranscribe = fileToTranscribe;
      this.tempWavFile = tempWavFile;
    }

    public File getFileToTranscribe() {
      return fileToTranscribe;
    }

    public File getTempWavFile() {
      return tempWavFile;
    }

    public void cleanup() {
      if (tempWavFile != null && tempWavFile.exists()) {
        if (!tempWavFile.delete()) {
          Logger.w(TAG, "Failed to delete temp WAV file: " + tempWavFile.getAbsolutePath());
        }
      }
    }
  }

  /**
   * Prepares the audio file for Whisper inference.
   *
   * @param sampleFile input audio file
   * @param context application context
   * @return PreparedAudio instance containing ready file and temp reference
   * @throws IOException if sample file does not exist or conversion fails
   */
  public PreparedAudio prepareAudio(File sampleFile, Context context) throws IOException {
    if (sampleFile == null || !sampleFile.exists()) {
      throw new IOException("Audio file does not exist: " + (sampleFile != null ? sampleFile.getAbsolutePath() : "null"));
    }

    File fileToTranscribe = sampleFile;
    File tempWavFile = null;

    if (!WavHeaderValidator.is16kHzMonoWav(sampleFile)) {
      Logger.i(TAG, "Converting non-16kHz/non-mono audio file to 16kHz mono WAV...");
      if (context == null) {
        throw new IOException("Context is required for audio conversion: context is null");
      }
      File cacheDir = context.getCacheDir();
      if (cacheDir == null) {
        throw new IOException("Cache directory is unavailable for audio conversion");
      }
      tempWavFile = File.createTempFile("converted_16k_", ".wav", cacheDir);
      try {
        fileToTranscribe = AudioConverter.convertToWav(sampleFile, tempWavFile);
      } catch (Exception e) {
        if (tempWavFile.exists() && !tempWavFile.delete()) {
          Logger.w(TAG, "Failed to delete temp WAV file on conversion failure: " + tempWavFile.getAbsolutePath());
        }
        throw e;
      }
    }

    return new PreparedAudio(fileToTranscribe, tempWavFile);
  }
}
