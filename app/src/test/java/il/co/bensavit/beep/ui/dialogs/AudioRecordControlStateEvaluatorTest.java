package il.co.bensavit.beep.ui.dialogs;

import il.co.bensavit.beep.ui.dialogs.AudioRecordControlStateEvaluator.ControlState;
import il.co.bensavit.beep.ui.dialogs.AudioRecordDialogFragment.AudioState;
import org.junit.Test;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class AudioRecordControlStateEvaluatorTest {

    @Test
    public void evaluate_transcribing_disablesAllControls() {
        ControlState state = AudioRecordControlStateEvaluator.evaluate(
                AudioState.PAUSED, true, 1000, 5000, true, false
        );

        assertFalse(state.isRecordEnabled);
        assertFalse(state.isPlayEnabled);
        assertFalse(state.isRewindBackEnabled);
        assertFalse(state.isRewindForwardEnabled);
        assertFalse(state.isPlayIconPause);
    }

    @Test
    public void evaluate_stitching_disablesAllControls() {
        ControlState state = AudioRecordControlStateEvaluator.evaluate(
                AudioState.PAUSED, true, 1000, 5000, false, true
        );

        assertFalse(state.isRecordEnabled);
        assertFalse(state.isPlayEnabled);
        assertFalse(state.isRewindBackEnabled);
        assertFalse(state.isRewindForwardEnabled);
        assertFalse(state.isPlayIconPause);
    }

    @Test
    public void evaluate_paused_noAudioFile_enablesRecordOnly() {
        ControlState state = AudioRecordControlStateEvaluator.evaluate(
                AudioState.PAUSED, false, 0, 0, false, false
        );

        assertTrue(state.isRecordEnabled);
        assertFalse(state.isPlayEnabled);
        assertFalse(state.isRewindBackEnabled);
        assertFalse(state.isRewindForwardEnabled);
        assertFalse(state.isPlayIconPause);
    }

    @Test
    public void evaluate_paused_withAudioFile_atStart_enablesRecordPlayForward() {
        ControlState state = AudioRecordControlStateEvaluator.evaluate(
                AudioState.PAUSED, true, 0, 10000, false, false
        );

        assertTrue(state.isRecordEnabled);
        assertTrue(state.isPlayEnabled);
        assertFalse(state.isRewindBackEnabled);
        assertTrue(state.isRewindForwardEnabled);
        assertFalse(state.isPlayIconPause);
    }

    @Test
    public void evaluate_paused_withAudioFile_inMiddle_enablesAllControls() {
        ControlState state = AudioRecordControlStateEvaluator.evaluate(
                AudioState.PAUSED, true, 5000, 10000, false, false
        );

        assertTrue(state.isRecordEnabled);
        assertTrue(state.isPlayEnabled);
        assertTrue(state.isRewindBackEnabled);
        assertTrue(state.isRewindForwardEnabled);
        assertFalse(state.isPlayIconPause);
    }

    @Test
    public void evaluate_paused_withAudioFile_atEnd_disablesForward() {
        ControlState state = AudioRecordControlStateEvaluator.evaluate(
                AudioState.PAUSED, true, 10000, 10000, false, false
        );

        assertTrue(state.isRecordEnabled);
        assertTrue(state.isPlayEnabled);
        assertTrue(state.isRewindBackEnabled);
        assertFalse(state.isRewindForwardEnabled);
        assertFalse(state.isPlayIconPause);
    }

    @Test
    public void evaluate_playing_disablesRecord_enablesPauseAndSeeking() {
        ControlState state = AudioRecordControlStateEvaluator.evaluate(
                AudioState.PLAYING, true, 2000, 10000, false, false
        );

        assertFalse(state.isRecordEnabled);
        assertTrue(state.isPlayEnabled);
        assertTrue(state.isRewindBackEnabled);
        assertTrue(state.isRewindForwardEnabled);
        assertTrue(state.isPlayIconPause);
    }

    @Test
    public void evaluate_recording_disablesRecordAndSeeking_enablesPlayAsStop() {
        ControlState state = AudioRecordControlStateEvaluator.evaluate(
                AudioState.RECORDING, true, 0, 0, false, false
        );

        assertFalse(state.isRecordEnabled);
        assertTrue(state.isPlayEnabled);
        assertFalse(state.isRewindBackEnabled);
        assertFalse(state.isRewindForwardEnabled);
        assertTrue(state.isPlayIconPause);
    }
}
