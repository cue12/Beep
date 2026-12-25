package il.co.bensavit.beep.data;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.os.HandlerCompat;
import androidx.lifecycle.LiveData;
import androidx.lifecycle.MutableLiveData;

import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.BooleanSupplier;
import java.util.function.Predicate;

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
    private final Predicate<String> isModelInUsePredicate;
    private final Handler mainHandler;

    private final MutableLiveData<Integer> _downloadProgress = new MutableLiveData<>(-1);
    public final LiveData<Integer> downloadProgress = _downloadProgress;

    private final MutableLiveData<String> _downloadingModelName = new MutableLiveData<>(null);
    public final LiveData<String> downloadingModelName = _downloadingModelName;

    private final MutableLiveData<String> _loadingModelName = new MutableLiveData<>(null);
    public final LiveData<String> loadingModelName = _loadingModelName;

    private final MutableLiveData<DriveConfirmationRequest> _driveConfirmationRequest = new MutableLiveData<>(null);
    public final LiveData<DriveConfirmationRequest> driveConfirmationRequest = _driveConfirmationRequest;

    private final AtomicBoolean downloadDialogDismissedToBackground = new AtomicBoolean(false);

    public ModelDownloadManager(
            @NonNull Context context,
            @NonNull ModelRepository modelRepository,
            @NonNull SettingsManager settingsManager,
            @NonNull DownloadEventListener eventListener,
            @NonNull BooleanSupplier isTranscriptionRunningSupplier
    ) {
        this(
                context,
                modelRepository,
                settingsManager,
                eventListener,
                isTranscriptionRunningSupplier,
                modelName -> isTranscriptionRunningSupplier.getAsBoolean(),
                HandlerCompat.createAsync(Looper.getMainLooper())
        );
    }

    public ModelDownloadManager(
            @NonNull Context context,
            @NonNull ModelRepository modelRepository,
            @NonNull SettingsManager settingsManager,
            @NonNull DownloadEventListener eventListener,
            @NonNull BooleanSupplier isTranscriptionRunningSupplier,
            @NonNull Handler mainHandler
    ) {
        this(
                context,
                modelRepository,
                settingsManager,
                eventListener,
                isTranscriptionRunningSupplier,
                modelName -> isTranscriptionRunningSupplier.getAsBoolean(),
                mainHandler
        );
    }

    public ModelDownloadManager(
            @NonNull Context context,
            @NonNull ModelRepository modelRepository,
            @NonNull SettingsManager settingsManager,
            @NonNull DownloadEventListener eventListener,
            @NonNull BooleanSupplier isTranscriptionRunningSupplier,
            @NonNull Predicate<String> isModelInUsePredicate,
            @NonNull Handler mainHandler
    ) {
        this.context = context.getApplicationContext() != null ? context.getApplicationContext() : context;
        this.modelRepository = modelRepository;
        this.settingsManager = settingsManager;
        this.eventListener = eventListener;
        this.isTranscriptionRunningSupplier = isTranscriptionRunningSupplier;
        this.isModelInUsePredicate = isModelInUsePredicate;
        this.mainHandler = mainHandler;
    }

    private String getStringSafely(int resId, @NonNull String fallback, Object... formatArgs) {
        if (context != null && context.getResources() != null) {
            try {
                String localized = formatArgs.length > 0
                        ? context.getResources().getString(resId, formatArgs)
                        : context.getResources().getString(resId);
                if (!localized.isEmpty()) {
                    return localized;
                }
            } catch (Throwable ignored) {
            }
        }
        return formatArgs.length > 0 ? String.format(fallback, formatArgs) : fallback;
    }

    public void loadLocalModel(@NonNull String modelName, @Nullable java.util.function.Consumer<Boolean> onCompleteConsumer) {
        loadLocalModel(modelName, true, onCompleteConsumer);
    }

    public void loadLocalModel(
            @NonNull String modelName,
            boolean persistAsGlobalDefault,
            @Nullable java.util.function.Consumer<Boolean> onCompleteConsumer
    ) {
        String activeDownload = _downloadingModelName.getValue();
        String activeLoading = _loadingModelName.getValue();
        String inProgressModel = activeDownload != null ? activeDownload : activeLoading;
        if (inProgressModel != null) {
            eventListener.showUserMessage(getStringSafely(
                    R.string.downloading_model,
                    "Downloading model %s...",
                    inProgressModel
            ));
            if (onCompleteConsumer != null) {
                onCompleteConsumer.accept(false);
            }
            return;
        }

        if (persistAsGlobalDefault && isTranscriptionRunningSupplier.getAsBoolean()) {
            eventListener.showUserMessage(getStringSafely(
                    R.string.cannot_change_offline_model_while_active,
                    "Cannot change offline model while an offline transaction or share event is active."
            ));
            if (onCompleteConsumer != null) {
                onCompleteConsumer.accept(false);
            }
            return;
        }

        downloadDialogDismissedToBackground.set(false);
        final boolean initializeNativeNow = persistAsGlobalDefault;
        if (Looper.myLooper() == Looper.getMainLooper()) {
            _loadingModelName.setValue(modelName);
        } else {
            _loadingModelName.postValue(modelName);
        }
        eventListener.incrementProgress();
        modelRepository.loadLocalModel(modelName, initializeNativeNow, new ModelRepository.ModelLoadCallback() {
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
                _downloadingModelName.postValue(null);
                _downloadProgress.postValue(-1);
                if (alreadyExists) {
                    Logger.e(TAG, getStringSafely(R.string.model_already_exists, "Model already exists: %s", modelName));
                } else if (isDownloadError) {
                    Logger.e(TAG, getStringSafely(R.string.error_download_failed, "Download failed"));
                } else {
                    Logger.e(TAG, getStringSafely(R.string.error_loading_model, "Error loading model %s", modelName));
                }
                eventListener.showUserMessage(getStringSafely(R.string.error_loading_model, "Error loading model %s", modelName));
            }

            @Override
            public void onSuccess(String modelName) {
                if (persistAsGlobalDefault && settingsManager != null) {
                    settingsManager.setModelName(modelName);
                }
                if (!initializeNativeNow) {
                    if (persistAsGlobalDefault) {
                        eventListener.showUserMessage(getStringSafely(
                                R.string.model_queued_for_next_task,
                                "Model %s is ready and will be loaded for the next task.",
                                modelName
                        ));
                    } else {
                        eventListener.showUserMessage(getStringSafely(
                                R.string.model_loaded_ready,
                                "Model %s is ready.",
                                modelName
                        ));
                    }
                } else if (ModelUtils.isTinyModel(modelName)) {
                    eventListener.showUserMessage(getStringSafely(
                            R.string.warning_tiny_model_testing_only,
                            "Tiny model is for testing only."
                    ));
                } else {
                    eventListener.showUserMessage(getStringSafely(
                            R.string.model_loaded_ready,
                            "Model %s is ready.",
                            modelName
                    ));
                }
            }

            @Override
            public void onComplete(boolean success) {
                mainHandler.post(() -> {
                    downloadDialogDismissedToBackground.set(false);
                    _loadingModelName.setValue(null);
                    _downloadingModelName.setValue(null);
                    _downloadProgress.setValue(-1);
                    eventListener.decrementProgress();
                    if (onCompleteConsumer != null) {
                        onCompleteConsumer.accept(success);
                    }
                });
            }

            @Override
            public void onComplete() {
                onComplete(true);
            }
        });
    }

    public void importLocalModelFromUri(@NonNull android.net.Uri uri, @Nullable java.util.function.Consumer<Boolean> onCompleteConsumer) {
        importLocalModelFromUri(uri, true, onCompleteConsumer);
    }

    public void importLocalModelFromUri(
            @NonNull android.net.Uri uri,
            boolean persistAsGlobalDefault,
            @Nullable java.util.function.Consumer<Boolean> onCompleteConsumer
    ) {
        String activeDownload = _downloadingModelName.getValue();
        String activeLoading = _loadingModelName.getValue();
        String inProgressModel = activeDownload != null ? activeDownload : activeLoading;
        if (inProgressModel != null) {
            eventListener.showUserMessage(getStringSafely(
                    R.string.downloading_model,
                    "Downloading model %s...",
                    inProgressModel
            ));
            if (onCompleteConsumer != null) {
                onCompleteConsumer.accept(false);
            }
            return;
        }

        final String initialModelName = ModelRepository.resolveFileNameFromUri(context, uri);

        if (persistAsGlobalDefault && isTranscriptionRunningSupplier.getAsBoolean()) {
            eventListener.showUserMessage(getStringSafely(
                    R.string.cannot_change_offline_model_while_active,
                    "Cannot change offline model while an offline transaction or share event is active."
            ));
            if (onCompleteConsumer != null) {
                onCompleteConsumer.accept(false);
            }
            return;
        }

        if (isModelInUsePredicate.test(initialModelName)) {
            eventListener.showUserMessage(getStringSafely(
                    R.string.cannot_import_model_in_use,
                    "Cannot import model %s while it is in use by an active or queued task.",
                    initialModelName
            ));
            if (onCompleteConsumer != null) {
                onCompleteConsumer.accept(false);
            }
            return;
        }

        downloadDialogDismissedToBackground.set(false);
        final boolean initializeNativeNow = persistAsGlobalDefault;
        if (Looper.myLooper() == Looper.getMainLooper()) {
            _loadingModelName.setValue(initialModelName);
        } else {
            _loadingModelName.postValue(initialModelName);
        }
        eventListener.incrementProgress();

        modelRepository.importModelFromUri(uri, null, initializeNativeNow, new ModelRepository.ModelLoadCallback() {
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
            public void onDownloadFinished() {
                _loadingModelName.postValue(initialModelName);
                _downloadingModelName.postValue(null);
                _downloadProgress.postValue(-1);
            }

            @Override
            public void onError(String modelName, boolean isDownloadError, boolean alreadyExists) {
                _loadingModelName.postValue(null);
                _downloadingModelName.postValue(null);
                _downloadProgress.postValue(-1);
                Logger.e(TAG, getStringSafely(R.string.error_importing_model, "Failed to import model file %s", modelName));
                eventListener.showUserMessage(getStringSafely(R.string.error_importing_model, "Failed to import model file %s", modelName));
            }

            @Override
            public void onSuccess(String modelName) {
                if (persistAsGlobalDefault && settingsManager != null) {
                    settingsManager.setModelName(modelName);
                }
                eventListener.showUserMessage(getStringSafely(
                        R.string.model_imported_successfully,
                        "Model %s imported successfully.",
                        modelName
                ));
            }

            @Override
            public void onComplete(boolean success) {
                mainHandler.post(() -> {
                    downloadDialogDismissedToBackground.set(false);
                    _loadingModelName.setValue(null);
                    _downloadingModelName.setValue(null);
                    _downloadProgress.setValue(-1);
                    eventListener.decrementProgress();
                    if (onCompleteConsumer != null) {
                        onCompleteConsumer.accept(success);
                    }
                });
            }

            @Override
            public void onComplete() {
                onComplete(true);
            }
        });
    }

    public boolean isDownloadDialogDismissedToBackground() {
        return downloadDialogDismissedToBackground.get();
    }

    public void dismissDownloadDialogToBackground() {
        downloadDialogDismissedToBackground.set(true);
    }

    public void restoreDownloadDialogFromBackground() {
        downloadDialogDismissedToBackground.set(false);
    }

    public void cancelDownload() {
        downloadDialogDismissedToBackground.set(false);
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
        if (isModelInUsePredicate.test(modelName)) {
            eventListener.showUserMessage(getStringSafely(
                    R.string.cannot_delete_model_in_use,
                    "Cannot delete model %s while it is in use by an active or queued task.",
                    modelName
            ));
            return;
        }
        modelRepository.deleteDownloadedModel(modelName);
    }
}
