package il.co.bensavit.beep.services.gemini;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;

import il.co.bensavit.beep.utils.FileUtils;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class TranscribeWithGeminiUseCaseTest {

  @Rule
  public final TemporaryFolder tempFolder = new TemporaryFolder();

  @Test
  public void fileCategoryDetection_correctlyCategorizesMediaImageAndTextFiles() throws Exception {
    File audioFile = tempFolder.newFile("sample_audio.wav");
    File imageFile = tempFolder.newFile("sample_photo.jpg");
    File textFile = tempFolder.newFile("sample_text.txt");

    assertTrue(FileUtils.isAudioVideoFile(audioFile.getName()));
    assertFalse(FileUtils.isImageFile(audioFile.getName()));
    assertFalse(FileUtils.isTextFile(audioFile.getName()));

    assertTrue(FileUtils.isImageFile(imageFile.getName()));
    assertFalse(FileUtils.isAudioVideoFile(imageFile.getName()));
    assertFalse(FileUtils.isTextFile(imageFile.getName()));

    assertTrue(FileUtils.isTextFile(textFile.getName()));
    assertFalse(FileUtils.isAudioVideoFile(textFile.getName()));
    assertFalse(FileUtils.isImageFile(textFile.getName()));
  }
}
