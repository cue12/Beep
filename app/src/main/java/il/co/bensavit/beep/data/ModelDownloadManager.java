package il.co.bensavit.beep.data;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.os.HandlerCompat;
import androidx.lifecycle.LiveData;
import androidx.lifecycle.MutableLiveData;

import java.util.function.BooleanSupplier;

import il.co.bensavit.beep.R;
import il.co.bensavit.beep.utils.Logger;
import il.co.bensavit.beep.utils.ModelUtils;

/**
 * Single-responsibility manager for GGML model loading, progress tracking, Google Drive URL resolution,
 * and download lifecycle management.
 *
 * <p><b>Architecture Metadata:</b></p>
 * <ul>
 *   <li><b>Threading Model:</b> Main Thread / Thread-Safe - Dispatches background download updates to LiveData</li>
 *   <li><b>Singleton / Scope:</b> ViewModel-Scoped (Owned by MainViewModel)</li>
 *   <li><b>Architectural Role:</b> Presentation Manager / Model Download Controller</li>
 *   <li><b>Statefulness:</b> Stateful (Holds active download progress, model name, and confirmation request LiveData)</li>
 * </ul>
 */
public class ModelDownloadManager {

    private static final String TAG = "ModelDownloadManager";

    public interface DownloadEventListener {
        void showUserMessage(@NonNull String message);
        void incrementProgress();
        void decrementProgress();
    }

    public static class DriveConfirmationRequest {
        public final String modelName;
        public final String driveUrl;

        public DriveConfirmationRequest(@NonNull String modelName, @NonNull String driveUrl) {
            this.modelName = modelName;
            this.driveUrl = driveUrl;
        }
    }

    private final Context context;
    private final ModelRepository modelRepository;
    private final SettingsManager settingsManager;
    private final DownloadEventListener eventListener;
    private final BooleanSupplier isTranscriptionRunningSupplier;
    private final Handler mainHandler;

    private final MutableLiveData<Integer> _downloadProgress = new MutableLiveData<>(-1);
    public final LiveData<Integer> downloadProgress = _downloadProgress;

    private final MutableLiveData<String> _downloadingModelName = new MutableLiveData<>(null);
    public final LiveData<String> downloadingModelName = _downloadingModelName;

    private final MutableLiveData<String> _loadingModelName = new MutableLiveData<>(null);
    public final LiveData<String> loadingModelName = _loadingModelName;

    private final MutableLiveData<DriveConfirmationRequest> _driveConfirmationRequest = new MutableLiveData<>(null);
    public final LiveData<DriveConfirmationRequest> driveConfirmationRequest = _driveConfirmationRequest;

    public ModelDownloadManager(
            @NonNull Context context,
            @NonNull ModelRepository modelRepository,
            @NonNull SettingsManager settingsManager,
            @NonNull DownloadEventListener eventListener,
            @NonNull BooleanSupplier isTranscriptionRunningSupplier
    ) {
        this(context, modelRepository, settingsManager, eventListener, isTranscriptionRunningSupplier, HandlerCompat.createAsync(Looper.getMainLooper()));
    }

    public ModelDownloadManager(
            @NonNull Context context,
            @NonNull ModelRepository modelRepository,
            @NonNull SettingsManager settingsManager,
            @NonNull DownloadEventListener eventListener,
            @NonNull BooleanSupplier isTranscriptionRunningSupplier,
            @NonNull Handler mainHandler
    ) {
        this.context = context.getApplicationContext();
        this.modelRepository = modelRepository;
        this.settingsManager = settingsManager;
        this.eventListener = eventListener;
        this.isTranscriptionRunningSupplier = isTranscriptionRunningSupplier;
        this.mainHandler = mainHandler;
    }

    public void loadLocalModel(@NonNull String modelName, @Nullable Runnable onComplete) {
        if (isTranscriptionRunningSupplier.getAsBoolean()) {
            eventListener.showUserMessage("Cannot change model while transcription is running");
            if (onComplete != null) onComplete.run();
            return;
        }
        _loadingModelName.postValue(modelName);
        eventListener.incrementProgress();
        modelRepository.loadLocalModel(modelName, new ModelRepository.ModelLoadCallback() {
            @Override
            public void onProgress(int progress) {
                _downloadProgress.postValue(progress);
            }

            @Override
            public void onDownloadStarted(String modelName) {
                _loadingModelName.postValue(null);
                _downloadProgress.postValue(0);
                _downloadingModelName.postValue(modelName);
            }

            @Override
            public void onHtmlConfirmationRequired(String modelName, String driveUrl) {
                _downloadingModelName.postValue(null);
                _loadingModelName.postValue(null);
                _driveConfirmationRequest.postValue(new DriveConfirmationRequest(modelName, driveUrl));
            }

            @Override
            public void onDownloadFinished() {
                _loadingModelName.postValue(modelName);
                _downloadingModelName.postValue(null);
                _downloadProgress.postValue(-1);
            }

            @Override
            public void onError(String modelName, boolean isDownloadError, boolean alreadyExists) {
                _loadingModelName.postValue(null);
                if (alreadyExists) {
                    Logger.e(TAG, context.getString(R.string.model_already_exists, modelName));
                } else if (isDownloadError) {
                    Logger.e(TAG, context.getString(R.string.error_download_failed));
                } else {
                    Logger.e(TAG, context.getString(R.string.error_loading_model, modelName));
                }
                eventListener.showUserMessage(context.getString(R.string.error_loading_model, modelName));
            }

            @Override
            public void onSuccess(String modelName) {
                settingsManager.setModelName(modelName);
                if (ModelUtils.isTinyModel(modelName)) {
                    eventListener.showUserMessage(context.getString(R.string.warning_tiny_model_testing_only));
                } else {
                    eventListener.showUserMessage(context.getString(R.string.model_loaded_ready, modelName));
                }
            }

            @Override
            public void onComplete() {
                _loadingModelName.postValue(null);
                mainHandler.post(() -> {
                    eventListener.decrementProgress();
                    if (onComplete != null) onComplete.run();
                });
            }
        });
    }

    public void cancelDownload() {
        _driveConfirmationRequest.postValue(null);
        _downloadingModelName.postValue(null);
        _loadingModelName.postValue(null);
        _downloadProgress.postValue(-1);
        modelRepository.cancelDownload();
    }

    public void onDriveUrlResolved(@NonNull String modelName, @NonNull String directUrl, @Nullable String cookies) {
        _driveConfirmationRequest.postValue(null);
        _downloadingModelName.postValue(modelName);
        modelRepository.onDriveUrlResolved(modelName, directUrl, cookies);
    }

    public void deleteDownloadedModel(@NonNull String modelName) {
        modelRepository.deleteDownloadedModel(modelName);
    }
}
