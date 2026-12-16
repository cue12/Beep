package il.co.bensavit.beep.services.engine;

import android.content.Context;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.io.File;

import il.co.bensavit.beep.data.SettingsManager;
import il.co.bensavit.beep.services.TranscriptionCallback;

/**
 * Strategy interface abstracting background transcription execution between offline local Whisper
 * and online Google Gemini API services.
 */
public interface TranscriptionEngine {

    /**
     * Executes transcription asynchronously for the provided file and parameters.
     *
     * @param context Application context
     * @param settingsManager Settings authority for model selection and configurations
     * @param sampleFile Audio file to transcribe
     * @param language Selected language or null/auto
     * @param requestId Unique request identifier for cancellation tracking
     * @param callback Callback receiver for progress, success, and error events
     */
    void executeTranscription(
            @NonNull Context context,
            @NonNull SettingsManager settingsManager,
            @NonNull File sampleFile,
            @Nullable String language,
            @NonNull String requestId,
            @NonNull TranscriptionCallback callback
    );

    /**
     * Cancels an active transcription request by ID.
     */
    void cancelRequest(@NonNull String requestId);
}
