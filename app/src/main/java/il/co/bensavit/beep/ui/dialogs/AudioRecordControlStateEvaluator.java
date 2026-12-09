package il.co.bensavit.beep.ui.dialogs;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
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
        boolean showRecorderControls = !isReadOnlyPlayback;
        boolean isTranscribing = isFileBeingTranscribed || executionState == AppExecutionState.TRANSCRIBING;
        boolean isExecutionIdle = executionState == AppExecutionState.IDLE;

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
                    isTranscribing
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
                        true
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
                    true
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
                        false
                );

            case RECORDING:
                if (!showRecorderControls) {
                    return new ControlState(false, false, false, false, false, false, false, false, false, false);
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
                        false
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
                        false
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
                        false
                );
        }
    }
}
