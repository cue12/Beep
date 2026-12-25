package il.co.bensavit.beep.ui.dialogs;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.google.errorprone.annotations.InlineMe;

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

    /**
     * Value object encapsulating all input parameters for evaluating dialog UI control states.
     */
    public static final class EvaluationContext {
        @Nullable public final AudioState state;
        public final boolean isReadOnlyPlayback;
        public final boolean hasTargetFile;
        public final long currentPosMs;
        public final long durationMs;
        public final boolean isFileBeingTranscribed;
        @Nullable public final AppExecutionState executionState;
        public final boolean isBareState;
        public final boolean isAudioFile;
        public final boolean isImageFile;

        public EvaluationContext(
                @Nullable AudioState state,
                boolean isReadOnlyPlayback,
                boolean hasTargetFile,
                long currentPosMs,
                long durationMs,
                boolean isFileBeingTranscribed,
                @Nullable AppExecutionState executionState,
                boolean isBareState,
                boolean isAudioFile,
                boolean isImageFile
        ) {
            this.state = state;
            this.isReadOnlyPlayback = isReadOnlyPlayback;
            this.hasTargetFile = hasTargetFile;
            this.currentPosMs = currentPosMs;
            this.durationMs = durationMs;
            this.isFileBeingTranscribed = isFileBeingTranscribed;
            this.executionState = executionState;
            this.isBareState = isBareState;
            this.isAudioFile = isAudioFile && !isImageFile;
            this.isImageFile = isImageFile;
        }

        public static Builder builder() {
            return new Builder();
        }

        public static class Builder {
            private AudioState state;
            private boolean isReadOnlyPlayback;
            private boolean hasTargetFile;
            private long currentPosMs;
            private long durationMs;
            private boolean isFileBeingTranscribed;
            private AppExecutionState executionState;
            private boolean isBareState;
            private boolean isAudioFile = true;
            private boolean isImageFile;

            public Builder setState(@Nullable AudioState state) {
                this.state = state;
                return this;
            }

            public Builder setReadOnlyPlayback(boolean readOnlyPlayback) {
                isReadOnlyPlayback = readOnlyPlayback;
                return this;
            }

            public Builder setHasTargetFile(boolean hasTargetFile) {
                this.hasTargetFile = hasTargetFile;
                return this;
            }

            public Builder setCurrentPosMs(long currentPosMs) {
                this.currentPosMs = currentPosMs;
                return this;
            }

            public Builder setDurationMs(long durationMs) {
                this.durationMs = durationMs;
                return this;
            }

            public Builder setFileBeingTranscribed(boolean fileBeingTranscribed) {
                isFileBeingTranscribed = fileBeingTranscribed;
                return this;
            }

            public Builder setExecutionState(@Nullable AppExecutionState executionState) {
                this.executionState = executionState;
                return this;
            }

            public Builder setBareState(boolean bareState) {
                isBareState = bareState;
                return this;
            }

            public Builder setAudioFile(boolean audioFile) {
                isAudioFile = audioFile;
                if (audioFile) {
                    isImageFile = false;
                }
                return this;
            }

            public Builder setImageFile(boolean imageFile) {
                isImageFile = imageFile;
                if (imageFile) {
                    isAudioFile = false;
                }
                return this;
            }

            public EvaluationContext build() {
                return new EvaluationContext(
                        state,
                        isReadOnlyPlayback,
                        hasTargetFile,
                        currentPosMs,
                        durationMs,
                        isFileBeingTranscribed,
                        executionState,
                        isBareState,
                        isAudioFile,
                        isImageFile
                );
            }
        }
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
        public final boolean isBareStateNoticeVisible;
        public final boolean isTimerVisible;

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
                    R.string.button_transcribe,
                    false,
                    true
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
                    positiveButtonTextRes,
                    false,
                    true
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
                int positiveButtonTextRes,
                boolean isBareStateNoticeVisible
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
                    positiveButtonTextRes,
                    isBareStateNoticeVisible,
                    true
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
                int positiveButtonTextRes,
                boolean isBareStateNoticeVisible,
                boolean isTimerVisible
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
            this.isBareStateNoticeVisible = isBareStateNoticeVisible;
            this.isTimerVisible = isTimerVisible;
        }
    }

    @NonNull
    public static ControlState evaluate(@NonNull EvaluationContext context) {
        boolean showRecorderControls = !context.isReadOnlyPlayback;
        boolean isBlockedByTranscription = context.isFileBeingTranscribed
                || (!context.isReadOnlyPlayback && context.executionState == AppExecutionState.TRANSCRIBING);
        boolean isExecutionIdle = context.executionState == AppExecutionState.IDLE;
        boolean isExecutionRecording = context.executionState == AppExecutionState.RECORDING;
        boolean canEnqueueTranscription = context.isReadOnlyPlayback
                ? (context.executionState == AppExecutionState.IDLE
                        || context.executionState == AppExecutionState.TRANSCRIBING)
                : isExecutionIdle;
        int positiveTextRes;
        if (context.isImageFile) {
            positiveTextRes = context.isBareState ? R.string.button_setup_and_describe : R.string.button_describe;
        } else {
            positiveTextRes = context.isBareState ? R.string.button_setup_and_transcribe : R.string.button_transcribe;
        }
        boolean isBareStateNoticeVisible = context.isAudioFile && context.isBareState && context.hasTargetFile && !isBlockedByTranscription;
        boolean isTimerVisible = context.isAudioFile || context.state == AudioState.RECORDING || (!context.isReadOnlyPlayback && !context.isImageFile);

        if (context.state == null) {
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
                    isBlockedByTranscription,
                    positiveTextRes,
                    isBareStateNoticeVisible,
                    isTimerVisible
            );
        }

        if (isBlockedByTranscription) {
            if (context.state == AudioState.RECORDING && showRecorderControls) {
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
                        positiveTextRes,
                        false,
                        isTimerVisible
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
                    positiveTextRes,
                    false,
                    isTimerVisible
            );
        }

        boolean canSeekBack = !isExecutionRecording && context.hasTargetFile && context.isAudioFile && context.currentPosMs > 0;
        boolean canSeekForward = !isExecutionRecording && context.hasTargetFile && context.isAudioFile && context.durationMs > 0 && context.currentPosMs < context.durationMs;

        return switch (context.state) {
            case PLAYING -> new ControlState(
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
                    positiveTextRes,
                    isBareStateNoticeVisible,
                    isTimerVisible
            );
            case RECORDING -> !showRecorderControls
                    ? new ControlState(false, false, false, false, false, false, false, false, false, false, positiveTextRes, isBareStateNoticeVisible, isTimerVisible)
                    : new ControlState(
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
                            positiveTextRes,
                            isBareStateNoticeVisible,
                            isTimerVisible
                    );
            case PAUSED -> new ControlState(
                    showRecorderControls,
                    showRecorderControls,
                    showRecorderControls && isExecutionIdle,
                    showRecorderControls && context.hasTargetFile && isExecutionIdle,
                    !isExecutionRecording && context.hasTargetFile && context.isAudioFile,
                    canSeekBack,
                    canSeekForward,
                    false,
                    context.hasTargetFile && canEnqueueTranscription,
                    false,
                    positiveTextRes,
                    isBareStateNoticeVisible,
                    isTimerVisible
            );
            default -> new ControlState(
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
                    positiveTextRes,
                    isBareStateNoticeVisible,
                    isTimerVisible
            );
        };
    }

    @NonNull
    @Deprecated
    @InlineMe(
            replacement = "AudioRecordControlStateEvaluator.evaluate(new EvaluationContext(state, isReadOnlyPlayback, hasTargetFile, currentPosMs, durationMs, isFileBeingTranscribed, executionState, false, true, false))",
            imports = {
                    "il.co.bensavit.beep.ui.dialogs.AudioRecordControlStateEvaluator",
                    "il.co.bensavit.beep.ui.dialogs.AudioRecordControlStateEvaluator.EvaluationContext"
            }
    )
    public static ControlState evaluate(
            @Nullable AudioState state,
            boolean isReadOnlyPlayback,
            boolean hasTargetFile,
            long currentPosMs,
            long durationMs,
            boolean isFileBeingTranscribed,
            @Nullable AppExecutionState executionState
    ) {
        return evaluate(new EvaluationContext(
                state,
                isReadOnlyPlayback,
                hasTargetFile,
                currentPosMs,
                durationMs,
                isFileBeingTranscribed,
                executionState,
                false,
                true,
                false
        ));
    }

    @NonNull
    @Deprecated
    @InlineMe(
            replacement = "AudioRecordControlStateEvaluator.evaluate(new EvaluationContext(state, isReadOnlyPlayback, hasTargetFile, currentPosMs, durationMs, isFileBeingTranscribed, executionState, isBareState, true, false))",
            imports = {
                    "il.co.bensavit.beep.ui.dialogs.AudioRecordControlStateEvaluator",
                    "il.co.bensavit.beep.ui.dialogs.AudioRecordControlStateEvaluator.EvaluationContext"
            }
    )
    public static ControlState evaluate(
            @Nullable AudioState state,
            boolean isReadOnlyPlayback,
            boolean hasTargetFile,
            long currentPosMs,
            long durationMs,
            boolean isFileBeingTranscribed,
            @Nullable AppExecutionState executionState,
            boolean isBareState
    ) {
        return evaluate(new EvaluationContext(
                state,
                isReadOnlyPlayback,
                hasTargetFile,
                currentPosMs,
                durationMs,
                isFileBeingTranscribed,
                executionState,
                isBareState,
                true,
                false
        ));
    }

    @NonNull
    @Deprecated
    @InlineMe(
            replacement = "AudioRecordControlStateEvaluator.evaluate(new EvaluationContext(state, isReadOnlyPlayback, hasTargetFile, currentPosMs, durationMs, isFileBeingTranscribed, executionState, isBareState, isAudioFile, false))",
            imports = {
                    "il.co.bensavit.beep.ui.dialogs.AudioRecordControlStateEvaluator",
                    "il.co.bensavit.beep.ui.dialogs.AudioRecordControlStateEvaluator.EvaluationContext"
            }
    )
    public static ControlState evaluate(
            @Nullable AudioState state,
            boolean isReadOnlyPlayback,
            boolean hasTargetFile,
            long currentPosMs,
            long durationMs,
            boolean isFileBeingTranscribed,
            @Nullable AppExecutionState executionState,
            boolean isBareState,
            boolean isAudioFile
    ) {
        return evaluate(new EvaluationContext(
                state,
                isReadOnlyPlayback,
                hasTargetFile,
                currentPosMs,
                durationMs,
                isFileBeingTranscribed,
                executionState,
                isBareState,
                isAudioFile,
                false
        ));
    }

    @NonNull
    @Deprecated
    @InlineMe(
            replacement = "AudioRecordControlStateEvaluator.evaluate(new EvaluationContext(state, isReadOnlyPlayback, hasTargetFile, currentPosMs, durationMs, isFileBeingTranscribed, executionState, isBareState, isAudioFile, isImageFile))",
            imports = {
                    "il.co.bensavit.beep.ui.dialogs.AudioRecordControlStateEvaluator",
                    "il.co.bensavit.beep.ui.dialogs.AudioRecordControlStateEvaluator.EvaluationContext"
            }
    )
    public static ControlState evaluate(
            @Nullable AudioState state,
            boolean isReadOnlyPlayback,
            boolean hasTargetFile,
            long currentPosMs,
            long durationMs,
            boolean isFileBeingTranscribed,
            @Nullable AppExecutionState executionState,
            boolean isBareState,
            boolean isAudioFile,
            boolean isImageFile
    ) {
        return evaluate(new EvaluationContext(
                state,
                isReadOnlyPlayback,
                hasTargetFile,
                currentPosMs,
                durationMs,
                isFileBeingTranscribed,
                executionState,
                isBareState,
                isAudioFile,
                isImageFile
        ));
    }
}
