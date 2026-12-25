package il.co.bensavit.beep.data;

import android.content.Context;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.os.HandlerCompat;
import androidx.lifecycle.LiveData;
import androidx.lifecycle.MutableLiveData;

import com.google.errorprone.annotations.FormatMethod;

import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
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

    private static final class ActiveTransfer {
        final long generation;
        final String modelName;
        final boolean awaitingDriveConfirmation;

        ActiveTransfer(long generation, @NonNull String modelName, boolean awaitingDriveConfirmation) {
            this.generation = generation;
            this.modelName = modelName;
            this.awaitingDriveConfirmation = awaitingDriveConfirmation;
        }
    }

    private final Object transferStateLock = new Object();
    private final AtomicBoolean downloadDialogDismissedToBackground = new AtomicBoolean(false);
    private final AtomicInteger activeTransferCount = new AtomicInteger(0);
    private final AtomicInteger activeCancelCount = new AtomicInteger(0);
    private final AtomicLong transferGeneration = new AtomicLong(0L);
    private final AtomicReference<ActiveTransfer> activeTransfer = new AtomicReference<>(null);
    private final AtomicReference<String> cancellingModelName = new AtomicReference<>(null);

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

    @FormatMethod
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
                // Fall back to default English string if Android resources are unavailable.
            }
        }
        return formatArgs.length > 0 ? String.format(fallback, formatArgs) : fallback;
    }

    private void runOnMainForGeneration(long generation, @NonNull Runnable action) {
        Runnable guarded = () -> {
            if (isCurrentGeneration(generation)) {
                action.run();
            }
        };
        if (Looper.myLooper() == Looper.getMainLooper()) {
            guarded.run();
        } else {
            mainHandler.post(guarded);
        }
    }

    private void postOnMainForGeneration(long generation, @NonNull Runnable action) {
        mainHandler.post(() -> {
            if (isCurrentGeneration(generation)) {
                action.run();
            }
        });
    }

    private <T> void setIfCurrentGeneration(long generation, @NonNull MutableLiveData<T> target, @Nullable T value) {
        if (isCurrentGeneration(generation)) {
            target.setValue(value);
        }
    }

    private void runSuppressedResetStep(@NonNull Throwable primaryError, @NonNull Runnable step) {
        try {
            step.run();
        } catch (Throwable t) {
            if (!t.equals(primaryError)) {
                primaryError.addSuppressed(t);
            }
        }
    }

    @Nullable
    private Throwable runResetStep(@Nullable Throwable firstError, @NonNull Runnable step) {
        if (firstError != null) {
            runSuppressedResetStep(firstError, step);
            return firstError;
        }
        try {
            step.run();
            return null;
        } catch (Throwable t) {
            return t;
        }
    }

    private static void rethrowUnchecked(@NonNull Throwable t) {
        if (t instanceof RuntimeException runtimeException) {
            throw runtimeException;
        }
        if (t instanceof Error error) {
            throw error;
        }
        throw new RuntimeException(t);
    }

    private void resetTransferLiveDataUnconditionally() {
        Throwable firstError = null;
        firstError = runResetStep(firstError, () -> _loadingModelName.setValue(null));
        firstError = runResetStep(firstError, () -> _downloadingModelName.setValue(null));
        firstError = runResetStep(firstError, () -> _driveConfirmationRequest.setValue(null));
        firstError = runResetStep(firstError, () -> _downloadProgress.setValue(-1));
        if (firstError != null) {
            rethrowUnchecked(firstError);
        }
    }

    private void runTransferLiveDataResetSteps(long generation, @NonNull Consumer<Runnable> runner) {
        runner.accept(() -> setIfCurrentGeneration(generation, _loadingModelName, null));
        runner.accept(() -> setIfCurrentGeneration(generation, _downloadingModelName, null));
        runner.accept(() -> setIfCurrentGeneration(generation, _driveConfirmationRequest, null));
        runner.accept(() -> setIfCurrentGeneration(generation, _downloadProgress, -1));
    }

    private void resetTransferLiveDataIfCurrentGeneration(long generation) {
        Throwable[] firstError = new Throwable[1];
        runTransferLiveDataResetSteps(generation, step -> firstError[0] = runResetStep(firstError[0], step));
        if (firstError[0] != null) {
            rethrowUnchecked(firstError[0]);
        }
    }

    private void resetTransferLiveDataForGeneration(long generation, @NonNull Throwable primaryError) {
        if (Looper.myLooper() == Looper.getMainLooper()) {
            if (isCurrentGeneration(generation)) {
                runTransferLiveDataResetSteps(generation, step -> runSuppressedResetStep(primaryError, step));
            }
        } else {
            runSuppressedResetStep(primaryError,
                    () -> postOnMainForGeneration(generation, () -> resetTransferLiveDataIfCurrentGeneration(generation)));
        }
    }

    private void resetTransferLiveDataForCancel(long cancelGen) {
        if (Looper.myLooper() == Looper.getMainLooper()) {
            // Safe while caller holds activeCancelCount > 0: no new transfer can start concurrently.
            resetTransferLiveDataUnconditionally();
        } else {
            postOnMainForGeneration(cancelGen, () -> resetTransferLiveDataIfCurrentGeneration(cancelGen));
        }
    }

    private void rollbackTransferStart(
            long transferGen,
            @NonNull AtomicBoolean completionSignaled,
            @NonNull AtomicBoolean completionHandled,
            boolean progressIncremented,
            @NonNull Throwable primaryError
    ) {
        completionSignaled.set(true);
        if (completionHandled.compareAndSet(false, true)) {
            final long resetGen;
            final boolean wasCurrent;
            synchronized (transferStateLock) {
                activeTransferCount.updateAndGet(v -> Math.max(0, v - 1));
                ActiveTransfer current = activeTransfer.get();
                wasCurrent = current != null && current.generation == transferGen;
                if (wasCurrent) {
                    downloadDialogDismissedToBackground.set(false);
                    resetGen = transferGeneration.incrementAndGet();
                    activeTransfer.set(null);
                } else {
                    resetGen = -1L;
                }
            }
            if (wasCurrent) {
                resetTransferLiveDataForGeneration(resetGen, primaryError);
            }
            if (progressIncremented) {
                runSuppressedResetStep(primaryError, eventListener::decrementProgress);
            }
        }
    }

    private static final class StartTransferResult {
        @Nullable final ActiveTransfer transfer;
        @Nullable final String blockingModelName;

        StartTransferResult(@Nullable ActiveTransfer transfer, @Nullable String blockingModelName) {
            this.transfer = transfer;
            this.blockingModelName = blockingModelName;
        }
    }

    @NonNull
    private StartTransferResult tryStartTransfer(@NonNull String modelName) {
        synchronized (transferStateLock) {
            if (activeTransfer.get() != null || activeCancelCount.get() > 0) {
                return new StartTransferResult(null, getActiveTransferDisplayNameLocked());
            }
            long gen = transferGeneration.incrementAndGet();
            ActiveTransfer transfer = new ActiveTransfer(gen, modelName, false);
            activeTransfer.set(transfer);
            activeTransferCount.incrementAndGet();
            downloadDialogDismissedToBackground.set(false);
            return new StartTransferResult(transfer, null);
        }
    }

    private boolean updateActiveTransferForGeneration(
            long generation,
            @Nullable String modelName,
            boolean awaitingDriveConfirmation
    ) {
        synchronized (transferStateLock) {
            ActiveTransfer current = activeTransfer.get();
            if (current == null || current.generation != generation) {
                return false;
            }
            String updatedName = modelName != null ? modelName : current.modelName;
            activeTransfer.set(new ActiveTransfer(generation, updatedName, awaitingDriveConfirmation));
            return true;
        }
    }

    @Nullable
    private String getActiveTransferDisplayNameLocked() {
        ActiveTransfer current = activeTransfer.get();
        if (current != null) {
            return current.modelName;
        }
        if (activeCancelCount.get() > 0) {
            return cancellingModelName.get();
        }
        return null;
    }

    private boolean rejectIfTransferOrCancelInFlight(@Nullable Consumer<Boolean> onCompleteConsumer) {
        final boolean inFlight;
        final String displayName;
        synchronized (transferStateLock) {
            inFlight = activeTransfer.get() != null || activeCancelCount.get() > 0;
            displayName = inFlight ? getActiveTransferDisplayNameLocked() : null;
        }
        if (inFlight) {
            rejectConcurrentTransfer(displayName, onCompleteConsumer);
            return true;
        }
        return false;
    }

    private boolean isCurrentGeneration(long generation) {
        return transferGeneration.get() == generation;
    }

    private void rejectConcurrentTransfer(
            @Nullable String inProgressModelName,
            @Nullable Consumer<Boolean> onCompleteConsumer
    ) {
        if (inProgressModelName != null) {
            eventListener.showUserMessage(getStringSafely(
                    R.string.downloading_model,
                    "Downloading model %s...",
                    inProgressModelName
            ));
        }
        if (onCompleteConsumer != null) {
            onCompleteConsumer.accept(false);
        }
    }

    public void loadLocalModel(@NonNull String modelName, @Nullable Consumer<Boolean> onCompleteConsumer) {
        loadLocalModel(modelName, true, onCompleteConsumer);
    }

    public void loadLocalModel(
            @NonNull String modelName,
            boolean persistAsGlobalDefault,
            @Nullable Consumer<Boolean> onCompleteConsumer
    ) {
        if (rejectIfTransferOrCancelInFlight(onCompleteConsumer)) {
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

        final StartTransferResult startResult = tryStartTransfer(modelName);
        if (startResult.transfer == null) {
            rejectConcurrentTransfer(startResult.blockingModelName, onCompleteConsumer);
            return;
        }

        final ActiveTransfer transfer = startResult.transfer;
        final long transferGen = transfer.generation;
        final AtomicBoolean completionHandled = new AtomicBoolean(false);
        final AtomicBoolean completionSignaled = new AtomicBoolean(false);
        final boolean initializeNativeNow = persistAsGlobalDefault;
        boolean progressIncremented = false;
        try {
            runOnMainForGeneration(transferGen, () -> {
                setIfCurrentGeneration(transferGen, _downloadingModelName, null);
                setIfCurrentGeneration(transferGen, _driveConfirmationRequest, null);
                setIfCurrentGeneration(transferGen, _downloadProgress, -1);
                setIfCurrentGeneration(transferGen, _loadingModelName, modelName);
            });
            if (!isCurrentGeneration(transferGen)) {
                if (completionHandled.compareAndSet(false, true)) {
                    synchronized (transferStateLock) {
                        activeTransferCount.updateAndGet(v -> Math.max(0, v - 1));
                    }
                }
                if (onCompleteConsumer != null) {
                    onCompleteConsumer.accept(false);
                }
                return;
            }
            eventListener.incrementProgress();
            progressIncremented = true;
            modelRepository.loadLocalModel(modelName, initializeNativeNow, new ModelRepository.ModelLoadCallback() {
                @Override
                public void onProgress(int progress) {
                    if (completionSignaled.get() || !isCurrentGeneration(transferGen)) {
                        return;
                    }
                    postOnMainForGeneration(transferGen, () -> _downloadProgress.setValue(progress));
                }

                @Override
                public void onDownloadStarted(String startedModelName) {
                    if (completionSignaled.get() || !updateActiveTransferForGeneration(transferGen, startedModelName, false)) {
                        return;
                    }
                    postOnMainForGeneration(transferGen, () -> {
                        setIfCurrentGeneration(transferGen, _loadingModelName, null);
                        setIfCurrentGeneration(transferGen, _driveConfirmationRequest, null);
                        setIfCurrentGeneration(transferGen, _downloadProgress, 0);
                        setIfCurrentGeneration(transferGen, _downloadingModelName, startedModelName);
                    });
                }

                @Override
                public void onHtmlConfirmationRequired(String confirmModelName, String driveUrl) {
                    if (completionSignaled.get() || !updateActiveTransferForGeneration(transferGen, confirmModelName, true)) {
                        return;
                    }
                    postOnMainForGeneration(transferGen, () -> {
                        setIfCurrentGeneration(transferGen, _downloadingModelName, null);
                        setIfCurrentGeneration(transferGen, _loadingModelName, null);
                        setIfCurrentGeneration(transferGen, _driveConfirmationRequest, new DriveConfirmationRequest(confirmModelName, driveUrl));
                    });
                }

                @Override
                public void onDownloadFinished() {
                    if (completionSignaled.get() || !updateActiveTransferForGeneration(transferGen, null, false)) {
                        return;
                    }
                    postOnMainForGeneration(transferGen, () -> {
                        setIfCurrentGeneration(transferGen, _downloadingModelName, null);
                        setIfCurrentGeneration(transferGen, _driveConfirmationRequest, null);
                        setIfCurrentGeneration(transferGen, _downloadProgress, -1);
                        setIfCurrentGeneration(transferGen, _loadingModelName, modelName);
                    });
                }

                @Override
                public void onError(String errorModelName, boolean isDownloadError, boolean alreadyExists) {
                    if (completionSignaled.get() || !updateActiveTransferForGeneration(transferGen, null, false)) {
                        return;
                    }
                    postOnMainForGeneration(transferGen, () -> {
                        setIfCurrentGeneration(transferGen, _loadingModelName, null);
                        setIfCurrentGeneration(transferGen, _downloadingModelName, null);
                        setIfCurrentGeneration(transferGen, _driveConfirmationRequest, null);
                        setIfCurrentGeneration(transferGen, _downloadProgress, -1);
                    });
                    if (alreadyExists) {
                        Logger.e(TAG, getStringSafely(R.string.model_already_exists, "Model already exists: %s", errorModelName));
                    } else if (isDownloadError) {
                        Logger.e(TAG, getStringSafely(R.string.error_download_failed, "Download failed"));
                    } else {
                        Logger.e(TAG, getStringSafely(R.string.error_loading_model, "Error loading model %s", errorModelName));
                    }
                    eventListener.showUserMessage(getStringSafely(R.string.error_loading_model, "Error loading model %s", errorModelName));
                }

                @Override
                public void onSuccess(String loadedModelName) {
                    if (completionSignaled.get() || !isCurrentGeneration(transferGen)) {
                        return;
                    }
                    if (persistAsGlobalDefault && settingsManager != null) {
                        settingsManager.setModelName(loadedModelName);
                    }
                    if (!initializeNativeNow) {
                        if (persistAsGlobalDefault) {
                            eventListener.showUserMessage(getStringSafely(
                                    R.string.model_queued_for_next_task,
                                    "Model %s is ready and will be loaded for the next task.",
                                    loadedModelName
                            ));
                        } else {
                            eventListener.showUserMessage(getStringSafely(
                                    R.string.model_loaded_ready,
                                    "Model %s is ready.",
                                    loadedModelName
                            ));
                        }
                    } else if (ModelUtils.isTinyModel(loadedModelName)) {
                        eventListener.showUserMessage(getStringSafely(
                                R.string.warning_tiny_model_testing_only,
                                "Tiny model is for testing only."
                        ));
                    } else {
                        eventListener.showUserMessage(getStringSafely(
                                R.string.model_loaded_ready,
                                "Model %s is ready.",
                                loadedModelName
                        ));
                    }
                }

                @Override
                public void onComplete(boolean success) {
                    completionSignaled.set(true);
                    updateActiveTransferForGeneration(transferGen, null, false);
                    mainHandler.post(() -> {
                        if (!completionHandled.compareAndSet(false, true)) {
                            return;
                        }
                        final boolean completedAsCurrent;
                        final long resetGen;
                        synchronized (transferStateLock) {
                            activeTransferCount.updateAndGet(v -> Math.max(0, v - 1));
                            ActiveTransfer current = activeTransfer.get();
                            completedAsCurrent = current != null && current.generation == transferGen;
                            if (completedAsCurrent) {
                                downloadDialogDismissedToBackground.set(false);
                                resetGen = transferGeneration.incrementAndGet();
                                activeTransfer.set(null);
                            } else {
                                resetGen = -1L;
                            }
                        }
                        Throwable completionError = null;
                        if (completedAsCurrent) {
                            completionError = runResetStep(completionError,
                                    () -> resetTransferLiveDataIfCurrentGeneration(resetGen));
                        }
                        completionError = runResetStep(completionError, eventListener::decrementProgress);
                        if (onCompleteConsumer != null) {
                            final boolean callbackSuccess = success && completedAsCurrent;
                            completionError = runResetStep(completionError,
                                    () -> onCompleteConsumer.accept(callbackSuccess));
                        }
                        if (completionError != null) {
                            rethrowUnchecked(completionError);
                        }
                    });
                }

                @Override
                public void onComplete() {
                    onComplete(true);
                }
            });
        } catch (Throwable t) {
            rollbackTransferStart(transferGen, completionSignaled, completionHandled, progressIncremented, t);
            throw t;
        }
    }

    public void importLocalModelFromUri(@NonNull Uri uri, @Nullable Consumer<Boolean> onCompleteConsumer) {
        importLocalModelFromUri(uri, true, onCompleteConsumer);
    }

    public void importLocalModelFromUri(
            @NonNull Uri uri,
            boolean persistAsGlobalDefault,
            @Nullable Consumer<Boolean> onCompleteConsumer
    ) {
        if (rejectIfTransferOrCancelInFlight(onCompleteConsumer)) {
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

        final StartTransferResult startResult = tryStartTransfer(initialModelName);
        if (startResult.transfer == null) {
            rejectConcurrentTransfer(startResult.blockingModelName, onCompleteConsumer);
            return;
        }

        final ActiveTransfer transfer = startResult.transfer;
        final long transferGen = transfer.generation;
        final AtomicBoolean completionHandled = new AtomicBoolean(false);
        final AtomicBoolean completionSignaled = new AtomicBoolean(false);
        final boolean initializeNativeNow = persistAsGlobalDefault;
        boolean progressIncremented = false;
        try {
            runOnMainForGeneration(transferGen, () -> {
                setIfCurrentGeneration(transferGen, _downloadingModelName, null);
                setIfCurrentGeneration(transferGen, _driveConfirmationRequest, null);
                setIfCurrentGeneration(transferGen, _downloadProgress, -1);
                setIfCurrentGeneration(transferGen, _loadingModelName, initialModelName);
            });
            if (!isCurrentGeneration(transferGen)) {
                if (completionHandled.compareAndSet(false, true)) {
                    synchronized (transferStateLock) {
                        activeTransferCount.updateAndGet(v -> Math.max(0, v - 1));
                    }
                }
                if (onCompleteConsumer != null) {
                    onCompleteConsumer.accept(false);
                }
                return;
            }
            eventListener.incrementProgress();
            progressIncremented = true;
            modelRepository.importModelFromUri(uri, null, initializeNativeNow, new ModelRepository.ModelLoadCallback() {
                @Override
                public void onProgress(int progress) {
                    if (completionSignaled.get() || !isCurrentGeneration(transferGen)) {
                        return;
                    }
                    postOnMainForGeneration(transferGen, () -> _downloadProgress.setValue(progress));
                }

                @Override
                public void onDownloadStarted(String startedModelName) {
                    if (completionSignaled.get() || !updateActiveTransferForGeneration(transferGen, startedModelName, false)) {
                        return;
                    }
                    postOnMainForGeneration(transferGen, () -> {
                        setIfCurrentGeneration(transferGen, _loadingModelName, null);
                        setIfCurrentGeneration(transferGen, _driveConfirmationRequest, null);
                        setIfCurrentGeneration(transferGen, _downloadProgress, 0);
                        setIfCurrentGeneration(transferGen, _downloadingModelName, startedModelName);
                    });
                }

                @Override
                public void onDownloadFinished() {
                    if (completionSignaled.get() || !updateActiveTransferForGeneration(transferGen, null, false)) {
                        return;
                    }
                    postOnMainForGeneration(transferGen, () -> {
                        setIfCurrentGeneration(transferGen, _downloadingModelName, null);
                        setIfCurrentGeneration(transferGen, _driveConfirmationRequest, null);
                        setIfCurrentGeneration(transferGen, _downloadProgress, -1);
                        setIfCurrentGeneration(transferGen, _loadingModelName, initialModelName);
                    });
                }

                @Override
                public void onError(String errorModelName, boolean isDownloadError, boolean alreadyExists) {
                    if (completionSignaled.get() || !updateActiveTransferForGeneration(transferGen, null, false)) {
                        return;
                    }
                    postOnMainForGeneration(transferGen, () -> {
                        setIfCurrentGeneration(transferGen, _loadingModelName, null);
                        setIfCurrentGeneration(transferGen, _downloadingModelName, null);
                        setIfCurrentGeneration(transferGen, _driveConfirmationRequest, null);
                        setIfCurrentGeneration(transferGen, _downloadProgress, -1);
                    });
                    Logger.e(TAG, getStringSafely(R.string.error_importing_model, "Failed to import model file %s", errorModelName));
                    eventListener.showUserMessage(getStringSafely(R.string.error_importing_model, "Failed to import model file %s", errorModelName));
                }

                @Override
                public void onSuccess(String importedModelName) {
                    if (completionSignaled.get() || !isCurrentGeneration(transferGen)) {
                        return;
                    }
                    if (persistAsGlobalDefault && settingsManager != null) {
                        settingsManager.setModelName(importedModelName);
                    }
                    eventListener.showUserMessage(getStringSafely(
                            R.string.model_imported_successfully,
                            "Model %s imported successfully.",
                            importedModelName
                    ));
                }

                @Override
                public void onComplete(boolean success) {
                    completionSignaled.set(true);
                    mainHandler.post(() -> {
                        if (!completionHandled.compareAndSet(false, true)) {
                            return;
                        }
                        final boolean completedAsCurrent;
                        final long resetGen;
                        synchronized (transferStateLock) {
                            activeTransferCount.updateAndGet(v -> Math.max(0, v - 1));
                            ActiveTransfer current = activeTransfer.get();
                            completedAsCurrent = current != null && current.generation == transferGen;
                            if (completedAsCurrent) {
                                downloadDialogDismissedToBackground.set(false);
                                resetGen = transferGeneration.incrementAndGet();
                                activeTransfer.set(null);
                            } else {
                                resetGen = -1L;
                            }
                        }
                        Throwable completionError = null;
                        if (completedAsCurrent) {
                            completionError = runResetStep(completionError,
                                    () -> resetTransferLiveDataIfCurrentGeneration(resetGen));
                        }
                        completionError = runResetStep(completionError, eventListener::decrementProgress);
                        if (onCompleteConsumer != null) {
                            final boolean callbackSuccess = success && completedAsCurrent;
                            completionError = runResetStep(completionError,
                                    () -> onCompleteConsumer.accept(callbackSuccess));
                        }
                        if (completionError != null) {
                            rethrowUnchecked(completionError);
                        }
                    });
                }

                @Override
                public void onComplete() {
                    onComplete(true);
                }
            });
        } catch (Throwable t) {
            rollbackTransferStart(transferGen, completionSignaled, completionHandled, progressIncremented, t);
            throw t;
        }
    }

    public boolean isModelTransferActive() {
        return activeTransferCount.get() > 0
                || activeCancelCount.get() > 0
                || activeTransfer.get() != null
                || _downloadingModelName.getValue() != null
                || _loadingModelName.getValue() != null
                || _driveConfirmationRequest.getValue() != null;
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
        final long cancelGen;
        synchronized (transferStateLock) {
            activeCancelCount.incrementAndGet();
            downloadDialogDismissedToBackground.set(false);
            cancelGen = transferGeneration.incrementAndGet();
            ActiveTransfer previous = activeTransfer.get();
            if (previous != null) {
                cancellingModelName.set(previous.modelName);
            }
            activeTransfer.set(null);
        }
        Throwable cancelError = null;
        try {
            cancelError = runResetStep(cancelError, () -> resetTransferLiveDataForCancel(cancelGen));
            cancelError = runResetStep(cancelError, modelRepository::cancelDownload);
        } finally {
            synchronized (transferStateLock) {
                if (activeCancelCount.updateAndGet(v -> Math.max(0, v - 1)) == 0) {
                    cancellingModelName.set(null);
                }
            }
        }
        if (cancelError != null) {
            rethrowUnchecked(cancelError);
        }
    }

    public void onDriveUrlResolved(@NonNull String modelName, @NonNull String directUrl, @Nullable String cookies) {
        final long resolvedGen;
        synchronized (transferStateLock) {
            ActiveTransfer current = activeTransfer.get();
            if (current == null
                    || !current.awaitingDriveConfirmation
                    || !modelName.equals(current.modelName)) {
                return;
            }
            resolvedGen = current.generation;
            activeTransfer.set(new ActiveTransfer(resolvedGen, modelName, false));
        }
        runOnMainForGeneration(resolvedGen, () -> {
            setIfCurrentGeneration(resolvedGen, _driveConfirmationRequest, null);
            setIfCurrentGeneration(resolvedGen, _downloadingModelName, modelName);
        });
        if (isCurrentGeneration(resolvedGen)) {
            modelRepository.onDriveUrlResolved(modelName, directUrl, cookies);
        }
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
