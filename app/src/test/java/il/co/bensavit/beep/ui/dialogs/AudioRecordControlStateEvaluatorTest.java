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
        assertFalse(state.isPlayEnabled);
        assertFalse(state.isRewindBackEnabled);
        assertFalse(state.isRewindForwardEnabled);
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
    public void evaluate_nullState_whileTranscribing_showsTranscribingNoticeOnlyWhenBlocked() {
        ControlState unrelatedPlayerState = AudioRecordControlStateEvaluator.evaluate(
                null, true, true, 5000, 10000, false, AppExecutionState.TRANSCRIBING
        );

        assertFalse(unrelatedPlayerState.isRecordVisible);
        assertFalse(unrelatedPlayerState.isResetVisible);
        assertFalse(unrelatedPlayerState.isRecordEnabled);
        assertFalse(unrelatedPlayerState.isResetEnabled);
        assertFalse(unrelatedPlayerState.isPlayEnabled);
        assertFalse(unrelatedPlayerState.isRewindBackEnabled);
        assertFalse(unrelatedPlayerState.isRewindForwardEnabled);
        assertFalse(unrelatedPlayerState.isPlayIconPause);
        assertFalse(unrelatedPlayerState.isTranscribeEnabled);
        assertFalse(unrelatedPlayerState.isTranscribingNoticeVisible);

        ControlState sameFilePlayerState = AudioRecordControlStateEvaluator.evaluate(
                null, true, true, 5000, 10000, true, AppExecutionState.TRANSCRIBING
        );
        assertTrue(sameFilePlayerState.isTranscribingNoticeVisible);

        ControlState recorderState = AudioRecordControlStateEvaluator.evaluate(
                null, false, true, 5000, 10000, false, AppExecutionState.TRANSCRIBING
        );
        assertTrue(recorderState.isTranscribingNoticeVisible);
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

    @Test
    public void evaluate_playerMode_unrelatedAudio_pausedWhileTranscribing_enablesPlaybackSeekingAndTranscribe() {
        ControlState state = AudioRecordControlStateEvaluator.evaluate(
                AudioRecordControlStateEvaluator.EvaluationContext.builder()
                        .setState(AudioState.PAUSED)
                        .setReadOnlyPlayback(true)
                        .setHasTargetFile(true)
                        .setCurrentPosMs(5000)
                        .setDurationMs(10000)
                        .setFileBeingTranscribed(false)
                        .setExecutionState(AppExecutionState.TRANSCRIBING)
                        .setAudioFile(true)
                        .build()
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
    public void evaluate_playerMode_unrelatedAudio_playingWhileTranscribing_enablesPauseAndSeeking_disablesTranscribe() {
        ControlState state = AudioRecordControlStateEvaluator.evaluate(
                AudioRecordControlStateEvaluator.EvaluationContext.builder()
                        .setState(AudioState.PLAYING)
                        .setReadOnlyPlayback(true)
                        .setHasTargetFile(true)
                        .setCurrentPosMs(5000)
                        .setDurationMs(10000)
                        .setFileBeingTranscribed(false)
                        .setExecutionState(AppExecutionState.TRANSCRIBING)
                        .setAudioFile(true)
                        .build()
        );

        assertFalse(state.isRecordVisible);
        assertFalse(state.isResetVisible);
        assertTrue(state.isPlayEnabled);
        assertTrue(state.isPlayIconPause);
        assertTrue(state.isRewindBackEnabled);
        assertTrue(state.isRewindForwardEnabled);
        assertFalse(state.isTranscribeEnabled);
        assertFalse(state.isTranscribingNoticeVisible);
    }

    @Test
    public void evaluate_playerMode_unrelatedAudio_bareStateWhileTranscribing_enablesSetupAndTranscribeWithNotice() {
        ControlState state = AudioRecordControlStateEvaluator.evaluate(
                AudioRecordControlStateEvaluator.EvaluationContext.builder()
                        .setState(AudioState.PAUSED)
                        .setReadOnlyPlayback(true)
                        .setHasTargetFile(true)
                        .setCurrentPosMs(2000)
                        .setDurationMs(10000)
                        .setFileBeingTranscribed(false)
                        .setExecutionState(AppExecutionState.TRANSCRIBING)
                        .setBareState(true)
                        .setAudioFile(true)
                        .build()
        );

        assertTrue(state.isPlayEnabled);
        assertTrue(state.isTranscribeEnabled);
        assertEquals(R.string.button_setup_and_transcribe, state.positiveButtonTextRes);
        assertTrue(state.isBareStateNoticeVisible);
        assertFalse(state.isTranscribingNoticeVisible);
    }

    @Test
    public void evaluate_playerMode_unrelatedImage_whileTranscribing_disablesPlayAndEnablesDescribe() {
        ControlState configuredState = AudioRecordControlStateEvaluator.evaluate(
                AudioRecordControlStateEvaluator.EvaluationContext.builder()
                        .setState(AudioState.PAUSED)
                        .setReadOnlyPlayback(true)
                        .setHasTargetFile(true)
                        .setFileBeingTranscribed(false)
                        .setExecutionState(AppExecutionState.TRANSCRIBING)
                        .setBareState(false)
                        .setImageFile(true)
                        .build()
        );

        assertFalse(configuredState.isPlayEnabled);
        assertTrue(configuredState.isTranscribeEnabled);
        assertEquals(R.string.button_describe, configuredState.positiveButtonTextRes);
        assertFalse(configuredState.isTranscribingNoticeVisible);

        ControlState bareState = AudioRecordControlStateEvaluator.evaluate(
                AudioRecordControlStateEvaluator.EvaluationContext.builder()
                        .setState(AudioState.PAUSED)
                        .setReadOnlyPlayback(true)
                        .setHasTargetFile(true)
                        .setFileBeingTranscribed(false)
                        .setExecutionState(AppExecutionState.TRANSCRIBING)
                        .setBareState(true)
                        .setImageFile(true)
                        .build()
        );

        assertFalse(bareState.isPlayEnabled);
        assertTrue(bareState.isTranscribeEnabled);
        assertEquals(R.string.button_setup_and_describe, bareState.positiveButtonTextRes);
        assertFalse(bareState.isTranscribingNoticeVisible);
    }

    @Test
    public void evaluate_playerMode_sameFileBeingTranscribed_whileTranscribing_disablesAllControlsAndShowsNotice() {
        ControlState pausedState = AudioRecordControlStateEvaluator.evaluate(
                AudioRecordControlStateEvaluator.EvaluationContext.builder()
                        .setState(AudioState.PAUSED)
                        .setReadOnlyPlayback(true)
                        .setHasTargetFile(true)
                        .setCurrentPosMs(5000)
                        .setDurationMs(10000)
                        .setFileBeingTranscribed(true)
                        .setExecutionState(AppExecutionState.TRANSCRIBING)
                        .setBareState(true)
                        .setAudioFile(true)
                        .build()
        );

        assertFalse(pausedState.isPlayEnabled);
        assertFalse(pausedState.isRewindBackEnabled);
        assertFalse(pausedState.isRewindForwardEnabled);
        assertFalse(pausedState.isTranscribeEnabled);
        assertTrue(pausedState.isTranscribingNoticeVisible);
        assertFalse(pausedState.isBareStateNoticeVisible);
    }

    @Test
    public void evaluate_playerMode_recordingOrNullExecutionState_disablesTranscribe() {
        ControlState recordingState = AudioRecordControlStateEvaluator.evaluate(
                AudioRecordControlStateEvaluator.EvaluationContext.builder()
                        .setState(AudioState.PAUSED)
                        .setReadOnlyPlayback(true)
                        .setHasTargetFile(true)
                        .setCurrentPosMs(5000)
                        .setDurationMs(10000)
                        .setFileBeingTranscribed(false)
                        .setExecutionState(AppExecutionState.RECORDING)
                        .setAudioFile(true)
                        .build()
        );

        assertFalse(recordingState.isPlayEnabled);
        assertFalse(recordingState.isRewindBackEnabled);
        assertFalse(recordingState.isRewindForwardEnabled);
        assertFalse(recordingState.isTranscribeEnabled);
        assertFalse(recordingState.isTranscribingNoticeVisible);

        ControlState nullState = AudioRecordControlStateEvaluator.evaluate(
                AudioRecordControlStateEvaluator.EvaluationContext.builder()
                        .setState(AudioState.PAUSED)
                        .setReadOnlyPlayback(true)
                        .setHasTargetFile(true)
                        .setCurrentPosMs(5000)
                        .setDurationMs(10000)
                        .setFileBeingTranscribed(false)
                        .setExecutionState(null)
                        .setAudioFile(true)
                        .build()
        );

        assertTrue(nullState.isPlayEnabled);
        assertTrue(nullState.isRewindBackEnabled);
        assertTrue(nullState.isRewindForwardEnabled);
        assertFalse(nullState.isTranscribeEnabled);
        assertFalse(nullState.isTranscribingNoticeVisible);
    }
}
