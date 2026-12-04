package il.co.bensavit.beep.audio;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.io.IOException;

public class AudioPreparerTest {

  @Rule
  public TemporaryFolder folder = new TemporaryFolder();

  private final AudioPreparer audioPreparer = new AudioPreparer();

  @Test(expected = IOException.class)
  public void prepareAudio_nullFile_throwsIOException() throws Exception {
    audioPreparer.prepareAudio(null, null);
  }

  @Test(expected = IOException.class)
  public void prepareAudio_nonExistentFile_throwsIOException() throws Exception {
    File missing = new File(folder.getRoot(), "missing.mp3");
    audioPreparer.prepareAudio(missing, null);
  }

  @Test(expected = IOException.class)
  public void prepareAudio_nullContextWhenConversionRequired_throwsIOException() throws Exception {
    File sample = folder.newFile("test_non_wav.mp3");
    audioPreparer.prepareAudio(sample, null);
  }

  @Test(expected = IOException.class)
  public void prepareAudio_nullCacheDirWhenConversionRequired_throwsIOException() throws Exception {
    File sample = folder.newFile("test_non_wav_cache.mp3");
    android.content.Context mockContext = new android.content.ContextWrapper(null) {
      @Override
      public File getCacheDir() {
        return null;
      }
    };
    audioPreparer.prepareAudio(sample, mockContext);
  }
}
