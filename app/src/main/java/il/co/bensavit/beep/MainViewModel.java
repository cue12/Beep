package il.co.bensavit.beep;

import android.app.Application;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;

import androidx.annotation.Keep;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.annotation.VisibleForTesting;
import androidx.core.os.HandlerCompat;
import androidx.lifecycle.AndroidViewModel;
import androidx.lifecycle.LiveData;
import androidx.lifecycle.MediatorLiveData;
import androidx.lifecycle.MutableLiveData;
import androidx.lifecycle.Observer;

import java.io.File;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;

import il.co.bensavit.beep.app.App;
import il.co.bensavit.beep.audio.SharedMediaImporter;
import il.co.bensavit.beep.data.AppExecutionState;
import il.co.bensavit.beep.data.ModelDownloadManager;
import il.co.bensavit.beep.data.ModelInitializer;
import il.co.bensavit.beep.data.ModelRepository;
import il.co.bensavit.beep.data.SettingsManager;
import il.co.bensavit.beep.data.SharedHistoryStorage;
import il.co.bensavit.beep.data.TaskEntry;
import il.co.bensavit.beep.data.TaskExecutionConfig;
import il.co.bensavit.beep.data.TaskRepository;
import il.co.bensavit.beep.services.WhisperService;
import il.co.bensavit.beep.single.LocalWhisper;
import il.co.bensavit.beep.ui.TaskUiStateCoordinator;
import il.co.bensavit.beep.ui.UiMessageManager;
import il.co.bensavit.beep.ui.adapter.TaskCardUiState;
import il.co.bensavit.beep.utils.FileUtils;

/**
 * Presentation ViewModel Facade coordinating application settings, model downloading,
 * media importing, task UI state mapping, and task execution lifecycle.
 *
 * <p>Architectural Role: Reactive bridge &amp; presentation facade following the Single Source of Truth (SSOT) pattern.
 * Consumes persistent state from SSOT data authorities ({@link SettingsManager}, {@link ModelRepository},
 * and {@link TaskRepository}) and delegates domain operations to single-responsibility managers
 * ({@link TaskExecutionCoordinator}, {@link AppExecutionStateTracker}, {@link SharedMediaImporter},
 * {@link ModelDownloadManager}, {@link ModelInitializer}, {@link UiMessageManager}, and {@link TaskUiStateCoordinator}).</p>
 *
 * <p><b>Architecture Metadata:</b></p>
 * <ul>
 *   <li><b>Threading Model:</b> Main Thread (UI Thread / State Owner) - Dispatches operations to delegates and exposes LiveData</li>
 *   <li><b>Singleton / Scope:</b> ViewModel-Scoped (Activity ViewModel store scope)</li>
 *   <li><b>Architectural Role:</b> Presentation ViewModel Facade / UI State Coordinator</li>
 *   <li><b>Statefulness:</b> Stateful (Composes single-responsibility state coordinators and managers)</li>
 * </ul>
 */
@Keep
public class MainViewModel extends AndroidViewModel {

    private static final String TAG = "MainViewModel";

    public static final Set<String> SUPPORTED_EXTENSIONS = FileUtils.SUPPORTED_MEDIA_EXTENSIONS;

    public static class UserMessage extends UiMessageManager.UserMessage {
        public UserMessage(@NonNull String message) {
            super(message);
        }

        public UserMessage(@NonNull String message, @Nullable String actionLabel, @Nullable Runnable actionRunnable) {
            super(message, actionLabel, actionRunnable);
        }
    }

    public static class DriveConfirmationRequest extends ModelDownloadManager.DriveConfirmationRequest {
        public DriveConfirmationRequest(@NonNull String modelName, @NonNull String driveUrl) {
            super(modelName, driveUrl);
        }
    }

    private final SettingsManager settingsManager;
    private final ModelRepository modelRepository;
    private final SharedHistoryStorage sharedHistoryStorage;
    private final TaskRepository taskRepository;
    private final WhisperService whisperService = WhisperService.INSTANCE;
    private final Handler mainHandler;
    private final AtomicBoolean isCleared = new AtomicBoolean(false);

    // Single-responsibility delegates
    private final AppExecutionStateTracker executionStateTracker;
    private final TaskExecutionCoordinator taskExecutionCoordinator;
    private final SharedMediaImporter sharedMediaImporter;
    private final ModelDownloadManager modelDownloadManager;
    private final UiMessageManager uiMessageManager;
    private final TaskUiStateCoordinator taskUiStateCoordinator;
    private final ModelInitializer modelInitializer;

    // Exposed LiveData streams derived from delegates
    public final LiveData<AppExecutionState> appExecutionState;
    private final MediatorLiveData<Boolean> _isExecutionBusy = new MediatorLiveData<>(false);
    public final LiveData<Boolean> isExecutionBusy = _isExecutionBusy;
    public final LiveData<Boolean> isProgressVisible;
    public final LiveData<Boolean> isBareState;
    public final LiveData<Boolean> showLogWindow;
    public static class PendingSharedModelTaskEvent {
        public final String taskKey;
        public final File file;
        private volatile boolean handled = false;

        public PendingSharedModelTaskEvent(String taskKey, File file) {
            this.taskKey = taskKey;
            this.file = file;
        }

        public boolean isHandled() {
            return handled;
        }

        public void markHandled() {
            this.handled = true;
        }
    }

    private final MutableLiveData<PendingSharedModelTaskEvent> _pendingSharedModelTaskEvent = new MutableLiveData<>();
    public final LiveData<PendingSharedModelTaskEvent> pendingSharedModelTaskEvent = _pendingSharedModelTaskEvent;

    public void consumePendingSharedModelTaskEvent() {
        PendingSharedModelTaskEvent event = _pendingSharedModelTaskEvent.getValue();
        if (event != null) {
            event.markHandled();
        }
    }

    @VisibleForTesting
    void setPendingSharedModelTaskEventForTesting(@Nullable PendingSharedModelTaskEvent event) {
        _pendingSharedModelTaskEvent.setValue(event);
    }

    public final LiveData<Integer> downloadProgress;
    public final LiveData<String> downloadingModelName;
    public final LiveData<String> loadingModelName;
    public final LiveData<UiMessageManager.UserMessage> userMessage;
    public final LiveData<ModelDownloadManager.DriveConfirmationRequest> driveConfirmationRequest;
    public final LiveData<String> newlyAddedTaskKey;
    public final LiveData<String> autoCopyTextEvent;
    public final LiveData<List<TaskCardUiState>> taskUiItems;

    private Observer<List<TaskEntry>> tasksExecutionStateObserver;

    public MainViewModel(@NonNull Application application) {
        super(application);
        App app = (App) application;
        this.taskRepository = TaskRepository.getInstance(application);
        this.settingsManager = app.getSettingsManager();
        this.modelRepository = app.getModelRepository();
        this.sharedHistoryStorage = app.getSharedHistoryStorage();
        this.mainHandler = HandlerCompat.createAsync(Looper.getMainLooper());

        this.executionStateTracker = new AppExecutionStateTracker(this.mainHandler);
        this.appExecutionState = this.executionStateTracker.appExecutionState;
        this.isProgressVisible = this.executionStateTracker.isProgressVisible;
        this.isBareState = this.settingsManager.isBareStateLiveData;

        this.uiMessageManager = new UiMessageManager();
        this.userMessage = this.uiMessageManager.userMessage;
        this.showLogWindow = this.uiMessageManager.showLogWindow;

        this.sharedMediaImporter = new SharedMediaImporter(
                application,
                sharedHistoryStorage,
                app.getExecutorService(),
                this::isFileBeingTranscribed
        );

        this.modelDownloadManager = new ModelDownloadManager(
                application,
                modelRepository,
                settingsManager,
                new ModelDownloadManager.DownloadEventListener() {
                    @Override
                    public void showUserMessage(@NonNull String message) {
                        uiMessageManager.showUserMessage(message);
                    }

                    @Override
                    public void incrementProgress() {
                        executionStateTracker.incrementProgress();
                    }

                    @Override
                    public void decrementProgress() {
                        executionStateTracker.decrementProgress();
                    }
                },
                this::isOfflineTransactionOrShareEventActive,
                this::isOfflineModelInUse,
                this.mainHandler
        );
        this.downloadProgress = this.modelDownloadManager.downloadProgress;
        this.downloadingModelName = this.modelDownloadManager.downloadingModelName;
        this.loadingModelName = this.modelDownloadManager.loadingModelName;
        this.driveConfirmationRequest = this.modelDownloadManager.driveConfirmationRequest;

        this.taskExecutionCoordinator = new TaskExecutionCoordinator(
                application,
                taskRepository,
                new TaskExecutionCoordinator.CompletionCallback() {
                    @Override
                    public void onTaskSucceeded(@NonNull String resultText) {
                        taskUiStateCoordinator.checkAndAutoCopy(resultText);
                    }

                    @Override
                    public void onTaskSucceeded(@NonNull TaskEntry entry) {
                        boolean autoCopyEnabled = entry.executionConfig != null
                                ? entry.executionConfig.autoCopyOnCompletion
                                : settingsManager.isAutoCopyEnabled();
                        taskUiStateCoordinator.checkAndAutoCopy(entry.resultText, autoCopyEnabled);
                    }

                    @Override
                    public void onTaskOutOfMemory() {
                        boolean isGemini = settingsManager.isGeminiSelected();
                        uiMessageManager.showUserMessage(
                                getApplication().getString(R.string.error_low_memory),
                                isGemini ? null : getApplication().getString(R.string.mode_online),
                                isGemini ? null : () -> settingsManager.setGeminiSelected(true)
                        );
                    }
                }
        );

        this.taskUiStateCoordinator = new TaskUiStateCoordinator(
                application,
                taskRepository,
                settingsManager,
                taskExecutionCoordinator
        );
        this.taskUiItems = this.taskUiStateCoordinator.taskUiItems;
        this.newlyAddedTaskKey = this.taskUiStateCoordinator.newlyAddedTaskKey;
        this.autoCopyTextEvent = this.taskUiStateCoordinator.autoCopyTextEvent;

        this.modelInitializer = new ModelInitializer(
                application,
                settingsManager,
                this::isOfflinePreWarmBlocked,
                this::isOfflinePreWarmBlockedInLock
        );

        init();
    }

    private boolean isOfflinePreWarmBlockedInLock() {
        if (isCleared.get()
                || modelDownloadManager.isModelTransferActive()
                || taskRepository.hasRunningOfflineTask()) {
            return true;
        }
        if (!settingsManager.isGeminiSelected()) {
            PendingSharedModelTaskEvent pendingEvent = _pendingSharedModelTaskEvent.getValue();
            return executionStateTracker.getExecutionState() != AppExecutionState.IDLE
                    || (pendingEvent != null && !pendingEvent.isHandled());
        }
        return false;
    }

    private boolean isOfflinePreWarmBlocked() {
        return isOfflinePreWarmBlockedInLock() || whisperService.isBusy();
    }

    public void preWarmOfflineModel() {
        if (modelInitializer == null || isOfflinePreWarmBlocked()) {
            return;
        }
        modelInitializer.preInitLocalModel();
    }

    private void init() {
        preWarmOfflineModel();

        refreshExecutionBusyState();
        _isExecutionBusy.addSource(this.appExecutionState, state -> refreshExecutionBusyState());
        _isExecutionBusy.addSource(this.taskRepository.isAnyTaskRunningLiveData, running -> refreshExecutionBusyState());
        _isExecutionBusy.addSource(this.settingsManager.isGeminiSelectedLiveData, gemini -> refreshExecutionBusyState());
        _isExecutionBusy.addSource(this._pendingSharedModelTaskEvent, event -> refreshExecutionBusyState());

        tasksExecutionStateObserver = tasks -> {
            taskExecutionCoordinator.reconcileRunningTasks(tasks);
            executionStateTracker.reconcileWithTasks(tasks);
        };
        taskRepository.getTasksLiveData().observeForever(tasksExecutionStateObserver);
    }

    private void refreshExecutionBusyState() {
        boolean busy = isExecutionBusy();
        if (!Objects.equals(_isExecutionBusy.getValue(), busy)) {
            _isExecutionBusy.setValue(busy);
        }
    }

    // App Execution State Delegation
    public AppExecutionState getExecutionState() {
        return executionStateTracker.getExecutionState();
    }

    public boolean isExecutionBusy() {
        return getExecutionState() != AppExecutionState.IDLE || hasRunningTranscriptionTask();
    }

    public boolean isBareState() {
        return settingsManager.isBareState();
    }

    public boolean isEngineReady(boolean forceGemini) {
        if (forceGemini) {
            String key = settingsManager.getGeminiApiKey();
            return key != null && !key.trim().isEmpty();
        }
        return !isBareState();
    }

    public void updateExecutionState(AppExecutionState newState) {
        executionStateTracker.updateExecutionState(newState);
    }

    private boolean hasRunningTranscriptionTask() {
        return taskRepository.hasRunningTask();
    }

    public void finishRecording() {
        executionStateTracker.finishRecording(hasRunningTranscriptionTask());
    }

    public void deleteFileAsync(@Nullable File file) {
        sharedHistoryStorage.deleteFileAsync(file);
    }

    private void deleteFileIfNotTranscribingAsync(@Nullable File file) {
        if (file == null || isFileBeingTranscribed(file)) {
            return;
        }
        deleteFileAsync(file);
    }

    // UI Messaging Delegation
    public void clearUserMessage() {
        uiMessageManager.clearUserMessage();
    }

    public void showUserMessage(String message) {
        uiMessageManager.showUserMessage(message);
    }

    public void showUserMessage(String message, String actionLabel, Runnable action) {
        uiMessageManager.showUserMessage(message, actionLabel, action);
    }

    public void requestShowLogWindow() {
        uiMessageManager.requestShowLogWindow();
    }

    public void onLogWindowShown() {
        uiMessageManager.onLogWindowShown();
    }

    // Task UI State Delegation
    public void consumeNewlyAddedTaskKey() {
        taskUiStateCoordinator.consumeNewlyAddedTaskKey();
    }

    public void consumeAutoCopyTextEvent() {
        taskUiStateCoordinator.consumeAutoCopyTextEvent();
    }

    // Task Execution Operations Delegation
    public boolean isFileBeingTranscribed(File file) {
        return taskRepository.isFileBeingTranscribed(file) || sharedMediaImporter.isFileInFlight(file);
    }

    private void clearInFlightImportFiles(@Nullable Uri uri, @Nullable File preparedFile) {
        sharedMediaImporter.clearFileInFlight(FileUtils.getFileFromUri(uri));
        sharedMediaImporter.clearFileInFlight(preparedFile);
    }

    /**
     * Whether the global offline model must stay fixed: an offline task is running or the native engine is busy,
     * or (in offline mode) a shared URI is being prepared or a shared-model-task event is still awaiting the user.
     * Parked {@code MODEL_MISSING} cards do not count: they hold no native context and are waiting for a model.
     * Intentionally separate from {@link #isExecutionBusy()}, which is the broader configuration lock.
     */
    public boolean isOfflineTransactionOrShareEventActive() {
        boolean offlineTaskRunning = taskRepository.hasRunningOfflineTask() || whisperService.isBusy();
        boolean isOfflineMode = !settingsManager.isGeminiSelected();
        PendingSharedModelTaskEvent pendingEvent = _pendingSharedModelTaskEvent.getValue();
        boolean shareEventActive = isOfflineMode && (
                executionStateTracker.getExecutionState() != AppExecutionState.IDLE
                        || (pendingEvent != null && !pendingEvent.isHandled())
        );
        return offlineTaskRunning || shareEventActive;
    }

    public boolean isOfflineModelInUse(@Nullable String modelName) {
        if (modelName == null || modelName.trim().isEmpty()) {
            return false;
        }
        String baseName = new File(modelName.trim()).getName();
        if (taskRepository.isOfflineModelInUse(baseName)) {
            return true;
        }
        return whisperService.isBusy() && LocalWhisper.INSTANCE.getCurrentModelName() != null && LocalWhisper.INSTANCE.getCurrentModelName().endsWith(baseName);
    }

    @Nullable
    public TaskEntry getFirstRunningTask() {
        return taskRepository.getFirstRunningTask();
    }

    public void startTranscriptionTask(@NonNull File file) {
        startTranscriptionTask(file, false);
    }

    public void startTranscriptionTask(@NonNull File file, boolean forceGemini) {
        if (isCleared.get()) {
            return;
        }
        boolean isGemini = forceGemini || settingsManager.isGeminiSelected();
        if (!isGemini && (FileUtils.isImageFile(file.getName()) || FileUtils.isTextFile(file.getName()))) {
            showUserMessage(
                    getApplication().getString(R.string.image_text_requires_gemini),
                    getApplication().getString(R.string.mode_online),
                    () -> {
                        settingsManager.setGeminiSelected(true);
                        startTranscriptionTask(file);
                    }
            );
            return;
        }
        TaskExecutionConfig config = TaskExecutionConfig.fromSettings(settingsManager, isGemini, null);
        String taskKey = taskExecutionCoordinator.startTask(file, config);
        if (taskKey == null || taskKey.isEmpty()) {
            return;
        }
        taskUiStateCoordinator.notifyNewlyAddedTask(taskKey);
    }

    public void startTranscriptionTaskWithOverride(
            @NonNull File file,
            boolean useGemini,
            @Nullable String modelOverride
    ) {
        if (isCleared.get()) {
            return;
        }
        if (!useGemini && (FileUtils.isImageFile(file.getName()) || FileUtils.isTextFile(file.getName()))) {
            showUserMessage(getApplication().getString(R.string.image_text_requires_gemini));
            return;
        }
        TaskExecutionConfig config = TaskExecutionConfig.fromSettings(settingsManager, useGemini, modelOverride);
        String taskKey = taskExecutionCoordinator.startTask(file, config);
        if (taskKey == null || taskKey.isEmpty()) {
            return;
        }
        taskUiStateCoordinator.notifyNewlyAddedTask(taskKey);
    }

    public void removeTaskEntry(@NonNull String taskKey) {
        taskExecutionCoordinator.removeTask(taskKey);
    }

    public void resendTask(@NonNull String taskKey, @Nullable File file, @Nullable String modelName, boolean useGemini) {
        if (file == null) return;
        TaskExecutionConfig config = TaskExecutionConfig.fromSettings(settingsManager, useGemini, modelName);
        taskExecutionCoordinator.resendTask(taskKey, file, config);
    }

    public void startPendingModelTask(@NonNull String taskKey, @NonNull File file, @Nullable String modelName, boolean useGemini) {
        TaskExecutionConfig config = TaskExecutionConfig.fromSettings(settingsManager, useGemini, modelName);
        taskExecutionCoordinator.startPendingModelTask(taskKey, file, config);
    }

    public void updateTaskEntryFile(@NonNull String taskKey, @NonNull File newFile) {
        taskRepository.updateTaskFile(taskKey, newFile);
    }

    public void toggleSummaryExpanded(@NonNull String taskKey) {
        taskRepository.toggleSummaryExpanded(taskKey);
    }

    public void toggleTranscriptionExpanded(@NonNull String taskKey) {
        taskRepository.toggleTranscriptionExpanded(taskKey);
    }

    public void toggleCardExpanded(@NonNull String taskKey) {
        taskRepository.toggleCardExpanded(taskKey);
    }

    public void updateAllTaskExpandStates(boolean isSummaryExpanded, boolean isTranscriptionExpanded) {
        taskRepository.updateAllTaskExpandStates(isSummaryExpanded, isTranscriptionExpanded);
    }

    public void setOtherTasksMinimized(@NonNull String keepTaskKey) {
        taskRepository.setOtherTasksMinimized(keepTaskKey);
    }

    public void clearTaskEntries() {
        taskExecutionCoordinator.clearAllTasks();
    }

    // Model Download Delegation
    public void loadLocalModel(String modelName, java.util.function.Consumer<Boolean> onComplete) {
        modelDownloadManager.loadLocalModel(modelName, onComplete);
    }

    public void loadLocalModel(String modelName, boolean persistAsGlobalDefault, java.util.function.Consumer<Boolean> onComplete) {
        modelDownloadManager.loadLocalModel(modelName, persistAsGlobalDefault, onComplete);
    }

    public void importLocalModel(android.net.Uri uri, java.util.function.Consumer<Boolean> onComplete) {
        modelDownloadManager.importLocalModelFromUri(uri, onComplete);
    }

    public void importLocalModel(android.net.Uri uri, boolean persistAsGlobalDefault, java.util.function.Consumer<Boolean> onComplete) {
        modelDownloadManager.importLocalModelFromUri(uri, persistAsGlobalDefault, onComplete);
    }

    public boolean isDownloadDialogDismissedToBackground() {
        return modelDownloadManager.isDownloadDialogDismissedToBackground();
    }

    public void dismissDownloadDialogToBackground() {
        modelDownloadManager.dismissDownloadDialogToBackground();
    }

    public void restoreDownloadDialogFromBackground() {
        modelDownloadManager.restoreDownloadDialogFromBackground();
    }

    public void cancelDownload() {
        modelDownloadManager.cancelDownload();
    }

    public void onDriveUrlResolved(String modelName, String directUrl, String cookies) {
        modelDownloadManager.onDriveUrlResolved(modelName, directUrl, cookies);
    }

    public void deleteDownloadedModel(String modelName) {
        modelDownloadManager.deleteDownloadedModel(modelName);
    }

    // Shared Media Import Delegation
    public void handleSharedUri(Uri uri, String originalFileName) {
        handleSharedUri(uri, originalFileName, true, null);
    }

    public void handleSharedUri(Uri uri, String originalFileName, boolean autoTranscribe) {
        handleSharedUri(uri, originalFileName, autoTranscribe, null);
    }

    public void handleSharedUri(
            Uri uri,
            String originalFileName,
            boolean autoTranscribe,
            @Nullable File tempSourceToDeleteAfterCopy
    ) {
        handleSharedUri(uri, originalFileName, autoTranscribe, tempSourceToDeleteAfterCopy, false);
    }

    public void handleSharedUri(
            Uri uri,
            String originalFileName,
            boolean autoTranscribe,
            @Nullable File tempSourceToDeleteAfterCopy,
            boolean forceGemini
    ) {
        handleSharedUri(uri, originalFileName, autoTranscribe, tempSourceToDeleteAfterCopy, forceGemini ? Boolean.TRUE : null, null);
    }

    public void handleSharedUri(
            Uri uri,
            String originalFileName,
            boolean autoTranscribe,
            @Nullable File tempSourceToDeleteAfterCopy,
            @Nullable Boolean overrideUseGemini,
            @Nullable String overrideModelName
    ) {
        AppExecutionState currentState = getExecutionState();
        if (currentState == AppExecutionState.RECORDING) {
            if (tempSourceToDeleteAfterCopy != null) {
                deleteFileIfNotTranscribingAsync(tempSourceToDeleteAfterCopy);
            }
            showUserMessage(getApplication().getString(R.string.system_busy_recording));
            return;
        }
        sharedMediaImporter.importUri(
                uri,
                originalFileName,
                autoTranscribe,
                tempSourceToDeleteAfterCopy,
                new SharedMediaImporter.ImportCallback() {
                    @Override
                    public void onImportStarting() {
                        executionStateTracker.beginSharedUriPreparation();
                    }

                    @Override
                    public void onImportRollback() {
                        executionStateTracker.decrementProgress();
                        executionStateTracker.finishSharedUriPreparation(MainViewModel.this::hasRunningTranscriptionTask);
                    }

                    @Override
                    public void onStageChanged(@NonNull SharedMediaImporter.ImportStage stage) {
                        if (stage == SharedMediaImporter.ImportStage.COPYING) {
                            showUserMessage(getApplication().getString(R.string.copying_shared_file));
                        } else if (stage == SharedMediaImporter.ImportStage.CONVERTING) {
                            showUserMessage(getApplication().getString(R.string.converting_shared_file));
                        }
                    }

                    @Override
                    public void onPrepared(@NonNull File preparedFile, boolean shouldAutoTranscribe) {
                        boolean ready;
                        if (overrideUseGemini != null) {
                            if (overrideUseGemini) {
                                ready = isEngineReady(true);
                            } else {
                                String targetModel = (overrideModelName != null && !overrideModelName.trim().isEmpty())
                                        ? overrideModelName.trim()
                                        : settingsManager.getModelName();
                                ready = ModelRepository.verifyModel(getApplication(), targetModel)
                                        || (LocalWhisper.INSTANCE.isInitialized()
                                            && targetModel != null
                                            && LocalWhisper.INSTANCE.getCurrentModelName() != null
                                            && LocalWhisper.INSTANCE.getCurrentModelName().endsWith(targetModel));
                            }
                        } else {
                            ready = isEngineReady(false);
                        }
                        boolean effectiveAutoTranscribe = shouldAutoTranscribe && ready;
                        if (effectiveAutoTranscribe) {
                            if (isCleared.get()) {
                                clearInFlightImportFiles(uri, preparedFile);
                                executionStateTracker.finishSharedUriPreparation(MainViewModel.this::hasRunningTranscriptionTask);
                                return;
                            }
                            mainHandler.post(() -> {
                                try {
                                    if (!isCleared.get()) {
                                        if (overrideUseGemini != null || overrideModelName != null) {
                                            boolean effectiveUseGemini = overrideUseGemini != null
                                                    ? overrideUseGemini
                                                    : settingsManager.isGeminiSelected();
                                            startTranscriptionTaskWithOverride(preparedFile, effectiveUseGemini, overrideModelName);
                                        } else {
                                            startTranscriptionTask(preparedFile, false);
                                        }
                                    }
                                } finally {
                                    clearInFlightImportFiles(uri, preparedFile);
                                    executionStateTracker.completeSharedUriPreparationOnMainThread(hasRunningTranscriptionTask());
                                }
                            });
                        } else {
                            mainHandler.post(() -> {
                                try {
                                    if (!isCleared.get()) {
                                        String taskKey = taskExecutionCoordinator.createPendingModelTask(preparedFile);
                                        if (taskKey != null) {
                                            taskUiStateCoordinator.notifyNewlyAddedTask(taskKey);
                                            _pendingSharedModelTaskEvent.setValue(new PendingSharedModelTaskEvent(taskKey, preparedFile));
                                        }
                                    }
                                } finally {
                                    clearInFlightImportFiles(uri, preparedFile);
                                    executionStateTracker.finishSharedUriPreparation(MainViewModel.this::hasRunningTranscriptionTask);
                                }
                            });
                        }
                    }

                    @Override
                    public void onFailed(@NonNull SharedMediaImporter.ImportError error, @Nullable Throwable cause) {
                        switch (error) {
                            case REJECTED:
                                showUserMessage(getApplication().getString(R.string.error_stream_read_failed));
                                break;
                            case STREAM_READ_FAILED:
                                showUserMessage(
                                        getApplication().getString(R.string.error_stream_read_failed),
                                        getApplication().getString(R.string.action_view_logs_short),
                                        uiMessageManager::requestShowLogWindow
                                );
                                break;
                            case MEDIACODEC_FAILED:
                                showUserMessage(
                                        getApplication().getString(R.string.error_mediacodec_decoder_failed),
                                        getApplication().getString(R.string.action_view_logs_short),
                                        uiMessageManager::requestShowLogWindow
                                );
                                break;
                            case CONVERSION_FAILED:
                                showUserMessage(
                                        getApplication().getString(R.string.error_conversion_failed),
                                        getApplication().getString(R.string.action_view_logs_short),
                                        uiMessageManager::requestShowLogWindow
                                );
                                break;
                        }
                    }

                    @Override
                    public void onPreparationFinished() {
                        executionStateTracker.finishSharedUriPreparation(MainViewModel.this::hasRunningTranscriptionTask);
                    }

                    @Override
                    public void onWorkerFinished() {
                        executionStateTracker.decrementProgress();
                    }
                }
        );
    }

    public File getSharedFilesDir() {
        return sharedHistoryStorage.getSharedDir();
    }

    public void clearAllResources() {
        clearAllResources(true);
    }

    public void clearAllResources(boolean unloadNativeModel) {
        if (isExecutionBusy()) {
            showUserMessage(getApplication().getString(R.string.cannot_clear_running_tasks));
            return;
        }
        clearTaskEntries();
        executionStateTracker.reconcileWithRunningTask(hasRunningTranscriptionTask());
        whisperService.release(unloadNativeModel);
        modelDownloadManager.cancelDownload();
    }

    @Override
    protected void onCleared() {
        super.onCleared();
        isCleared.set(true);
        if (mainHandler != null) {
            mainHandler.removeCallbacksAndMessages(null);
        }
        _isExecutionBusy.removeSource(this.appExecutionState);
        _isExecutionBusy.removeSource(this.taskRepository.isAnyTaskRunningLiveData);
        _isExecutionBusy.removeSource(this.settingsManager.isGeminiSelectedLiveData);
        _isExecutionBusy.removeSource(this._pendingSharedModelTaskEvent);
        if (tasksExecutionStateObserver != null) {
            taskRepository.getTasksLiveData().removeObserver(tasksExecutionStateObserver);
        }
        taskExecutionCoordinator.dispose();
        taskUiStateCoordinator.dispose();
    }
}
