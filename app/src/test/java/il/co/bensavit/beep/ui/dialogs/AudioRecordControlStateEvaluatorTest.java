package il.co.bensavit.beep.ui.dialogs;

import il.co.bensavit.beep.R;
import il.co.bensavit.beep.data.AppExecutionState;
import il.co.bensavit.beep.ui.dialogs.AudioRecordControlStateEvaluator.ControlState;
import il.co.bensavit.beep.ui.dialogs.AudioRecordDialogFragment.AudioState;
import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class AudioRecordControlStateEvaluatorTest {

    @Test
    public void evaluate_recorderMode_transcribingExecutionState_disablesAllControls() {
        ControlState state = AudioRecordControlStateEvaluator.evaluate(
                AudioState.PAUSED, false, true, 1000, 5000, false, AppExecutionState.TRANSCRIBING
        );

        assertTrue(state.isRecordVisible);
        assertTrue(state.isResetVisible);
        assertFalse(state.isRecordEnabled);
        assertFalse(state.isResetEnabled);
        assertFalse(state.isPlayEnabled);
        assertFalse(state.isRewindBackEnabled);
        assertFalse(state.isRewindForwardEnabled);
        assertFalse(state.isPlayIconPause);
        assertFalse(state.isTranscribeEnabled);
        assertTrue(state.isTranscribingNoticeVisible);
    }

    @Test
    public void evaluate_playerMode_fileBeingTranscribed_hidesRecorderControlsAndDisablesPlayback() {
        ControlState state = AudioRecordControlStateEvaluator.evaluate(
                AudioState.PAUSED, true, true, 1000, 5000, true, AppExecutionState.IDLE
        );

        assertFalse(state.isRecordVisible);
        assertFalse(state.isResetVisible);
        assertFalse(state.isRecordEnabled);
        assertFalse(state.isResetEnabled);
        assertFalse(state.isPlayEnabled);
        assertFalse(state.isRewindBackEnabled);
        assertFalse(state.isRewindForwardEnabled);
        assertFalse(state.isPlayIconPause);
        assertFalse(state.isTranscribeEnabled);
        assertTrue(state.isTranscribingNoticeVisible);
    }

    @Test
    public void evaluate_recorderMode_paused_noAudioFile_enablesRecordOnly() {
        ControlState state = AudioRecordControlStateEvaluator.evaluate(
                AudioState.PAUSED, false, false, 0, 0, false, AppExecutionState.IDLE
        );

        assertTrue(state.isRecordVisible);
        assertTrue(state.isResetVisible);
        assertTrue(state.isRecordEnabled);
        assertFalse(state.isResetEnabled);
        assertFalse(state.isPlayEnabled);
        assertFalse(state.isRewindBackEnabled);
        assertFalse(state.isRewindForwardEnabled);
        assertFalse(state.isPlayIconPause);
        assertFalse(state.isTranscribeEnabled);
        assertFalse(state.isTranscribingNoticeVisible);
    }

    @Test
    public void evaluate_recorderMode_paused_withAudioFile_atStart_enablesRecordResetPlayForwardAndTranscribe() {
        ControlState state = AudioRecordControlStateEvaluator.evaluate(
                AudioState.PAUSED, false, true, 0, 10000, false, AppExecutionState.IDLE
        );

        assertTrue(state.isRecordVisible);
        assertTrue(state.isResetVisible);
        assertTrue(state.isRecordEnabled);
        assertTrue(state.isResetEnabled);
        assertTrue(state.isPlayEnabled);
        assertFalse(state.isRewindBackEnabled);
        assertTrue(state.isRewindForwardEnabled);
        assertFalse(state.isPlayIconPause);
        assertTrue(state.isTranscribeEnabled);
        assertFalse(state.isTranscribingNoticeVisible);
    }

    @Test
    public void evaluate_recorderMode_paused_withAudioFile_inMiddle_enablesAllControls() {
        ControlState state = AudioRecordControlStateEvaluator.evaluate(
                AudioState.PAUSED, false, true, 5000, 10000, false, AppExecutionState.IDLE
        );

        assertTrue(state.isRecordVisible);
        assertTrue(state.isResetVisible);
        assertTrue(state.isRecordEnabled);
        assertTrue(state.isResetEnabled);
        assertTrue(state.isPlayEnabled);
        assertTrue(state.isRewindBackEnabled);
        assertTrue(state.isRewindForwardEnabled);
        assertFalse(state.isPlayIconPause);
        assertTrue(state.isTranscribeEnabled);
        assertFalse(state.isTranscribingNoticeVisible);
    }

    @Test
    public void evaluate_recorderMode_paused_withAudioFile_atEnd_disablesForward() {
        ControlState state = AudioRecordControlStateEvaluator.evaluate(
                AudioState.PAUSED, false, true, 10000, 10000, false, AppExecutionState.IDLE
        );

        assertTrue(state.isRecordVisible);
        assertTrue(state.isResetVisible);
        assertTrue(state.isRecordEnabled);
        assertTrue(state.isResetEnabled);
        assertTrue(state.isPlayEnabled);
        assertTrue(state.isRewindBackEnabled);
        assertFalse(state.isRewindForwardEnabled);
        assertFalse(state.isPlayIconPause);
        assertTrue(state.isTranscribeEnabled);
        assertFalse(state.isTranscribingNoticeVisible);
    }

    @Test
    public void evaluate_playerMode_paused_withAudioFile_hidesRecordAndReset_enablesPlaybackAndTranscribe() {
        ControlState state = AudioRecordControlStateEvaluator.evaluate(
                AudioState.PAUSED, true, true, 5000, 10000, false, AppExecutionState.IDLE
        );

        assertFalse(state.isRecordVisible);
        assertFalse(state.isResetVisible);
        assertFalse(state.isRecordEnabled);
        assertFalse(state.isResetEnabled);
        assertTrue(state.isPlayEnabled);
        assertTrue(state.isRewindBackEnabled);
        assertTrue(state.isRewindForwardEnabled);
        assertFalse(state.isPlayIconPause);
        assertTrue(state.isTranscribeEnabled);
        assertFalse(state.isTranscribingNoticeVisible);
    }

    @Test
    public void evaluate_playerMode_paused_noAudioFile_disablesPlaybackAndTranscribe() {
        ControlState state = AudioRecordControlStateEvaluator.evaluate(
                AudioState.PAUSED, true, false, 0, 0, false, AppExecutionState.IDLE
        );

        assertFalse(state.isRecordVisible);
        assertFalse(state.isResetVisible);
        assertFalse(state.isRecordEnabled);
        assertFalse(state.isResetEnabled);
        assertFalse(state.isPlayEnabled);
        assertFalse(state.isRewindBackEnabled);
        assertFalse(state.isRewindForwardEnabled);
        assertFalse(state.isPlayIconPause);
        assertFalse(state.isTranscribeEnabled);
        assertFalse(state.isTranscribingNoticeVisible);
    }

    @Test
    public void evaluate_paused_withAudioFile_notExecutionIdle_disablesRecordResetAndTranscribe() {
        ControlState state = AudioRecordControlStateEvaluator.evaluate(
                AudioState.PAUSED, false, true, 5000, 10000, false, AppExecutionState.RECORDING
        );

        assertTrue(state.isRecordVisible);
        assertTrue(state.isResetVisible);
        assertFalse(state.isRecordEnabled);
        assertFalse(state.isResetEnabled);
        assertTrue(state.isPlayEnabled);
        assertTrue(state.isRewindBackEnabled);
        assertTrue(state.isRewindForwardEnabled);
        assertFalse(state.isPlayIconPause);
        assertFalse(state.isTranscribeEnabled);
        assertFalse(state.isTranscribingNoticeVisible);
    }

    @Test
    public void evaluate_paused_withAudioFile_nullExecutionState_disablesRecordResetAndTranscribe() {
        ControlState state = AudioRecordControlStateEvaluator.evaluate(
                AudioState.PAUSED, false, true, 5000, 10000, false, null
        );

        assertTrue(state.isRecordVisible);
        assertTrue(state.isResetVisible);
        assertFalse(state.isRecordEnabled);
        assertFalse(state.isResetEnabled);
        assertTrue(state.isPlayEnabled);
        assertTrue(state.isRewindBackEnabled);
        assertTrue(state.isRewindForwardEnabled);
        assertFalse(state.isPlayIconPause);
        assertFalse(state.isTranscribeEnabled);
        assertFalse(state.isTranscribingNoticeVisible);
    }

    @Test
    public void evaluate_recorderMode_playing_disablesRecordResetAndTranscribe_enablesPauseAndSeeking() {
        ControlState state = AudioRecordControlStateEvaluator.evaluate(
                AudioState.PLAYING, false, true, 2000, 10000, false, AppExecutionState.IDLE
        );

        assertTrue(state.isRecordVisible);
        assertTrue(state.isResetVisible);
        assertFalse(state.isRecordEnabled);
        assertFalse(state.isResetEnabled);
        assertTrue(state.isPlayEnabled);
        assertTrue(state.isRewindBackEnabled);
        assertTrue(state.isRewindForwardEnabled);
        assertTrue(state.isPlayIconPause);
        assertFalse(state.isTranscribeEnabled);
        assertFalse(state.isTranscribingNoticeVisible);
    }

    @Test
    public void evaluate_playerMode_playing_hidesRecorderControls_enablesPauseAndSeeking() {
        ControlState state = AudioRecordControlStateEvaluator.evaluate(
                AudioState.PLAYING, true, true, 2000, 10000, false, AppExecutionState.IDLE
        );

        assertFalse(state.isRecordVisible);
        assertFalse(state.isResetVisible);
        assertFalse(state.isRecordEnabled);
        assertFalse(state.isResetEnabled);
        assertTrue(state.isPlayEnabled);
        assertTrue(state.isRewindBackEnabled);
        assertTrue(state.isRewindForwardEnabled);
        assertTrue(state.isPlayIconPause);
        assertFalse(state.isTranscribeEnabled);
        assertFalse(state.isTranscribingNoticeVisible);
    }

    @Test
    public void evaluate_recorderMode_recording_disablesRecordResetSeekingAndTranscribe_enablesPlayAsPause() {
        ControlState state = AudioRecordControlStateEvaluator.evaluate(
                AudioState.RECORDING, false, true, 0, 0, false, AppExecutionState.RECORDING
        );

        assertTrue(state.isRecordVisible);
        assertTrue(state.isResetVisible);
        assertFalse(state.isRecordEnabled);
        assertFalse(state.isResetEnabled);
        assertTrue(state.isPlayEnabled);
        assertFalse(state.isRewindBackEnabled);
        assertFalse(state.isRewindForwardEnabled);
        assertTrue(state.isPlayIconPause);
        assertFalse(state.isTranscribeEnabled);
        assertFalse(state.isTranscribingNoticeVisible);
    }

    @Test
    public void evaluate_playerMode_recordingState_disablesAllControlsSafely() {
        ControlState state = AudioRecordControlStateEvaluator.evaluate(
                AudioState.RECORDING, true, true, 0, 0, false, AppExecutionState.RECORDING
        );

        assertFalse(state.isRecordVisible);
        assertFalse(state.isResetVisible);
        assertFalse(state.isRecordEnabled);
        assertFalse(state.isResetEnabled);
        assertFalse(state.isPlayEnabled);
        assertFalse(state.isRewindBackEnabled);
        assertFalse(state.isRewindForwardEnabled);
        assertFalse(state.isPlayIconPause);
        assertFalse(state.isTranscribeEnabled);
        assertFalse(state.isTranscribingNoticeVisible);
    }

    @Test
    public void evaluate_nullState_disablesAllControls() {
        ControlState state = AudioRecordControlStateEvaluator.evaluate(
                null, false, true, 5000, 10000, false, AppExecutionState.IDLE
        );

        assertTrue(state.isRecordVisible);
        assertTrue(state.isResetVisible);
        assertFalse(state.isRecordEnabled);
        assertFalse(state.isResetEnabled);
        assertFalse(state.isPlayEnabled);
        assertFalse(state.isRewindBackEnabled);
        assertFalse(state.isRewindForwardEnabled);
        assertFalse(state.isPlayIconPause);
        assertFalse(state.isTranscribeEnabled);
        assertFalse(state.isTranscribingNoticeVisible);
    }

    @Test
    public void evaluate_nullState_whileTranscribing_showsTranscribingNotice() {
        ControlState state = AudioRecordControlStateEvaluator.evaluate(
                null, true, true, 5000, 10000, false, AppExecutionState.TRANSCRIBING
        );

        assertFalse(state.isRecordVisible);
        assertFalse(state.isResetVisible);
        assertFalse(state.isRecordEnabled);
        assertFalse(state.isResetEnabled);
        assertFalse(state.isPlayEnabled);
        assertFalse(state.isRewindBackEnabled);
        assertFalse(state.isRewindForwardEnabled);
        assertFalse(state.isPlayIconPause);
        assertFalse(state.isTranscribeEnabled);
        assertTrue(state.isTranscribingNoticeVisible);
    }

    @Test
    public void evaluate_recording_whileExecutionTranscribing_keepsPauseEnabledAndShowsNotice() {
        ControlState state = AudioRecordControlStateEvaluator.evaluate(
                AudioState.RECORDING, false, true, 0, 0, false, AppExecutionState.TRANSCRIBING
        );

        assertTrue(state.isRecordVisible);
        assertTrue(state.isResetVisible);
        assertFalse(state.isRecordEnabled);
        assertFalse(state.isResetEnabled);
        assertTrue(state.isPlayEnabled);
        assertFalse(state.isRewindBackEnabled);
        assertFalse(state.isRewindForwardEnabled);
        assertTrue(state.isPlayIconPause);
        assertFalse(state.isTranscribeEnabled);
        assertTrue(state.isTranscribingNoticeVisible);
    }

    @Test
    public void evaluate_playing_whileExecutionTranscribing_disablesAllControlsAndShowsNotice() {
        ControlState state = AudioRecordControlStateEvaluator.evaluate(
                AudioState.PLAYING, false, true, 2000, 10000, false, AppExecutionState.TRANSCRIBING
        );

        assertTrue(state.isRecordVisible);
        assertTrue(state.isResetVisible);
        assertFalse(state.isRecordEnabled);
        assertFalse(state.isResetEnabled);
        assertFalse(state.isPlayEnabled);
        assertFalse(state.isRewindBackEnabled);
        assertFalse(state.isRewindForwardEnabled);
        assertFalse(state.isPlayIconPause);
        assertFalse(state.isTranscribeEnabled);
        assertTrue(state.isTranscribingNoticeVisible);
    }

    @Test
    public void evaluate_bareState_true_returnsSetupAndTranscribeStringRes_andShowsNotice() {
        ControlState state = AudioRecordControlStateEvaluator.evaluate(
                AudioState.PAUSED, false, true, 5000, 10000, false, AppExecutionState.IDLE, true
        );

        assertTrue(state.isPlayEnabled);
        assertTrue(state.isRecordEnabled);
        assertTrue(state.isTranscribeEnabled);
        assertEquals(R.string.button_setup_and_transcribe, state.positiveButtonTextRes);
        assertTrue(state.isBareStateNoticeVisible);
    }

    @Test
    public void evaluate_bareState_false_returnsTranscribeStringRes_andHidesNotice() {
        ControlState state = AudioRecordControlStateEvaluator.evaluate(
                AudioState.PAUSED, false, true, 5000, 10000, false, AppExecutionState.IDLE, false
        );

        assertTrue(state.isPlayEnabled);
        assertTrue(state.isRecordEnabled);
        assertTrue(state.isTranscribeEnabled);
        assertEquals(R.string.button_transcribe, state.positiveButtonTextRes);
        assertFalse(state.isBareStateNoticeVisible);
    }

    @Test
    public void evaluate_nonAudioFile_disablesPlayControl() {
        ControlState state = AudioRecordControlStateEvaluator.evaluate(
                AudioState.PAUSED, true, true, 0, 0, false, AppExecutionState.IDLE, false, false, false
        );

        assertFalse(state.isPlayEnabled);
        assertFalse(state.isRewindBackEnabled);
        assertFalse(state.isRewindForwardEnabled);
        assertTrue(state.isTranscribeEnabled);
        assertEquals(R.string.button_transcribe, state.positiveButtonTextRes);
    }

    @Test
    public void evaluate_imageFile_changesTranscribeLabelToDescribe_andDisablesPlayControl() {
        ControlState state = AudioRecordControlStateEvaluator.evaluate(
                AudioState.PAUSED, true, true, 0, 0, false, AppExecutionState.IDLE, false, false, true
        );

        assertFalse(state.isPlayEnabled);
        assertFalse(state.isRewindBackEnabled);
        assertFalse(state.isRewindForwardEnabled);
        assertTrue(state.isTranscribeEnabled);
        assertEquals(R.string.button_describe, state.positiveButtonTextRes);
    }

    @Test
    public void evaluate_imageFile_bareState_changesTranscribeLabelToSetupAndDescribe() {
        ControlState state = AudioRecordControlStateEvaluator.evaluate(
                AudioState.PAUSED, true, true, 0, 0, false, AppExecutionState.IDLE, true, false, true
        );

        assertFalse(state.isPlayEnabled);
        assertTrue(state.isTranscribeEnabled);
        assertEquals(R.string.button_setup_and_describe, state.positiveButtonTextRes);
        assertFalse(state.isBareStateNoticeVisible);
    }

    @Test
    public void evaluate_withEvaluationContext_correctlyEvaluatesImageFileState() {
        AudioRecordControlStateEvaluator.EvaluationContext context = AudioRecordControlStateEvaluator.EvaluationContext.builder()
                .setState(AudioState.PAUSED)
                .setReadOnlyPlayback(true)
                .setHasTargetFile(true)
                .setCurrentPosMs(0)
                .setDurationMs(0)
                .setFileBeingTranscribed(false)
                .setExecutionState(AppExecutionState.IDLE)
                .setBareState(true)
                .setAudioFile(false)
                .setImageFile(true)
                .build();

        ControlState state = AudioRecordControlStateEvaluator.evaluate(context);

        assertFalse(state.isPlayEnabled);
        assertTrue(state.isTranscribeEnabled);
        assertEquals(R.string.button_setup_and_describe, state.positiveButtonTextRes);
        assertFalse(state.isBareStateNoticeVisible);
    }

    @Test
    public void builder_setImageFileTrue_automaticallyClearsAudioFile() {
        AudioRecordControlStateEvaluator.EvaluationContext context = AudioRecordControlStateEvaluator.EvaluationContext.builder()
                .setImageFile(true)
                .build();

        assertTrue(context.isImageFile);
        assertFalse(context.isAudioFile);
    }

    @Test
    public void builder_setAudioFileTrue_automaticallyClearsImageFile() {
        AudioRecordControlStateEvaluator.EvaluationContext context = AudioRecordControlStateEvaluator.EvaluationContext.builder()
                .setImageFile(true)
                .setAudioFile(true)
                .build();

        assertFalse(context.isImageFile);
        assertTrue(context.isAudioFile);
    }

    @Test
    public void evaluate_isTimerVisible_trueForAudioFileOrRecording_falseForImageFile() {
        AudioRecordControlStateEvaluator.EvaluationContext audioContext = AudioRecordControlStateEvaluator.EvaluationContext.builder()
                .setState(AudioState.PAUSED)
                .setAudioFile(true)
                .build();
        assertTrue(AudioRecordControlStateEvaluator.evaluate(audioContext).isTimerVisible);

        AudioRecordControlStateEvaluator.EvaluationContext imageContext = AudioRecordControlStateEvaluator.EvaluationContext.builder()
                .setState(AudioState.PAUSED)
                .setImageFile(true)
                .build();
        assertFalse(AudioRecordControlStateEvaluator.evaluate(imageContext).isTimerVisible);

        AudioRecordControlStateEvaluator.EvaluationContext recordingContext = AudioRecordControlStateEvaluator.EvaluationContext.builder()
                .setState(AudioState.RECORDING)
                .setAudioFile(false)
                .build();
        assertTrue(AudioRecordControlStateEvaluator.evaluate(recordingContext).isTimerVisible);
    }

    @Test
    public void evaluate_isTimerVisible_trueForRecorderMode_evenWhenPausedAndNoFileYet() {
        AudioRecordControlStateEvaluator.EvaluationContext context = AudioRecordControlStateEvaluator.EvaluationContext.builder()
                .setState(AudioState.PAUSED)
                .setReadOnlyPlayback(false)
                .setHasTargetFile(false)
                .setAudioFile(false)
                .setImageFile(false)
                .build();

        assertTrue(AudioRecordControlStateEvaluator.evaluate(context).isTimerVisible);
    }

    @Test
    public void builder_setImageFileFalse_resetsImageFile_withoutClearingAudioFileState() {
        AudioRecordControlStateEvaluator.EvaluationContext context = AudioRecordControlStateEvaluator.EvaluationContext.builder()
                .setImageFile(false)
                .build();

        assertFalse(context.isImageFile);
        assertTrue(context.isAudioFile);
    }

    @Test
    public void evaluate_imageFile_inBareState_isBareStateNoticeVisibleIsFalse() {
        AudioRecordControlStateEvaluator.EvaluationContext context = AudioRecordControlStateEvaluator.EvaluationContext.builder()
                .setState(AudioState.PAUSED)
                .setReadOnlyPlayback(true)
                .setHasTargetFile(true)
                .setBareState(true)
                .setImageFile(true)
                .build();

        assertFalse(AudioRecordControlStateEvaluator.evaluate(context).isBareStateNoticeVisible);
    }
}
