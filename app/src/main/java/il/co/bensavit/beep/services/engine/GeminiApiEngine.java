package il.co.bensavit.beep.services.engine;

import android.content.Context;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.io.File;

import il.co.bensavit.beep.data.SettingsManager;
import il.co.bensavit.beep.services.TranscriptionCallback;
import il.co.bensavit.beep.services.WhisperService;

/**
 * Strategy implementation executing online Google Gemini API transcription calls.
 */
public class GeminiApiEngine implements TranscriptionEngine {

    @Override
    public void executeTranscription(
            @NonNull Context context,
            @NonNull SettingsManager settingsManager,
            @NonNull File sampleFile,
            @Nullable String language,
            @NonNull String requestId,
            @NonNull TranscriptionCallback callback
    ) {
        String apiKey = settingsManager.getGeminiApiKey();
        String modelName = settingsManager.getGeminiModelName();
        WhisperService.INSTANCE.transcribeWithGemini(sampleFile, apiKey, modelName, callback, context, requestId);
    }

    @Override
    public void cancelRequest(@NonNull String requestId) {
        WhisperService.INSTANCE.cancelRequest(requestId);
    }
}
