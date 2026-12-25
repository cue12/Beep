package il.co.bensavit.beep.utils;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.io.FileOutputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class WavHeaderValidatorTest {

  @Rule
  public TemporaryFolder folder = new TemporaryFolder();

  @Test
  public void is16kHzMonoWav_nullFile_returnsFalse() {
    assertFalse(WavHeaderValidator.is16kHzMonoWav(null));
  }

  @Test
  public void is16kHzMonoWav_nonExistentFile_returnsFalse() {
    File nonExistent = new File(folder.getRoot(), "missing.wav");
    assertFalse(WavHeaderValidator.is16kHzMonoWav(nonExistent));
  }

  @Test
  public void is16kHzMonoWav_nonWavExtension_returnsFalse() throws Exception {
    File txtFile = folder.newFile("sample.txt");
    assertFalse(WavHeaderValidator.is16kHzMonoWav(txtFile));
  }

  @Test
  public void is16kHzMonoWav_valid16kHzMono16BitWav_returnsTrue() throws Exception {
    File wavFile = folder.newFile("valid.wav");
    createWavFile(wavFile, 16000, (short) 1, (short) 16);
    assertTrue(WavHeaderValidator.is16kHzMonoWav(wavFile));
  }

  @Test
  public void is16kHzMonoWav_stereo44k1Wav_returnsFalse() throws Exception {
    File wavFile = folder.newFile("stereo.wav");
    createWavFile(wavFile, 44100, (short) 2, (short) 16);
    assertFalse(WavHeaderValidator.is16kHzMonoWav(wavFile));
  }

  @Test
  public void is16kHzMonoWav_truncatedFile_returnsFalse() throws Exception {
    File wavFile = folder.newFile("truncated.wav");
    try (FileOutputStream fos = new FileOutputStream(wavFile)) {
      fos.write(new byte[]{1, 2, 3, 4, 5});
    }
    assertFalse(WavHeaderValidator.is16kHzMonoWav(wavFile));
  }

  private void createWavFile(File file, int sampleRate, short numChannels, short bitsPerSample) throws Exception {
    try (FileOutputStream fos = new FileOutputStream(file)) {
      byte[] header = new byte[44];
      ByteBuffer bb = ByteBuffer.wrap(header).order(ByteOrder.LITTLE_ENDIAN);
      bb.put("RIFF".getBytes(StandardCharsets.US_ASCII));
      bb.putInt(36 + 100);
      bb.put("WAVE".getBytes(StandardCharsets.US_ASCII));
      bb.put("fmt ".getBytes(StandardCharsets.US_ASCII));
      bb.putInt(16);
      bb.putShort((short) 1); // PCM
      bb.putShort(numChannels);
      bb.putInt(sampleRate);
      int byteRate = sampleRate * numChannels * (bitsPerSample / 8);
      bb.putInt(byteRate);
      short blockAlign = (short) (numChannels * (bitsPerSample / 8));
      bb.putShort(blockAlign);
      bb.putShort(bitsPerSample);
      bb.put("data".getBytes(StandardCharsets.US_ASCII));
      bb.putInt(100);
      fos.write(header);
      fos.write(new byte[100]);
    }
  }
}
