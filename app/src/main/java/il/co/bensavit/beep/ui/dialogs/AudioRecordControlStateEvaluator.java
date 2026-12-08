package il.co.bensavit.beep.ui.dialogs;

import androidx.annotation.NonNull;
import il.co.bensavit.beep.ui.dialogs.AudioRecordDialogFragment.AudioState;

/**
 * Pure functional evaluator for calculating play/record dialog UI control enablement states.
 * Free from Android UI framework dependencies for direct JVM unit testing.
 */
public final class AudioRecordControlStateEvaluator {

    private AudioRecordControlStateEvaluator() {
        // Utility class
    }

    public static final class ControlState {
        public final boolean isRecordEnabled;
        public final boolean isPlayEnabled;
        public final boolean isRewindBackEnabled;
        public final boolean isRewindForwardEnabled;
        public final boolean isPlayIconPause;

        public ControlState(
                boolean isRecordEnabled,
                boolean isPlayEnabled,
                boolean isRewindBackEnabled,
                boolean isRewindForwardEnabled,
                boolean isPlayIconPause
        ) {
            this.isRecordEnabled = isRecordEnabled;
            this.isPlayEnabled = isPlayEnabled;
            this.isRewindBackEnabled = isRewindBackEnabled;
            this.isRewindForwardEnabled = isRewindForwardEnabled;
            this.isPlayIconPause = isPlayIconPause;
        }
    }

    @NonNull
    public static ControlState evaluate(
            @NonNull AudioState state,
            boolean hasAudioFile,
            long currentPosMs,
            long durationMs,
            boolean isTranscribing,
            boolean isStitching
    ) {
        if (isTranscribing || isStitching) {
            return new ControlState(false, false, false, false, false);
        }

        boolean canSeekBack = hasAudioFile && currentPosMs > 0;
        boolean canSeekForward = hasAudioFile && durationMs > 0 && currentPosMs < durationMs;

        switch (state) {
            case PLAYING:
                return new ControlState(
                        false,             // Record disabled while playing (must pause first)
                        true,              // Play enabled (shows Pause icon to pause)
                        canSeekBack,
                        canSeekForward,
                        true               // Show pause icon
                );

            case RECORDING:
                return new ControlState(
                        false,             // Record button disabled while recording
                        true,              // Play button enabled (acts as stop/pause)
                        false,             // Rewind back disabled while recording
                        false,             // Rewind forward disabled while recording
                        true               // Show pause/stop icon on play button
                );

            case PAUSED:
            case SEEKING_BACK:
            case SEEKING_FORWARD:
            default:
                return new ControlState(
                        true,              // Record enabled when paused
                        hasAudioFile,      // Play enabled only if valid audio file exists
                        canSeekBack,
                        canSeekForward,
                        false              // Show play icon
                );
        }
    }
}
