package il.co.bensavit.beep.services.engine;

import android.content.Context;

import androidx.annotation.NonNull;

import java.io.File;

import il.co.bensavit.beep.data.TaskExecutionConfig;
import il.co.bensavit.beep.services.TranscriptionCallback;

/**
 * Strategy interface abstracting background transcription execution between offline local Whisper
 * and online Google Gemini API services. Completely decoupled from global SettingsManager state;
 * all execution parameters are provided via the per-task {@link TaskExecutionConfig}.
 */
public interface TranscriptionEngine {

    /**
     * Executes transcription asynchronously for the provided file and immutable task configuration.
     *
     * @param context Application context
     * @param sampleFile Media file to transcribe
     * @param config Self-contained per-task execution configuration
     * @param requestId Unique request identifier for cancellation tracking
     * @param callback Callback receiver for progress, success, and error events
     */
    void executeTranscription(
            @NonNull Context context,
            @NonNull File sampleFile,
            @NonNull TaskExecutionConfig config,
            @NonNull String requestId,
            @NonNull TranscriptionCallback callback
    );

    /**
     * Cancels an active transcription request by ID.
     */
    void cancelRequest(@NonNull String requestId);
}
