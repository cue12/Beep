package il.co.bensavit.beep;

import android.app.Application;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.media.MediaCodec;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.os.Process;
import android.widget.Toast;
import android.annotation.SuppressLint;

import androidx.annotation.Keep;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.os.HandlerCompat;
import androidx.lifecycle.AndroidViewModel;
import androidx.lifecycle.LiveData;
import androidx.lifecycle.MediatorLiveData;
import androidx.lifecycle.MutableLiveData;
import androidx.lifecycle.Observer;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;
import java.util.function.Supplier;

import il.co.bensavit.beep.app.App;
import il.co.bensavit.beep.data.AppExecutionState;
import il.co.bensavit.beep.data.ModelRepository;
import il.co.bensavit.beep.data.SettingsManager;
import il.co.bensavit.beep.data.TaskEntry;
import il.co.bensavit.beep.data.TaskRepository;
import il.co.bensavit.beep.data.TaskStatus;
import il.co.bensavit.beep.services.GeminiService;
import il.co.bensavit.beep.services.WhisperService;
import il.co.bensavit.beep.single.LocalWhisper;
import il.co.bensavit.beep.ui.adapter.TaskCardUiState;
import il.co.bensavit.beep.ui.adapter.TaskCardUiStateMapper;
import il.co.bensavit.beep.ui.adapter.TaskProgress;
import il.co.bensavit.beep.ui.adapter.TaskResultParser;
import il.co.bensavit.beep.utils.AssetUtils;
import il.co.bensavit.beep.utils.AudioConverter;
import il.co.bensavit.beep.utils.FileUtils;
import il.co.bensavit.beep.utils.Logger;
import il.co.bensavit.beep.utils.StorageUtils;

/**
 * ViewModel responsible for application-level settings, model repository management,
 * Gemini configuration, audio file sharing/conversion, and managing task ViewModelStores.
 *
 * <p>Architectural Role: Reactive bridge following the Single Source of Truth (SSOT) pattern.
 * Consumes persistent state from SSOT data authorities ({@link SettingsManager} and {@link ModelRepository})
 * and exposes read-only {@link LiveData} streams to the UI layer ({@link MainActivity}).</p>
 *
 * <p><b>Architecture Metadata:</b></p>
 * <ul>
 *   <li><b>Threading Model:</b> Main Thread (UI Thread / State Owner) - Dispatches background tasks and posts LiveData</li>
 *   <li><b>Singleton / Scope:</b> ViewModel-Scoped (Activity ViewModel store scope)</li>
 *   <li><b>Architectural Role:</b> Presentation ViewModel / UI State Holder</li>
 *   <li><b>Statefulness:</b> Stateful (Holds active LiveData streams, task entries, and ViewModelStores)</li>
 * </ul>
 */
@Keep
public class MainViewModel extends AndroidViewModel {

    private static final String TAG = "MainViewModel";

    private final SettingsManager settingsManager;
    private final ModelRepository modelRepository;
    private final WhisperService whisperService = WhisperService.INSTANCE;
    private final ExecutorService executorService;
    private final Handler mainHandler;

    public static final Set<String> SUPPORTED_EXTENSIONS = FileUtils.SUPPORTED_MEDIA_EXTENSIONS;

    private final MutableLiveData<AppExecutionState> _appExecutionState = new MutableLiveData<>(AppExecutionState.IDLE);
    public final LiveData<AppExecutionState> appExecutionState = _appExecutionState;
    private Observer<List<TaskEntry>> tasksExecutionStateObserver;

    public AppExecutionState getExecutionState() {
        AppExecutionState state = _appExecutionState.getValue();
        return state != null ? state : AppExecutionState.IDLE;
    }

    public void updateExecutionState(AppExecutionState newState) {
        if (isOnMainThread()) {
            _appExecutionState.setValue(newState);
        } else {
            _appExecutionState.postValue(newState);
        }
    }

    @NonNull
    static AppExecutionState resolveExecutionStateForTasks(
            @Nullable AppExecutionState current,
            boolean hasRunningTask
    ) {
        if (hasRunningTask) {
            if (current == null || current == AppExecutionState.IDLE) {
                return AppExecutionState.TRANSCRIBING;
            }
            return current;
        }
        if (current == AppExecutionState.TRANSCRIBING) {
            return AppExecutionState.IDLE;
        }
        return current != null ? current : AppExecutionState.IDLE;
    }

    @NonNull
    static AppExecutionState resolveExecutionStateAfterRecording(
            @Nullable AppExecutionState current,
            boolean hasRunningTask
    ) {
        if (current == null || current == AppExecutionState.RECORDING) {
            return hasRunningTask ? AppExecutionState.TRANSCRIBING : AppExecutionState.IDLE;
        }
        return current;
    }

    static boolean hasRunningTask(@Nullable List<TaskEntry> tasks) {
        if (tasks != null) {
            for (TaskEntry entry : tasks) {
                if (entry != null && entry.status == TaskStatus.RUNNING) {
                    return true;
                }
            }
        }
        return false;
    }

    static boolean hasActiveTranscriptionWork(
            boolean hasRunningTask,
            int activeSharedUriPreparations
    ) {
        return hasRunningTask || activeSharedUriPreparations > 0;
    }

    private final AtomicInteger activeSharedUriPreparations = new AtomicInteger(0);

    private boolean hasRunningTranscriptionTask() {
        return hasRunningTask(taskRepository.getTasksSnapshot());
    }

    private boolean hasActiveTranscriptionWork(boolean hasRunningTask) {
        return hasActiveTranscriptionWork(
                hasRunningTask,
                activeSharedUriPreparations.get()
        );
    }

    public void finishRecording() {
        AppExecutionState current = getExecutionState();
        AppExecutionState next = resolveExecutionStateAfterRecording(
                current,
                hasActiveTranscriptionWork(hasRunningTranscriptionTask())
        );
        if (next != current) {
            updateExecutionState(next);
        }
    }

    private void completeSharedUriPreparationOnMainThread() {
        activeSharedUriPreparations.updateAndGet(v -> Math.max(0, v - 1));
        AppExecutionState current = getExecutionState();
        AppExecutionState next = resolveExecutionStateForTasks(
                current,
                hasActiveTranscriptionWork(hasRunningTranscriptionTask())
        );
        if (next != current) {
            updateExecutionState(next);
        }
    }

    private void finishSharedUriPreparation() {
        if (isOnMainThread()) {
            completeSharedUriPreparationOnMainThread();
        } else {
            mainHandler.post(this::completeSharedUriPreparationOnMainThread);
        }
    }

    static boolean isOnMainThread() {
        Looper mainLooper = Looper.getMainLooper();
        return mainLooper != null && Looper.myLooper() == mainLooper;
    }

    private void deleteFileIfNotTranscribingAsync(@Nullable File file) {
        if (file == null || isFileBeingTranscribed(file)) {
            return;
        }
        deleteFileAsync(file);
    }

    private void cleanupFileIfNotTranscribing(@Nullable File file) {
        if (file == null || isFileBeingTranscribed(file)) {
            return;
        }
        cleanupFile(file);
    }

    public void deleteFileAsync(@Nullable File file) {
        deleteFileWithExecutor(executorService, file, isOnMainThread(), this::cleanupFile);
    }

    static void deleteFileWithExecutor(
            @NonNull ExecutorService executorService,
            @Nullable File file,
            boolean isMainThread,
            @NonNull Consumer<File> syncFallbackDeleter
    ) {
        if (file == null) return;
        try {
            executorService.execute(() -> {
                try {
                    if (file.exists() && !file.delete()) {
                        Logger.w(TAG, "Failed to delete file asynchronously: " + file.getAbsolutePath());
                    }
                } catch (Exception e) {
                    Logger.e(TAG, "Exception deleting file asynchronously", e);
                }
            });
        } catch (RejectedExecutionException e) {
            Logger.w(TAG, "Failed to schedule async file deletion for " + file.getAbsolutePath() + ": " + e.getMessage());
            if (!isMainThread) {
                syncFallbackDeleter.accept(file);
            }
        }
    }

    private final AtomicInteger activeProgressCount = new AtomicInteger(0);
    private final MutableLiveData<Boolean> _isProgressVisible = new MutableLiveData<>(false);
    public final LiveData<Boolean> isProgressVisible = _isProgressVisible;

    private void incrementProgress() {
        if (activeProgressCount.getAndIncrement() == 0) {
            _isProgressVisible.postValue(true);
        }
    }

    private void decrementProgress() {
        int count = activeProgressCount.decrementAndGet();
        if (count <= 0) {
            activeProgressCount.set(0);
            _isProgressVisible.postValue(false);
        }
    }

    private final MutableLiveData<Boolean> _isGeminiSelected = new MutableLiveData<>(false);
    public final LiveData<Boolean> isGeminiSelected = _isGeminiSelected;

    private final MutableLiveData<Boolean> _isGeminiSummaryEnabled = new MutableLiveData<>(true);
    public final LiveData<Boolean> isGeminiSummaryEnabled = _isGeminiSummaryEnabled;

    private final MutableLiveData<Boolean> _isVibrationEnabled = new MutableLiveData<>(true);
    public final LiveData<Boolean> isVibrationEnabledLiveData = _isVibrationEnabled;

    private final MutableLiveData<Boolean> _isAutoCopyEnabled = new MutableLiveData<>(false);
    public final LiveData<Boolean> isAutoCopyEnabledLiveData = _isAutoCopyEnabled;

    private final MutableLiveData<Integer> _transcriptionTimeoutMinutes = new MutableLiveData<>(SettingsManager.DEFAULT_TIMEOUT_MINUTES);
    public final LiveData<Integer> transcriptionTimeoutMinutes = _transcriptionTimeoutMinutes;

    private final MutableLiveData<String> _currentModelName = new MutableLiveData<>(null);
    public final LiveData<String> currentModelName = _currentModelName;

    private final MutableLiveData<Boolean> _isSortTasksNewestFirst = new MutableLiveData<>(true);
    public final LiveData<Boolean> isSortTasksNewestFirst = _isSortTasksNewestFirst;

    private final MutableLiveData<String> _geminiModelName = new MutableLiveData<>("auto");
    public final LiveData<String> geminiModelName = _geminiModelName;

    private final MutableLiveData<List<String>> _geminiModels = new MutableLiveData<>(new ArrayList<>());
    public final LiveData<List<String>> geminiModels = _geminiModels;

    private final MutableLiveData<Boolean> _isFetchingGeminiModels = new MutableLiveData<>(false);
    public final LiveData<Boolean> isFetchingGeminiModels = _isFetchingGeminiModels;

    private final MutableLiveData<Boolean> _showLogWindow = new MutableLiveData<>(false);
    public final LiveData<Boolean> showLogWindow = _showLogWindow;

    private final MutableLiveData<Integer> _downloadProgress = new MutableLiveData<>(-1);
    public final LiveData<Integer> downloadProgress = _downloadProgress;

    private final MutableLiveData<String> _downloadingModelName = new MutableLiveData<>(null);
    public final LiveData<String> downloadingModelName = _downloadingModelName;

    public static class UserMessage {
        public final String message;
        public final String actionLabel;
        public final Runnable actionRunnable;

        public UserMessage(String message) {
            this(message, null, null);
        }

        public UserMessage(String message, String actionLabel, Runnable actionRunnable) {
            this.message = message;
            this.actionLabel = actionLabel;
            this.actionRunnable = actionRunnable;
        }
    }

    private final MutableLiveData<UserMessage> _userMessage = new MutableLiveData<>(null);
    public final LiveData<UserMessage> userMessage = _userMessage;

    public void clearUserMessage() {
        _userMessage.setValue(null);
    }

    public void showUserMessage(String message) {
        _userMessage.postValue(new UserMessage(message));
    }

    public void showUserMessage(String message, String actionLabel, Runnable action) {
        _userMessage.postValue(new UserMessage(message, actionLabel, action));
    }

    public static class DriveConfirmationRequest {
        public final String modelName;
        public final String driveUrl;

        public DriveConfirmationRequest(String modelName, String driveUrl) {
            this.modelName = modelName;
            this.driveUrl = driveUrl;
        }
    }

    private final MutableLiveData<DriveConfirmationRequest> _driveConfirmationRequest = new MutableLiveData<>(null);
    public final LiveData<DriveConfirmationRequest> driveConfirmationRequest = _driveConfirmationRequest;

    private final MutableLiveData<String> _language = new MutableLiveData<>("auto");
    public final LiveData<String> language = _language;

    private final MutableLiveData<String> _newlyAddedTaskKey = new MutableLiveData<>(null);
    public final LiveData<String> newlyAddedTaskKey = _newlyAddedTaskKey;

    public void consumeNewlyAddedTaskKey() {
        if (_newlyAddedTaskKey.getValue() != null) {
            _newlyAddedTaskKey.setValue(null);
        }
    }

    private final TaskRepository taskRepository;
    private final TaskExecutionCoordinator taskExecutionCoordinator;
    private final AtomicBoolean isCleared = new AtomicBoolean(false);
    private final MediatorLiveData<List<TaskCardUiState>> _taskUiItems = new MediatorLiveData<>();
    public final LiveData<List<TaskCardUiState>> taskUiItems = _taskUiItems;

    public boolean isFileBeingTranscribed(File file) {
        return taskRepository.isFileBeingTranscribed(file);
    }

    public void startTranscriptionTask(@NonNull File file) {
        if (isCleared.get()) {
            return;
        }
        boolean isGemini = Boolean.TRUE.equals(_isGeminiSelected.getValue());
        String selectedLang = _language.getValue();
        String lang = (selectedLang != null) ? selectedLang : "auto";
        String initialModel = isGemini ? null : _currentModelName.getValue();

        String taskKey = taskExecutionCoordinator.startTask(file, lang, isGemini, initialModel);
        if (taskKey == null || taskKey.isEmpty()) {
            return;
        }
        if (isOnMainThread()) {
            _newlyAddedTaskKey.setValue(taskKey);
        } else {
            _newlyAddedTaskKey.postValue(taskKey);
        }
    }

    public void removeTaskEntry(@NonNull String taskKey) {
        taskExecutionCoordinator.removeTask(taskKey);
    }

    public void resendTask(@NonNull String taskKey, @Nullable File file, @Nullable String modelName, boolean useGemini) {
        if (file == null) return;
        String selectedLang = _language.getValue();
        String lang = (selectedLang != null) ? selectedLang : "auto";
        taskExecutionCoordinator.resendTask(taskKey, file, lang, modelName, useGemini);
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

    private final File mSharedDir;
    private static final int MAX_HISTORY_FILES = 50;

    public MainViewModel(@NonNull Application application) {
        super(application);
        App app = (App) application;
        this.taskRepository = TaskRepository.getInstance(application);
        this.settingsManager = app.getSettingsManager();
        this.modelRepository = app.getModelRepository();
        this.executorService = app.getExecutorService();
        this.mainHandler = HandlerCompat.createAsync(Looper.getMainLooper());
        this.taskExecutionCoordinator = new TaskExecutionCoordinator(
                application,
                taskRepository,
                new TaskExecutionCoordinator.CompletionCallback() {
                    @Override
                    public void onTaskSucceeded(@NonNull String resultText) {
                        checkAndAutoCopy(resultText);
                    }

                    @Override
                    public void onTaskOutOfMemory() {
                        showUserMessage(
                                getApplication().getString(R.string.error_low_memory),
                                getApplication().getString(R.string.mode_online),
                                () -> setGeminiSelected(true)
                        );
                    }
                }
        );

        mSharedDir = StorageUtils.getSharedDir(application);

        // Copy sample file if not exists or is empty so it will be shown in history
        executorService.execute(() -> {
            File sampleFile = new File(mSharedDir, "jfk.wav");
            if (!sampleFile.exists() || sampleFile.length() == 0) {
                if (sampleFile.exists() && !sampleFile.delete()) {
                    Logger.w(TAG, "Failed to delete corrupted or empty sample file before re-copying");
                }
                AssetUtils.copyFileFromAssets(application, "samples/jfk.wav", sampleFile);
            }
        });

        cleanupHistory();
        init();
    }

    private void cleanupHistory() {
        executorService.execute(() -> {
            File[] files = mSharedDir.listFiles(FileUtils.AUDIO_FILE_FILTER);
            if (files != null && files.length > MAX_HISTORY_FILES) {
                Arrays.sort(files, (f1, f2) -> Long.compare(f2.lastModified(), f1.lastModified()));
                for (int index = MAX_HISTORY_FILES; index < files.length; index++) {
                    if (!files[index].getName().equals("jfk.wav")) { // Keep sample file
                        if (files[index].delete()) {
                            Logger.d(TAG, "Deleted old history file: " + files[index].getName());
                        }
                    }
                }
            }
        });
    }

    private void init() {
        boolean geminiSelected = settingsManager.isGeminiSelected();
        _isGeminiSelected.setValue(geminiSelected);
        _isGeminiSummaryEnabled.setValue(settingsManager.isGeminiSummaryEnabled());
        _isVibrationEnabled.setValue(settingsManager.isVibrationEnabled());
        _isAutoCopyEnabled.setValue(settingsManager.isAutoCopyEnabled());
        _transcriptionTimeoutMinutes.setValue(settingsManager.getTranscriptionTimeoutMinutes());
        _isSortTasksNewestFirst.setValue(settingsManager.isSortTasksNewestFirst());
        _geminiModelName.setValue(settingsManager.getGeminiModelName());

        _language.setValue(settingsManager.getLanguage());

        String storedModelName = settingsManager.getModelName();
        _currentModelName.setValue(storedModelName);

        String apiKey = settingsManager.getGeminiApiKey();
        if (!apiKey.isEmpty()) {
            fetchGeminiModels();
        }

        if (!geminiSelected) {
            LocalWhisper.INSTANCE.setModelPath(StorageUtils.MODELS_DIR + "/" + storedModelName);
            if (il.co.bensavit.beep.data.ModelRepository.verifyModel(getApplication(), storedModelName)) {
                try {
                    LocalWhisper.INSTANCE.init(getApplication());
                } catch (Exception e) {
                    il.co.bensavit.beep.utils.Logger.e(TAG, "Error pre-initializing model", e);
                }
            }
        }

        tasksExecutionStateObserver = tasks -> {
            taskExecutionCoordinator.reconcileRunningTasks(tasks);
            boolean hasActiveWork = hasActiveTranscriptionWork(hasRunningTask(tasks));
            AppExecutionState current = getExecutionState();
            AppExecutionState next = resolveExecutionStateForTasks(current, hasActiveWork);
            if (next != current) {
                updateExecutionState(next);
            }
        };
        taskRepository.getTasksLiveData().observeForever(tasksExecutionStateObserver);

        setupTaskUiItemsMediator();
    }

    private void setupTaskUiItemsMediator() {
        _taskUiItems.addSource(taskRepository.getTasksLiveData(), tasks -> rebuildTaskUiItems());
        _taskUiItems.addSource(_isSortTasksNewestFirst, newestFirst -> rebuildTaskUiItems());
        _taskUiItems.addSource(taskExecutionCoordinator.taskProgressMap, progressMap -> rebuildTaskUiItems());
        _taskUiItems.addSource(_isGeminiSelected, selected -> rebuildTaskUiItems());
        _taskUiItems.addSource(_currentModelName, model -> rebuildTaskUiItems());
        _taskUiItems.addSource(_geminiModelName, model -> rebuildTaskUiItems());
    }

    private void rebuildTaskUiItems() {
        List<TaskEntry> tasks = taskRepository.getTasksLiveData().getValue();
        boolean newestFirst = isSortTasksNewestFirst();
        Map<String, TaskProgress> progressMap = taskExecutionCoordinator.taskProgressMap.getValue();
        String defaultModelName = Boolean.TRUE.equals(_isGeminiSelected.getValue())
                ? _geminiModelName.getValue()
                : _currentModelName.getValue();

        List<TaskCardUiState> previous = _taskUiItems.getValue();
        List<TaskCardUiState> next = TaskCardUiStateMapper.mapSortedList(
                tasks,
                newestFirst,
                progressMap,
                defaultModelName,
                previous
        );
        if (!Objects.equals(previous, next)) {
            _taskUiItems.setValue(next);
        }
    }

    public void setGeminiSelected(boolean selected) {
        _isGeminiSelected.setValue(selected);
        settingsManager.setGeminiSelected(selected);
    }

    public void setCurrentModelName(String modelName) {
        setCurrentModelName(modelName, true);
    }

    public void setCurrentModelName(String modelName, boolean save) {
        _currentModelName.setValue(modelName);
        if (save) {
            settingsManager.setModelName(modelName);
        }
    }

    public String getGeminiApiKey() {
        return settingsManager.getGeminiApiKey();
    }

    public void setGeminiApiKey(String key) {
        settingsManager.setGeminiApiKey(key);
        if (!key.isEmpty()) {
            fetchGeminiModels();
        }
    }

    public void fetchGeminiModels() {
        String apiKey = getGeminiApiKey();
        if (apiKey.isEmpty()) return;

        _isFetchingGeminiModels.setValue(true);
        GeminiService.INSTANCE.fetchGeminiModels(apiKey, models -> {
            _geminiModels.postValue(models);
            _isFetchingGeminiModels.postValue(false);
        }, error -> {
            Logger.e(TAG, "Failed to fetch Gemini models: " + error);
            _isFetchingGeminiModels.postValue(false);
        });
    }

    public String getGeminiModelName() {
        return settingsManager.getGeminiModelName();
    }

    public void setGeminiModel(String model) {
        settingsManager.setGeminiModelName(model);
        _geminiModelName.setValue(model);
    }

    public void testGeminiApiKey(String apiKey, java.util.function.Consumer<String> onSuccess, java.util.function.Consumer<String> onError) {
        GeminiService.INSTANCE.testApiKey(getApplication(), apiKey, onSuccess, onError);
    }

    public void loadLocalModel(String modelName, Runnable onComplete) {
        if (Boolean.TRUE.equals(TranscriptionTaskViewModel.isAnyTranscriptionRunning())) {
            showUserMessage("Cannot change model while transcription is running");
            if (onComplete != null) onComplete.run();
            return;
        }
        incrementProgress();
        modelRepository.loadLocalModel(modelName, new ModelRepository.ModelLoadCallback() {
            @Override
            public void onProgress(int progress) {
                _downloadProgress.postValue(progress);
            }

            @Override
            public void onDownloadStarted(String modelName) {
                _downloadProgress.postValue(0);
                _downloadingModelName.postValue(modelName);
            }

            @Override
            public void onHtmlConfirmationRequired(String modelName, String driveUrl) {
                _downloadingModelName.postValue(null);
                _driveConfirmationRequest.postValue(new DriveConfirmationRequest(modelName, driveUrl));
            }

            @Override
            public void onDownloadFinished() {
                _downloadingModelName.postValue(null);
                _downloadProgress.postValue(-1);
            }

            @Override
            public void onError(String modelName, boolean isDownloadError, boolean alreadyExists) {
                if (alreadyExists) {
                    Logger.e(TAG, getApplication().getString(R.string.model_already_exists, modelName));
                } else if (isDownloadError) {
                    Logger.e(TAG, getApplication().getString(R.string.error_download_failed));
                } else {
                    Logger.e(TAG, getApplication().getString(R.string.error_loading_model, modelName));
                }
                showUserMessage(getApplication().getString(R.string.error_loading_model, modelName));
            }

            @Override
            public void onSuccess(String modelName) {
                _currentModelName.postValue(modelName);
                if (il.co.bensavit.beep.utils.ModelUtils.isTinyModel(modelName)) {
                    showUserMessage(getApplication().getString(R.string.warning_tiny_model_testing_only));
                } else {
                    showUserMessage(getApplication().getString(R.string.model_loaded_ready, modelName));
                }
            }

            @Override
            public void onComplete() {
                mainHandler.post(() -> {
                    decrementProgress();
                    if (onComplete != null) onComplete.run();
                });
            }
        });
    }

    public void cancelDownload() {
        _driveConfirmationRequest.postValue(null);
        _downloadingModelName.postValue(null);
        _downloadProgress.postValue(-1);
        modelRepository.cancelDownload();
    }

    public void onDriveUrlResolved(String modelName, String directUrl, String cookies) {
        _driveConfirmationRequest.postValue(null);
        _downloadingModelName.postValue(modelName);
        modelRepository.onDriveUrlResolved(modelName, directUrl, cookies);
    }

    public void deleteDownloadedModel(String modelName) {
        modelRepository.deleteDownloadedModel(modelName);
    }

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
        AppExecutionState currentState = getExecutionState();
        if (currentState == AppExecutionState.RECORDING) {
            if (tempSourceToDeleteAfterCopy != null) {
                deleteFileIfNotTranscribingAsync(tempSourceToDeleteAfterCopy);
            }
            showUserMessage(getApplication().getString(R.string.system_busy_recording));
            return;
        }
        submitSharedUriPreparation(
                executorService,
                activeSharedUriPreparations,
                () -> {
                    updateExecutionState(AppExecutionState.TRANSCRIBING);
                    incrementProgress();
                },
                () -> {
                    int originalPriority = Process.THREAD_PRIORITY_DEFAULT;
                    try {
                        originalPriority = Process.getThreadPriority(Process.myTid());
                        Process.setThreadPriority(Process.THREAD_PRIORITY_DEFAULT);
                    } catch (Throwable t) {
                        Logger.w(TAG, "Failed to set thread priority for media handling: " + t.getMessage());
                    }
                    boolean completionScheduled = false;
                    try {
                        processSharedUri(uri, originalFileName, autoTranscribe, tempSourceToDeleteAfterCopy);
                        completionScheduled = true;
                    } finally {
                        if (!completionScheduled) {
                            finishSharedUriPreparation();
                        }
                        try {
                            Process.setThreadPriority(originalPriority);
                        } catch (Throwable ignored) {}
                        decrementProgress();
                    }
                },
                tempSourceToDeleteAfterCopy,
                this::cleanupFileIfNotTranscribing,
                () -> {
                    decrementProgress();
                    finishSharedUriPreparation();
                },
                () -> showUserMessage(getApplication().getString(R.string.error_stream_read_failed))
        );
    }

    static void submitSharedUriPreparation(
            @NonNull ExecutorService executor,
            @NonNull AtomicInteger activePreparations,
            @NonNull Runnable onEnterTranscribing,
            @NonNull Runnable backgroundTask,
            @Nullable File tempSourceToDeleteAfterCopy,
            @NonNull Consumer<File> directTempFileDeleter,
            @NonNull Runnable onRollbackStateAndProgress,
            @NonNull Runnable onRejectedUserError
    ) {
        activePreparations.incrementAndGet();
        onEnterTranscribing.run();
        try {
            executor.execute(backgroundTask);
        } catch (RejectedExecutionException e) {
            Logger.e(TAG, "Executor rejected shared URI preparation", e);
            if (tempSourceToDeleteAfterCopy != null) {
                directTempFileDeleter.accept(tempSourceToDeleteAfterCopy);
            }
            onRollbackStateAndProgress.run();
            onRejectedUserError.run();
        } catch (Throwable t) {
            if (tempSourceToDeleteAfterCopy != null) {
                directTempFileDeleter.accept(tempSourceToDeleteAfterCopy);
            }
            onRollbackStateAndProgress.run();
            throw t;
        }
    }

    @Nullable
    static File copySharedSourceAndCleanupTempFile(
            @NonNull Supplier<File> copyOperation,
            @Nullable File tempSourceToDeleteAfterCopy,
            @NonNull Consumer<File> tempFileDeleter
    ) {
        try {
            return copyOperation.get();
        } finally {
            if (tempSourceToDeleteAfterCopy != null) {
                tempFileDeleter.accept(tempSourceToDeleteAfterCopy);
            }
        }
    }

    static void cleanupCopiedFileOnProcessingFailure(
            @Nullable File copiedFile,
            @Nullable File tempSourceToDeleteAfterCopy,
            @NonNull Consumer<File> fileDeleter
    ) {
        if (copiedFile != null && tempSourceToDeleteAfterCopy == null) {
            fileDeleter.accept(copiedFile);
        }
    }

    private void processSharedUri(
            Uri uri,
            String originalFileName,
            boolean autoTranscribe,
            @Nullable File tempSourceToDeleteAfterCopy
    ) {
        showUserMessage(getApplication().getString(R.string.copying_shared_file));
        File copiedFile = copySharedSourceAndCleanupTempFile(
                () -> copyUriToSharedDir(uri, originalFileName),
                tempSourceToDeleteAfterCopy,
                this::cleanupFileIfNotTranscribing
        );
        if (copiedFile == null) {
            Logger.e(TAG, "handleSharedUri: copy failed for uri=" + uri);
            showUserMessage(getApplication().getString(R.string.error_stream_read_failed),
                    getApplication().getString(R.string.action_view_logs_short),
                    () -> _showLogWindow.postValue(true));
            finishSharedUriPreparation();
            return;
        }

        try {
            if (!isWavFile(copiedFile)) {
                showUserMessage(getApplication().getString(R.string.converting_shared_file));
            }
            File finalFile = prepareAudioFile(copiedFile);
            if (autoTranscribe) {
                if (isCleared.get()) {
                    finishSharedUriPreparation();
                    return;
                }
                mainHandler.post(() -> {
                    if (!isCleared.get()) {
                        startTranscriptionTask(finalFile);
                    }
                    completeSharedUriPreparationOnMainThread();
                });
            } else {
                showUserMessage(getApplication().getString(R.string.shared_file_saved_load_offline_model));
                finishSharedUriPreparation();
            }
        } catch (Exception e) {
            Logger.e(TAG, "handleSharedUri: processing failed", e);
            String errorMsg;
            if (isMediaCodecError(e)) {
                errorMsg = getApplication().getString(R.string.error_mediacodec_decoder_failed);
            } else {
                errorMsg = getApplication().getString(R.string.error_conversion_failed);
            }
            showUserMessage(errorMsg,
                    getApplication().getString(R.string.action_view_logs_short),
                    () -> _showLogWindow.postValue(true));
            cleanupCopiedFileOnProcessingFailure(copiedFile, tempSourceToDeleteAfterCopy, this::cleanupFile);
            finishSharedUriPreparation();
        }
    }

    private boolean isMediaCodecError(Throwable throwable) {
        Throwable current = throwable;
        while (current != null) {
            if (current instanceof MediaCodec.CodecException) {
                return true;
            }
            String message = current.getMessage();
            if (message != null && message.contains("MediaCodec")) {
                return true;
            }
            current = current.getCause();
        }
        return false;
    }

    private File copyUriToSharedDir(Uri uri, String originalFileName) {
        String baseName = (originalFileName != null) ? originalFileName : "shared_audio";
        String fileName = System.currentTimeMillis() + "_" + baseName;
        File rawFile = new File(getSharedFilesDir(), fileName);
        return AssetUtils.copyUriToFile(getApplication(), uri, rawFile);
    }

    private File prepareAudioFile(File copiedFile) throws IOException {
        if (isWavFile(copiedFile)) {
            return copiedFile;
        }

        return convertToWavAndCleanUp(copiedFile);
    }

    private boolean isWavFile(File file) {
        return file.getName().toLowerCase().endsWith(".wav");
    }

    private File convertToWavAndCleanUp(File sourceFile) throws IOException {
        File wavFile = createWavTargetFile(sourceFile);
        try {
            File convertedFile = AudioConverter.convertToWav(sourceFile, wavFile);
            if (!Objects.equals(convertedFile, sourceFile)) {
                cleanupFile(sourceFile);
            }
            return convertedFile;
        } catch (Exception e) {
            cleanupFile(wavFile);
            throw e;
        }
    }

    private File createWavTargetFile(File sourceFile) {
        String baseName = sourceFile.getName();
        int dotIndex = baseName.lastIndexOf('.');
        String wavName = (dotIndex != -1 ? baseName.substring(0, dotIndex) : baseName) + ".wav";
        return new File(getSharedFilesDir(), wavName);
    }

    private void cleanupFile(File file) {
        if (file != null && file.exists()) {
            if (!file.delete()) {
                Logger.w(TAG, "Failed to delete temporary file: " + file);
            }
        }
    }

    public File getSharedFilesDir() {
        return mSharedDir;
    }


    public SettingsManager getSettingsManager() {
        return settingsManager;
    }

    public boolean isTutorialShown() {
        return settingsManager.isTutorialShown();
    }

    public void setTutorialShown(boolean shown) {
        settingsManager.setTutorialShown(shown);
    }

    public void requestShowLogWindow() {
        _showLogWindow.setValue(true);
    }

    public void onLogWindowShown() {
        _showLogWindow.setValue(false);
    }

    public void clearAllResources() {
        clearAllResources(true);
    }

    public void clearAllResources(boolean unloadNativeModel) {
        if (TranscriptionTaskViewModel.isAnyTranscriptionRunning()) {
            showUserMessage(getApplication().getString(R.string.cannot_clear_running_tasks));
            return;
        }
        clearTaskEntries();
        AppExecutionState current = getExecutionState();
        AppExecutionState next = resolveExecutionStateForTasks(
                current,
                hasActiveTranscriptionWork(hasRunningTranscriptionTask())
        );
        if (next != current) {
            updateExecutionState(next);
        }
        whisperService.release(unloadNativeModel);
        modelRepository.cancelDownload();
    }

    public void setLanguage(String languageCode) {
        settingsManager.setLanguage(languageCode);
        _language.setValue(languageCode);
    }

    public boolean isSortTasksNewestFirst() {
        return !Boolean.FALSE.equals(_isSortTasksNewestFirst.getValue());
    }

    public void setSortTasksNewestFirst(boolean newestFirst) {
        settingsManager.setSortTasksNewestFirst(newestFirst);
        _isSortTasksNewestFirst.setValue(newestFirst);
    }

    public boolean isGeminiSummaryEnabled() {
        return settingsManager.isGeminiSummaryEnabled();
    }

    public void setGeminiSummaryEnabled(boolean enabled) {
        settingsManager.setGeminiSummaryEnabled(enabled);
        _isGeminiSummaryEnabled.setValue(enabled);
    }

    public boolean isVibrationEnabled() {
        return settingsManager.isVibrationEnabled();
    }

    public void setVibrationEnabled(boolean enabled) {
        settingsManager.setVibrationEnabled(enabled);
        _isVibrationEnabled.setValue(enabled);
    }

    public boolean isAutoCopyEnabled() {
        return settingsManager.isAutoCopyEnabled();
    }

    public void setAutoCopyEnabled(boolean enabled) {
        settingsManager.setAutoCopyEnabled(enabled);
        _isAutoCopyEnabled.setValue(enabled);
    }

    private void checkAndAutoCopy(String rawResult) {
        if (!isAutoCopyEnabled() || rawResult == null || rawResult.isEmpty()) {
            return;
        }
        String copyText = extractCleanTextForCopy(rawResult);
        if (copyText.isEmpty()) {
            return;
        }
        mainHandler.post(() -> {
            try {
                ClipboardManager clipboard = (ClipboardManager) getApplication().getSystemService(Context.CLIPBOARD_SERVICE);
                if (clipboard != null) {
                    ClipData clip = ClipData.newPlainText("Transcription", copyText);
                    clipboard.setPrimaryClip(clip);
                    Toast.makeText(getApplication(), R.string.copied_to_clipboard, Toast.LENGTH_SHORT).show();
                }
            } catch (SecurityException e) {
                Logger.w(TAG, "Auto-copy suppressed: clipboard access prohibited while app in background (" + e.getMessage() + ")");
            } catch (Exception e) {
                Logger.e(TAG, "Auto-copy to clipboard failed", e);
            }
        });
    }

    private String extractCleanTextForCopy(String rawResult) {
        return TaskResultParser.parse(rawResult).getPrimaryText();
    }

    public int getTranscriptionTimeoutMinutes() {
        return settingsManager.getTranscriptionTimeoutMinutes();
    }

    public void setTranscriptionTimeoutMinutes(int minutes) {
        settingsManager.setTranscriptionTimeoutMinutes(minutes);
        _transcriptionTimeoutMinutes.setValue(minutes);
    }

    @Override
    protected void onCleared() {
        super.onCleared();
        isCleared.set(true);
        if (mainHandler != null) {
            mainHandler.removeCallbacksAndMessages(null);
        }
        if (tasksExecutionStateObserver != null) {
            taskRepository.getTasksLiveData().removeObserver(tasksExecutionStateObserver);
        }
        taskExecutionCoordinator.dispose();
    }
}
