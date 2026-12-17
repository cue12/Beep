package il.co.bensavit.beep.services.engine;

import android.content.Context;

import androidx.annotation.NonNull;

import java.io.File;

import il.co.bensavit.beep.data.TaskExecutionConfig;
import il.co.bensavit.beep.services.TranscriptionCallback;
import il.co.bensavit.beep.services.WhisperService;

/**
 * Strategy implementation executing online Google Gemini API transcription calls using
 * per-task {@link TaskExecutionConfig} parameters.
 */
public class GeminiApiEngine implements TranscriptionEngine {

    @Override
    public void executeTranscription(
            @NonNull Context context,
            @NonNull File sampleFile,
            @NonNull TaskExecutionConfig config,
            @NonNull String requestId,
            @NonNull TranscriptionCallback callback
    ) {
        WhisperService.INSTANCE.transcribeWithGemini(
                sampleFile,
                config.geminiApiKey,
                config.requestedModelName,
                config.includeSummary,
                callback,
                context,
                requestId
        );
    }

    @Override
    public void cancelRequest(@NonNull String requestId) {
        WhisperService.INSTANCE.cancelRequest(requestId);
    }
}
