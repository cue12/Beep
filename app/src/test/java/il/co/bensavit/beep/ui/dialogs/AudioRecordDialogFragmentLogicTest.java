package il.co.bensavit.beep.ui.dialogs;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;

import il.co.bensavit.beep.audio.PcmWavRecorder;
import il.co.bensavit.beep.ui.dialogs.AudioRecordDialogFragment.AudioState;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class AudioRecordDialogFragmentLogicTest {

    @Rule
    public final TemporaryFolder tempFolder = new TemporaryFolder();

    @Test
    public void isValidAudioFile_requiresNonEmptyDataAndWavPayloadBeyond44ByteHeader() throws IOException {
        assertFalse(AudioRecordDialogFragment.isValidAudioFile(null));
        assertFalse(AudioRecordDialogFragment.isValidAudioFile(new File(tempFolder.getRoot(), "missing.wav")));

        File emptyWav = tempFolder.newFile("empty.wav");
        assertFalse(AudioRecordDialogFragment.isValidAudioFile(emptyWav));

        File headerOnlyWav = tempFolder.newFile("header_only.WAV");
        try (FileOutputStream fos = new FileOutputStream(headerOnlyWav)) {
            fos.write(new byte[PcmWavRecorder.WAV_HEADER_SIZE]);
        }
        assertFalse(AudioRecordDialogFragment.isValidAudioFile(headerOnlyWav));

        File validWav = tempFolder.newFile("valid.wav");
        try (FileOutputStream fos = new FileOutputStream(validWav)) {
            fos.write(new byte[PcmWavRecorder.WAV_HEADER_SIZE + 2]);
        }
        assertTrue(AudioRecordDialogFragment.isValidAudioFile(validWav));

        File emptyCompressed = tempFolder.newFile("empty.m4a");
        assertFalse(AudioRecordDialogFragment.isValidAudioFile(emptyCompressed));

        File validCompressed = tempFolder.newFile("voice.m4a");
        try (FileOutputStream fos = new FileOutputStream(validCompressed)) {
            fos.write(new byte[] {1, 2, 3, 4});
        }
        assertTrue(AudioRecordDialogFragment.isValidAudioFile(validCompressed));
    }

    @Test
    public void clampPlaybackPosition_clampsWithinValidDurationRange() {
        assertEquals(0, AudioRecordDialogFragment.clampPlaybackPosition(0, 10000));
        assertEquals(4500, AudioRecordDialogFragment.clampPlaybackPosition(4500, 10000));
        assertEquals(10000, AudioRecordDialogFragment.clampPlaybackPosition(10000, 10000));
        assertEquals(10000, AudioRecordDialogFragment.clampPlaybackPosition(15000, 10000));
    }

    @Test
    public void clampPlaybackPosition_negativePositionOrNonPositiveDuration_returnsZero() {
        assertEquals(0, AudioRecordDialogFragment.clampPlaybackPosition(-500, 10000));
        assertEquals(0, AudioRecordDialogFragment.clampPlaybackPosition(3000, 0));
        assertEquals(0, AudioRecordDialogFragment.clampPlaybackPosition(3000, -1));
    }

    @Test
    public void shouldSampleLivePlayerPosition_onlyTrueWhenPlayingWithoutPendingSeek() {
        assertTrue(AudioRecordDialogFragment.shouldSampleLivePlayerPosition(AudioState.PLAYING, false));
        assertFalse(AudioRecordDialogFragment.shouldSampleLivePlayerPosition(AudioState.PLAYING, true));
        assertFalse(AudioRecordDialogFragment.shouldSampleLivePlayerPosition(AudioState.PAUSED, false));
        assertFalse(AudioRecordDialogFragment.shouldSampleLivePlayerPosition(AudioState.PAUSED, true));
        assertFalse(AudioRecordDialogFragment.shouldSampleLivePlayerPosition(AudioState.RECORDING, false));
        assertFalse(AudioRecordDialogFragment.shouldSampleLivePlayerPosition(AudioState.RECORDING, true));
    }

    @Test
    public void resolveEffectivePlaybackPositionMs_returnsLivePositionOnlyWhenPlayingAndNotSeeking() {
        assertEquals(
                6200,
                AudioRecordDialogFragment.resolveEffectivePlaybackPositionMs(
                        AudioState.PLAYING, false, true, 6200, 1500
                )
        );
        assertEquals(
                8000,
                AudioRecordDialogFragment.resolveEffectivePlaybackPositionMs(
                        AudioState.PLAYING, true, true, 3000, 8000
                )
        );
        assertEquals(
                7500,
                AudioRecordDialogFragment.resolveEffectivePlaybackPositionMs(
                        AudioState.PAUSED, true, true, 0, 7500
                )
        );
        assertEquals(
                7500,
                AudioRecordDialogFragment.resolveEffectivePlaybackPositionMs(
                        AudioState.PAUSED, false, true, 0, 7500
                )
        );
        assertEquals(
                4000,
                AudioRecordDialogFragment.resolveEffectivePlaybackPositionMs(
                        AudioState.PLAYING, false, false, 9000, 4000
                )
        );
        assertEquals(
                0,
                AudioRecordDialogFragment.resolveEffectivePlaybackPositionMs(
                        AudioState.PLAYING, false, true, -250, 4000
                )
        );
        assertEquals(
                0,
                AudioRecordDialogFragment.resolveEffectivePlaybackPositionMs(
                        AudioState.PAUSED, false, false, 0, -100
                )
        );
    }

    @Test
    public void shouldRewindBeforePlay_returnsTrueOnlyWhenAtOrBeyondPositiveDuration() {
        assertFalse(AudioRecordDialogFragment.shouldRewindBeforePlay(0, 10000));
        assertFalse(AudioRecordDialogFragment.shouldRewindBeforePlay(9999, 10000));
        assertTrue(AudioRecordDialogFragment.shouldRewindBeforePlay(10000, 10000));
        assertTrue(AudioRecordDialogFragment.shouldRewindBeforePlay(12000, 10000));
        assertFalse(AudioRecordDialogFragment.shouldRewindBeforePlay(0, 0));
        assertFalse(AudioRecordDialogFragment.shouldRewindBeforePlay(5000, 0));
        assertFalse(AudioRecordDialogFragment.shouldRewindBeforePlay(5000, -1));
    }

    @Test
    public void resolveBareState_imageFileDependsOnlyOnGeminiConfiguration() {
        assertFalse(AudioRecordDialogFragment.resolveBareState(true, true, true));
        assertFalse(AudioRecordDialogFragment.resolveBareState(true, true, false));
        assertTrue(AudioRecordDialogFragment.resolveBareState(true, false, true));
        assertTrue(AudioRecordDialogFragment.resolveBareState(true, false, false));
    }

    @Test
    public void resolveBareState_nonImageFileDelegatesToViewModelBareState() {
        assertTrue(AudioRecordDialogFragment.resolveBareState(false, true, true));
        assertFalse(AudioRecordDialogFragment.resolveBareState(false, true, false));
        assertTrue(AudioRecordDialogFragment.resolveBareState(false, false, true));
        assertFalse(AudioRecordDialogFragment.resolveBareState(false, false, false));
    }

    @Test
    public void requiresGeminiEngine_returnsTrueOnlyForImageAndTextFiles() {
        assertFalse(AudioRecordDialogFragment.requiresGeminiEngine(null));
        assertFalse(AudioRecordDialogFragment.requiresGeminiEngine(new File("clip.wav")));
        assertFalse(AudioRecordDialogFragment.requiresGeminiEngine(new File("video.mp4")));
        assertTrue(AudioRecordDialogFragment.requiresGeminiEngine(new File("scan.png")));
        assertTrue(AudioRecordDialogFragment.requiresGeminiEngine(new File("photo.JPG")));
        assertTrue(AudioRecordDialogFragment.requiresGeminiEngine(new File("notes.txt")));
        assertTrue(AudioRecordDialogFragment.requiresGeminiEngine(new File("README.MD")));
        assertTrue(AudioRecordDialogFragment.requiresGeminiEngine(new File("report.json")));
    }
}
