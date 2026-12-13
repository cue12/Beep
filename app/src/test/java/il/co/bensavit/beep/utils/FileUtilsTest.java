package il.co.bensavit.beep.utils;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class FileUtilsTest {

    @Test
    public void isImageFile_correctlyIdentifiesImageExtensions() {
        assertTrue(FileUtils.isImageFile("photo.jpg"));
        assertTrue(FileUtils.isImageFile("picture.jpeg"));
        assertTrue(FileUtils.isImageFile("image.png"));
        assertTrue(FileUtils.isImageFile("graphic.webp"));
        assertTrue(FileUtils.isImageFile("anim.gif"));
        assertTrue(FileUtils.isImageFile("bitmap.bmp"));
        assertTrue(FileUtils.isImageFile("shot.heic"));

        assertFalse(FileUtils.isImageFile("audio.mp3"));
        assertFalse(FileUtils.isImageFile("document.txt"));
        assertFalse(FileUtils.isImageFile(null));
    }

    @Test
    public void isTextFile_correctlyIdentifiesTextExtensions() {
        assertTrue(FileUtils.isTextFile("notes.txt"));
        assertTrue(FileUtils.isTextFile("readme.md"));
        assertTrue(FileUtils.isTextFile("data.json"));
        assertTrue(FileUtils.isTextFile("table.csv"));
        assertTrue(FileUtils.isTextFile("app.log"));

        assertFalse(FileUtils.isTextFile("photo.jpg"));
        assertFalse(FileUtils.isTextFile("sound.wav"));
        assertFalse(FileUtils.isTextFile(null));
    }

    @Test
    public void isAudioVideoFile_correctlyIdentifiesMediaExtensions() {
        assertTrue(FileUtils.isAudioVideoFile("voice.wav"));
        assertTrue(FileUtils.isAudioVideoFile("song.mp3"));
        assertTrue(FileUtils.isAudioVideoFile("clip.mp4"));
        assertTrue(FileUtils.isAudioVideoFile("movie.mkv"));

        assertFalse(FileUtils.isAudioVideoFile("photo.png"));
        assertFalse(FileUtils.isAudioVideoFile("notes.txt"));
        assertFalse(FileUtils.isAudioVideoFile(null));
    }

    @Test
    public void isSupportedFile_acceptsAudioVideoImageAndText() {
        assertTrue(FileUtils.isSupportedFile("voice.wav"));
        assertTrue(FileUtils.isSupportedFile("photo.jpg"));
        assertTrue(FileUtils.isSupportedFile("notes.txt"));
        assertFalse(FileUtils.isSupportedFile("executable.exe"));
        assertFalse(FileUtils.isSupportedFile(null));
    }

    @Test
    public void getMimeType_returnsExpectedMimeTypes() {
        assertEquals("image/jpeg", FileUtils.getMimeType("sample.jpg"));
        assertEquals("image/png", FileUtils.getMimeType("sample.png"));
        assertEquals("text/plain", FileUtils.getMimeType("sample.txt"));
        assertEquals("application/json", FileUtils.getMimeType("sample.json"));
        assertEquals("audio/wav", FileUtils.getMimeType("sample.wav"));
        assertEquals("video/mp4", FileUtils.getMimeType("sample.mp4"));
    }
}
