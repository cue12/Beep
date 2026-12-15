package il.co.bensavit.beep.ui.dialogs;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import il.co.bensavit.beep.R;
import il.co.bensavit.beep.data.AppExecutionState;
import il.co.bensavit.beep.ui.dialogs.AudioRecordDialogFragment.AudioState;

/**
 * Pure functional evaluator for calculating audio player / recorder dialog UI control states.
 * Free from Android UI framework dependencies for direct JVM unit testing.
 */
public final class AudioRecordControlStateEvaluator {

    private AudioRecordControlStateEvaluator() {
        // Utility class
    }

    public static final class ControlState {
        public final boolean isRecordVisible;
        public final boolean isResetVisible;
        public final boolean isRecordEnabled;
        public final boolean isResetEnabled;
        public final boolean isPlayEnabled;
        public final boolean isRewindBackEnabled;
        public final boolean isRewindForwardEnabled;
        public final boolean isPlayIconPause;
        public final boolean isTranscribeEnabled;
        public final boolean isTranscribingNoticeVisible;
        public final int positiveButtonTextRes;

        public ControlState(
                boolean isRecordVisible,
                boolean isResetVisible,
                boolean isRecordEnabled,
                boolean isResetEnabled,
                boolean isPlayEnabled,
                boolean isRewindBackEnabled,
                boolean isRewindForwardEnabled,
                boolean isPlayIconPause,
                boolean isTranscribeEnabled,
                boolean isTranscribingNoticeVisible
        ) {
            this(
                    isRecordVisible,
                    isResetVisible,
                    isRecordEnabled,
                    isResetEnabled,
                    isPlayEnabled,
                    isRewindBackEnabled,
                    isRewindForwardEnabled,
                    isPlayIconPause,
                    isTranscribeEnabled,
                    isTranscribingNoticeVisible,
                    R.string.button_transcribe
            );
        }

        public ControlState(
                boolean isRecordVisible,
                boolean isResetVisible,
                boolean isRecordEnabled,
                boolean isResetEnabled,
                boolean isPlayEnabled,
                boolean isRewindBackEnabled,
                boolean isRewindForwardEnabled,
                boolean isPlayIconPause,
                boolean isTranscribeEnabled,
                boolean isTranscribingNoticeVisible,
                int positiveButtonTextRes
        ) {
            this.isRecordVisible = isRecordVisible;
            this.isResetVisible = isResetVisible;
            this.isRecordEnabled = isRecordEnabled;
            this.isResetEnabled = isResetEnabled;
            this.isPlayEnabled = isPlayEnabled;
            this.isRewindBackEnabled = isRewindBackEnabled;
            this.isRewindForwardEnabled = isRewindForwardEnabled;
            this.isPlayIconPause = isPlayIconPause;
            this.isTranscribeEnabled = isTranscribeEnabled;
            this.isTranscribingNoticeVisible = isTranscribingNoticeVisible;
            this.positiveButtonTextRes = positiveButtonTextRes;
        }
    }

    @NonNull
    public static ControlState evaluate(
            @Nullable AudioState state,
            boolean isReadOnlyPlayback,
            boolean hasAudioFile,
            long currentPosMs,
            long durationMs,
            boolean isFileBeingTranscribed,
            @Nullable AppExecutionState executionState
    ) {
        return evaluate(
                state,
                isReadOnlyPlayback,
                hasAudioFile,
                currentPosMs,
                durationMs,
                isFileBeingTranscribed,
                executionState,
                false
        );
    }

    @NonNull
    public static ControlState evaluate(
            @Nullable AudioState state,
            boolean isReadOnlyPlayback,
            boolean hasAudioFile,
            long currentPosMs,
            long durationMs,
            boolean isFileBeingTranscribed,
            @Nullable AppExecutionState executionState,
            boolean isBareState
    ) {
        boolean showRecorderControls = !isReadOnlyPlayback;
        boolean isTranscribing = isFileBeingTranscribed || executionState == AppExecutionState.TRANSCRIBING;
        boolean isExecutionIdle = executionState == AppExecutionState.IDLE;
        int positiveTextRes = isBareState ? R.string.button_save_task : R.string.button_transcribe;

        if (state == null) {
            return new ControlState(
                    showRecorderControls,
                    showRecorderControls,
                    false,
                    false,
                    false,
                    false,
                    false,
                    false,
                    false,
                    isTranscribing,
                    positiveTextRes
            );
        }

        if (isTranscribing) {
            if (state == AudioState.RECORDING && showRecorderControls) {
                return new ControlState(
                        true,
                        true,
                        false,
                        false,
                        true,
                        false,
                        false,
                        true,
                        false,
                        true,
                        positiveTextRes
                );
            }
            return new ControlState(
                    showRecorderControls,
                    showRecorderControls,
                    false,
                    false,
                    false,
                    false,
                    false,
                    false,
                    false,
                    true,
                    positiveTextRes
            );
        }

        boolean canSeekBack = hasAudioFile && currentPosMs > 0;
        boolean canSeekForward = hasAudioFile && durationMs > 0 && currentPosMs < durationMs;

        switch (state) {
            case PLAYING:
                return new ControlState(
                        showRecorderControls,
                        showRecorderControls,
                        false,
                        false,
                        true,
                        canSeekBack,
                        canSeekForward,
                        true,
                        false,
                        false,
                        positiveTextRes
                );

            case RECORDING:
                if (!showRecorderControls) {
                    return new ControlState(false, false, false, false, false, false, false, false, false, false, positiveTextRes);
                }
                return new ControlState(
                        true,
                        true,
                        false,
                        false,
                        true,
                        false,
                        false,
                        true,
                        false,
                        false,
                        positiveTextRes
                );

            case PAUSED:
                return new ControlState(
                        showRecorderControls,
                        showRecorderControls,
                        showRecorderControls && isExecutionIdle,
                        showRecorderControls && hasAudioFile && isExecutionIdle,
                        hasAudioFile,
                        canSeekBack,
                        canSeekForward,
                        false,
                        hasAudioFile && isExecutionIdle,
                        false,
                        positiveTextRes
                );

            default:
                return new ControlState(
                        showRecorderControls,
                        showRecorderControls,
                        false,
                        false,
                        false,
                        false,
                        false,
                        false,
                        false,
                        false,
                        positiveTextRes
                );
        }
    }
}
