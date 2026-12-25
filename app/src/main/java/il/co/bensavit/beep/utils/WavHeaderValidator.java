package il.co.bensavit.beep.utils;

import java.io.File;
import java.io.RandomAccessFile;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.Locale;

/**
 * Pure functional utility for validating WAV audio file headers with zero side effects.
 *
 * <p>Validates whether a given file matches the required 16kHz, mono, 16-bit PCM WAV format.</p>
 *
 * <p><b>Architecture Metadata:</b></p>
 * <ul>
 *   <li><b>Threading Model:</b> Thread-Safe / Functional - Pure binary inspection function with zero side effects</li>
 *   <li><b>Singleton / Scope:</b> N/A (Utility Class)</li>
 *   <li><b>Architectural Role:</b> Utility / Binary WAV Header Inspection</li>
 *   <li><b>Statefulness:</b> Stateless</li>
 * </ul>
 */
public final class WavHeaderValidator {

  private static final int TARGET_SAMPLE_RATE = 16000;
  private static final int TARGET_CHANNELS = 1;
  private static final int TARGET_BITS_PER_SAMPLE = 16;
  private static final int PCM_FORMAT_CODE = 1;

  private WavHeaderValidator() {
    // Utility class; prevent instantiation
  }

  /**
   * Pure inspection function evaluating whether the specified file is a valid 16kHz mono 16-bit PCM WAV file.
   *
   * @param file the audio file to inspect
   * @return true if file exists, is non-null, and strictly complies with 16kHz mono 16-bit PCM WAV specification; false otherwise
   */
  public static boolean is16kHzMonoWav(File file) {
    if (file == null || !file.exists() || !file.getName().toLowerCase(Locale.ROOT).endsWith(".wav")) {
      return false;
    }
    try (RandomAccessFile raf = new RandomAccessFile(file, "r")) {
      if (raf.length() < 44) return false;
      byte[] header = new byte[12];
      raf.readFully(header);
      ByteBuffer bb = ByteBuffer.wrap(header).order(ByteOrder.LITTLE_ENDIAN);
      if (bb.getInt(0) != 0x46464952 || bb.getInt(8) != 0x45564157) { // "RIFF" and "WAVE"
        return false;
      }
      boolean validFmt = false;
      boolean validData = false;
      long pos = 12;
      while (pos + 8 <= raf.length()) {
        raf.seek(pos);
        int chunkId = Integer.reverseBytes(raf.readInt());
        int chunkSize = Integer.reverseBytes(raf.readInt());
        if (chunkSize < 0) return false;
        if (chunkId == 0x20746d66) { // "fmt "
          if (chunkSize < 16) return false;
          short audioFormat = Short.reverseBytes(raf.readShort());
          short numChannels = Short.reverseBytes(raf.readShort());
          int sampleRate = Integer.reverseBytes(raf.readInt());
          raf.skipBytes(6);
          short bitsPerSample = Short.reverseBytes(raf.readShort());
          int formatCode = audioFormat & 0xFFFF;
          if (formatCode == PCM_FORMAT_CODE && numChannels == TARGET_CHANNELS && sampleRate == TARGET_SAMPLE_RATE && bitsPerSample == TARGET_BITS_PER_SAMPLE) {
            validFmt = true;
          } else {
            return false;
          }
        } else if (chunkId == 0x61746164) { // "data"
          if (chunkSize > 0) {
            validData = true;
          }
        }
        if (validFmt && validData) {
          return true;
        }
        long nextPos = pos + 8L + (long) chunkSize + (long) (chunkSize & 1);
        if (nextPos <= pos) break;
        pos = nextPos;
      }
      return false;
    } catch (Exception e) {
      return false;
    }
  }
}
