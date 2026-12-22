package il.co.bensavit.beep.services.engine;

import android.content.Context;

import androidx.annotation.NonNull;

import java.io.File;

import il.co.bensavit.beep.R;
import il.co.bensavit.beep.data.TaskExecutionConfig;
import il.co.bensavit.beep.services.TranscriptionCallback;
import il.co.bensavit.beep.services.WhisperService;
import il.co.bensavit.beep.single.LocalWhisper;
import il.co.bensavit.beep.utils.Logger;
import il.co.bensavit.beep.utils.StorageUtils;

/**
 * Strategy implementation executing offline local Whisper C++ inference using
 * per-task {@link TaskExecutionConfig} parameters.
 */
public class LocalWhisperEngine implements TranscriptionEngine {

    private static final String TAG = "LocalWhisperEngine";

    @Override
    public void executeTranscription(
            @NonNull Context context,
            @NonNull File sampleFile,
            @NonNull TaskExecutionConfig config,
            @NonNull String requestId,
            @NonNull TranscriptionCallback callback
    ) {
        Context appCtx = context.getApplicationContext() != null ? context.getApplicationContext() : context;
        try {
            String rawModelName = config.requestedModelName;
            String modelName = rawModelName != null ? rawModelName : "";
            String targetPath = modelName.contains("/") ? modelName : StorageUtils.MODELS_DIR + "/" + modelName;

            boolean isInitNeeded;
            synchronized (LocalWhisper.INSTANCE) {
                LocalWhisper.INSTANCE.setModelPath(targetPath);
                isInitNeeded = !LocalWhisper.INSTANCE.isInitialized();
            }

            if (isInitNeeded) {
                callback.onProgress(appCtx.getString(R.string.please_wait_model_loading));
                synchronized (LocalWhisper.INSTANCE) {
                    LocalWhisper.INSTANCE.setModelPath(targetPath);
                    if (!LocalWhisper.INSTANCE.isInitialized()) {
                        LocalWhisper.INSTANCE.init(appCtx);
                    }
                }
            }
        } catch (Throwable e) {
            Logger.e(TAG, "Initialization failed", e);
            callback.onError("Initialization failed: " + e.getMessage());
            return;
        }
        WhisperService.INSTANCE.transcribeSample(sampleFile, config.language, config.confidenceColoringEnabled, callback, appCtx, requestId, false);
    }

    @Override
    public void cancelRequest(@NonNull String requestId) {
        WhisperService.INSTANCE.cancelRequest(requestId);
    }
}
