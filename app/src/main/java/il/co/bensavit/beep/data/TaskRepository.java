package il.co.bensavit.beep.data;

import android.annotation.SuppressLint;
import android.content.Context;
import android.content.SharedPreferences;
import android.os.Looper;
import androidx.annotation.AnyThread;
import androidx.annotation.MainThread;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.annotation.VisibleForTesting;
import androidx.lifecycle.LiveData;
import androidx.lifecycle.MutableLiveData;
import androidx.security.crypto.EncryptedSharedPreferences;
import androidx.security.crypto.MasterKey;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import il.co.bensavit.beep.utils.Logger;

/**
 * Single Source of Truth (SSOT) and Single Responsibility Principle (SRP) repository
 * for managing persistence, thread-safe access, and real-time LiveData updates for task entries.
 *
 * <p><b>Architecture Metadata:</b></p>
 * <ul>
 *   <li><b>Threading Model:</b> Multiple Threads / Thread-Safe - Synchronized methods and thread-safe LiveData updates</li>
 *   <li><b>Singleton / Scope:</b> Singleton (Static Instance `TaskRepository.getInstance(...)`)</li>
 *   <li><b>Architectural Role:</b> Data Layer / Encrypted Task Storage Repository (SSOT)</li>
 *   <li><b>Statefulness:</b> Stateful (Manages in-memory TaskEntry list and disk persistence)</li>
 * </ul>
 */
public class TaskRepository {
    private static final String TAG = "TaskRepository";

    private static final String PREFS_NAME_TASKS = "beep_tasks";
    private static final String PREFS_NAME_TASKS_SECURE = "beep_tasks_secure";
    private static final String PREF_KEY_SAVED_TASKS = "saved_transcription_tasks";

    private static TaskRepository instance;

    private final Context appContext;
    private final ExecutorService executorService = Executors.newSingleThreadExecutor();
    private final MutableLiveData<List<TaskEntry>> _tasksLiveData = new MutableLiveData<>(new ArrayList<>());
    private final MutableLiveData<Boolean> _isAnyTaskRunningLiveData = new MutableLiveData<>(false);
    public final LiveData<Boolean> isAnyTaskRunningLiveData = _isAnyTaskRunningLiveData;

    private final List<TaskEntry> taskEntries = new ArrayList<>();
    private final Map<String, String> lastPersistedTaskLogs = new HashMap<>();
    @Nullable
    private final Logger.TaskLogListener taskLogListener;
    private SharedPreferences taskPrefs;
    private boolean isTaskPrefsEncrypted = false;

    private TaskRepository(@NonNull Context context) {
        this(context, null, false, true);
    }

    TaskRepository(@NonNull Context context, @Nullable SharedPreferences injectedPrefs, boolean isEncrypted, boolean registerLogListener) {
        this.appContext = context.getApplicationContext();
        if (injectedPrefs != null) {
            this.taskPrefs = injectedPrefs;
            this.isTaskPrefsEncrypted = isEncrypted;
        }
        loadTaskEntriesFromDisk();
        if (registerLogListener) {
            this.taskLogListener = this::appendTaskLog;
            Logger.addTaskLogListener(this.taskLogListener);
        } else {
            this.taskLogListener = null;
        }
    }

    public static synchronized TaskRepository getInstance(@NonNull Context context) {
        if (instance == null) {
            instance = new TaskRepository(context);
        }
        return instance;
    }

    @VisibleForTesting
    public static synchronized void resetInstanceForTesting() {
        TaskRepository current = instance;
        instance = null;
        if (current != null) {
            if (current.taskLogListener != null) {
                Logger.removeTaskLogListener(current.taskLogListener);
            }
            current.executorService.shutdown();
            try {
                if (!current.executorService.awaitTermination(2, TimeUnit.SECONDS)) {
                    current.executorService.shutdownNow();
                }
            } catch (InterruptedException e) {
                current.executorService.shutdownNow();
                Thread.currentThread().interrupt();
            }
        }
    }

    public synchronized boolean hasRunningTask() {
        for (TaskEntry entry : taskEntries) {
            if (entry != null && entry.status == TaskStatus.RUNNING) {
                return true;
            }
        }
        return false;
    }

    public synchronized boolean hasRunningOfflineTask() {
        for (TaskEntry entry : taskEntries) {
            if (entry != null && entry.status == TaskStatus.RUNNING) {
                if (entry.executionConfig == null || !entry.executionConfig.useGemini) {
                    return true;
                }
            }
        }
        return false;
    }

    public synchronized int getActiveTaskCount() {
        int count = 0;
        for (TaskEntry entry : taskEntries) {
            if (entry != null && entry.status == TaskStatus.RUNNING) {
                count++;
            }
        }
        return count;
    }

    public synchronized boolean isOfflineModelInUse(@Nullable String modelName) {
        if (modelName == null || modelName.trim().isEmpty()) {
            return false;
        }
        String targetBaseName = new File(modelName.trim()).getName();
        if (targetBaseName.isEmpty()) {
            return false;
        }
        for (TaskEntry entry : taskEntries) {
            if (entry == null || entry.status != TaskStatus.RUNNING) {
                continue;
            }
            if (entry.executionConfig != null) {
                if (entry.executionConfig.useGemini) {
                    continue;
                }
                String requested = entry.executionConfig.requestedModelName;
                if (requested != null && !requested.trim().isEmpty()
                        && targetBaseName.equals(new File(requested.trim()).getName())) {
                    return true;
                }
                if (entry.modelName != null && !entry.modelName.trim().isEmpty()
                        && targetBaseName.equals(new File(entry.modelName.trim()).getName())) {
                    return true;
                }
            } else if (entry.modelName != null && !entry.modelName.trim().isEmpty()) {
                if (targetBaseName.equals(new File(entry.modelName.trim()).getName())) {
                    return true;
                }
            }
        }
        return false;
    }

    @Nullable
    public synchronized TaskEntry getFirstRunningTask() {
        TaskEntry oldestRunning = null;
        for (TaskEntry entry : taskEntries) {
            if (entry != null && entry.status == TaskStatus.RUNNING) {
                if (oldestRunning == null || entry.timestamp < oldestRunning.timestamp) {
                    oldestRunning = entry;
                }
            }
        }
        return oldestRunning != null ? new TaskEntry(oldestRunning) : null;
    }

    @SuppressWarnings("deprecation")
    private synchronized SharedPreferences getTaskSharedPreferences() {
        if (taskPrefs == null) {
            try {
                MasterKey masterKey = new MasterKey.Builder(appContext)
                        .setKeyScheme(MasterKey.KeyScheme.AES256_GCM)
                        .build();

                taskPrefs = EncryptedSharedPreferences.create(
                        appContext,
                        PREFS_NAME_TASKS_SECURE,
                        masterKey,
                        EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
                        EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM
                );
                isTaskPrefsEncrypted = true;
            } catch (Exception e) {
                Logger.e(TAG, "Failed to initialize EncryptedSharedPreferences for tasks, falling back to standard prefs", e);
                taskPrefs = appContext.getSharedPreferences(PREFS_NAME_TASKS, Context.MODE_PRIVATE);
                isTaskPrefsEncrypted = false;
            }
        }
        return taskPrefs;
    }

    private synchronized boolean isTaskPrefsEncrypted() {
        getTaskSharedPreferences();
        return isTaskPrefsEncrypted;
    }

    void awaitPersistenceForTesting() {
        try {
            executorService.submit(() -> {}).get();
        } catch (Exception ignored) {
            // Test helper: ignore interruption/execution errors when draining persistence queue.
        }
    }

    private void loadTaskEntriesFromDisk() {
        SharedPreferences secure = getTaskSharedPreferences();
        String jsonStr = secure.getString(PREF_KEY_SAVED_TASKS, null);

        // Migration from legacy unencrypted SharedPreferences if exists
        if (jsonStr == null || jsonStr.isEmpty()) {
            SharedPreferences legacyPrefs = appContext.getSharedPreferences(PREFS_NAME_TASKS, Context.MODE_PRIVATE);
            if (legacyPrefs.contains(PREF_KEY_SAVED_TASKS)) {
                jsonStr = legacyPrefs.getString(PREF_KEY_SAVED_TASKS, null);
                if (jsonStr != null && !jsonStr.isEmpty()) {
                    secure.edit().putString(PREF_KEY_SAVED_TASKS, jsonStr).apply();
                }
                legacyPrefs.edit().remove(PREF_KEY_SAVED_TASKS).apply();
            }
        }

        if (jsonStr == null || jsonStr.isEmpty()) {
            dispatchLiveDataSnapshot(getTasksSnapshot());
            return;
        }

        try {
            JSONArray array = new JSONArray(jsonStr);
            List<TaskEntry> snapshot;
            boolean wasAnyReconciled = false;
            synchronized (this) {
                taskEntries.clear();
                lastPersistedTaskLogs.clear();
                for (int i = 0; i < array.length(); i++) {
                    try {
                        JSONObject obj = array.getJSONObject(i);
                        String filePath = obj.getString("filePath");
                        String taskKey = obj.getString("taskKey");
                        TaskStatus status = TaskStatus.RUNNING;
                        try {
                            status = TaskStatus.valueOf(obj.optString("status", "RUNNING"));
                        } catch (IllegalArgumentException e) {
                            Logger.w(TAG, "Unknown task status in JSON: " + obj.optString("status"));
                        }
                        String resultText = obj.has("resultText") && !obj.isNull("resultText") ? obj.getString("resultText") : null;
                        String workId = obj.has("workId") && !obj.isNull("workId") ? obj.getString("workId") : null;
                        long elapsedTimeMs = obj.optLong("elapsedTimeMs", 0);
                        boolean isSummaryExpanded = obj.optBoolean("isSummaryExpanded", true);
                        boolean isTranscriptionExpanded = obj.optBoolean("isTranscriptionExpanded", true);
                        String modelName = obj.has("modelName") && !obj.isNull("modelName") ? obj.getString("modelName") : null;
                        String taskLogs = obj.has("taskLogs") && !obj.isNull("taskLogs") ? obj.getString("taskLogs") : null;
                        String progressMsg = obj.has("progressMsg") && !obj.isNull("progressMsg") ? obj.getString("progressMsg") : null;
                        TaskExecutionConfig executionConfig = TaskExecutionConfig.fromJson(
                                obj.optJSONObject("executionConfig"),
                                modelName
                        );
                        long timestamp = obj.optLong("timestamp", 0);
                        int lastUnderscore = taskKey.lastIndexOf('_');
                        if (timestamp == 0 && lastUnderscore >= 0 && lastUnderscore + 1 < taskKey.length()) {
                            try {
                                timestamp = Long.parseLong(taskKey.substring(lastUnderscore + 1));
                            } catch (Exception ignored) {
                                // Ignore non-numeric taskKey suffix and fall back to file mtime.
                            }
                        }

                        File file = new File(filePath);
                        if (timestamp == 0 && file.exists()) {
                            timestamp = file.lastModified();
                        }
                        if (status == TaskStatus.RUNNING) {
                            wasAnyReconciled = true;
                            Logger.w(TAG, "Reconciling orphaned RUNNING task loaded from disk: " + taskKey);
                            status = TaskStatus.FAILED;
                            if (resultText == null || resultText.isEmpty()) {
                                resultText = "Process interrupted";
                            }
                            progressMsg = null;
                            if (executionConfig != null) {
                                executionConfig = executionConfig.withoutApiKey();
                            }
                        } else if (status == TaskStatus.SUCCEEDED || status == TaskStatus.FAILED || status == TaskStatus.CANCELLED) {
                            if (executionConfig != null && executionConfig.geminiApiKey != null) {
                                executionConfig = executionConfig.withoutApiKey();
                                wasAnyReconciled = true;
                            }
                        }

                        TaskEntry entry = new TaskEntry(file, taskKey, status, resultText, workId, elapsedTimeMs, isSummaryExpanded, isTranscriptionExpanded, modelName, timestamp, taskLogs, progressMsg, executionConfig);
                        taskEntries.add(entry);
                        lastPersistedTaskLogs.put(taskKey, taskLogs);
                    } catch (Exception itemException) {
                        Logger.e(TAG, "Error parsing task entry at index " + i + ", skipping item", itemException);
                    }
                }
                snapshot = getTasksSnapshot();
                if (wasAnyReconciled) {
                    saveTaskEntriesToDisk(snapshot);
                }
            }
            dispatchLiveDataSnapshot(snapshot);
        } catch (Exception e) {
            Logger.e(TAG, "Failed to load task entries JSON array from disk", e);
            dispatchLiveDataSnapshot(getTasksSnapshot());
        }
    }

    private void saveTaskEntriesToDisk(@NonNull List<TaskEntry> copyForSave) {
        executorService.execute(() -> {
            try {
                SharedPreferences prefs = getTaskSharedPreferences();
                boolean encrypted = isTaskPrefsEncrypted();
                JSONArray array = new JSONArray();
                for (TaskEntry entry : copyForSave) {
                    JSONObject obj = new JSONObject();
                    obj.put("filePath", entry.file.getAbsolutePath());
                    obj.put("taskKey", entry.taskKey);
                    obj.put("status", entry.status.name());
                    obj.put("timestamp", entry.timestamp);
                    if (entry.resultText != null) {
                        obj.put("resultText", entry.resultText);
                    }
                    if (entry.workId != null) {
                        obj.put("workId", entry.workId);
                    }
                    if (entry.elapsedTimeMs > 0) {
                        obj.put("elapsedTimeMs", entry.elapsedTimeMs);
                    }
                    if (entry.modelName != null) {
                        obj.put("modelName", entry.modelName);
                    }
                    if (entry.taskLogs != null) {
                        obj.put("taskLogs", entry.taskLogs);
                    }
                    if (entry.progressMsg != null) {
                        obj.put("progressMsg", entry.progressMsg);
                    }
                    if (entry.executionConfig != null) {
                        boolean includeApiKey = encrypted && entry.status == TaskStatus.RUNNING;
                        obj.put("executionConfig", entry.executionConfig.toJson(includeApiKey));
                    }
                    obj.put("isSummaryExpanded", entry.isSummaryExpanded);
                    obj.put("isTranscriptionExpanded", entry.isTranscriptionExpanded);
                    array.put(obj);
                }
                prefs.edit().putString(PREF_KEY_SAVED_TASKS, array.toString()).apply();
                if (encrypted) {
                    SharedPreferences legacyPrefs = appContext.getSharedPreferences(PREFS_NAME_TASKS, Context.MODE_PRIVATE);
                    if (!Objects.equals(legacyPrefs, prefs) && legacyPrefs.contains(PREF_KEY_SAVED_TASKS)) {
                        legacyPrefs.edit().remove(PREF_KEY_SAVED_TASKS).apply();
                    }
                }
            } catch (Exception e) {
                Logger.e(TAG, "Failed to save task entries to disk", e);
            }
        });
    }

    private static boolean computeIsAnyTaskRunning(@NonNull List<TaskEntry> snapshot) {
        for (TaskEntry entry : snapshot) {
            if (entry != null && entry.status == TaskStatus.RUNNING) {
                return true;
            }
        }
        return false;
    }

    @MainThread
    private void dispatchImmediateOnMainThread(@NonNull List<TaskEntry> snapshot, boolean isAnyTaskRunning) {
        _tasksLiveData.setValue(snapshot);
        _isAnyTaskRunningLiveData.setValue(isAnyTaskRunning);
    }

    @AnyThread
    @SuppressLint("ThreadConstraint")
    private void dispatchLiveDataSnapshot(@NonNull List<TaskEntry> snapshot) {
        boolean isAnyTaskRunning = computeIsAnyTaskRunning(snapshot);
        if (Looper.getMainLooper() != null && Looper.myLooper() == Looper.getMainLooper()) {
            dispatchImmediateOnMainThread(snapshot, isAnyTaskRunning);
        } else {
            _tasksLiveData.postValue(snapshot);
            _isAnyTaskRunningLiveData.postValue(isAnyTaskRunning);
        }
    }

    public synchronized List<TaskEntry> getTasksSnapshot() {
        List<TaskEntry> copies = new ArrayList<>(taskEntries.size());
        for (TaskEntry entry : taskEntries) {
            copies.add(new TaskEntry(entry));
        }
        return copies;
    }

    public LiveData<List<TaskEntry>> getTasksLiveData() {
        return _tasksLiveData;
    }

    public synchronized TaskEntry getTask(@NonNull String taskKey) {
        for (TaskEntry entry : taskEntries) {
            if (entry.taskKey.equals(taskKey)) {
                return new TaskEntry(entry);
            }
        }
        return null;
    }

    public synchronized boolean isFileBeingTranscribed(@Nullable File file) {
        if (file == null) {
            return false;
        }
        String absolutePath = file.getAbsolutePath();
        for (TaskEntry entry : taskEntries) {
            if (entry.file != null && entry.file.getAbsolutePath().equals(absolutePath)) {
                if (entry.status == TaskStatus.RUNNING) {
                    return true;
                }
            }
        }
        return false;
    }

    public void addTask(@NonNull File file, @NonNull String taskKey) {
        addTask(file, taskKey, null, (String) null, System.currentTimeMillis());
    }

    public void addTask(
            @NonNull File file,
            @NonNull String taskKey,
            @Nullable String workId,
            @Nullable String modelName,
            long timestamp
    ) {
        addTaskInternal(file, taskKey, workId, modelName, null, timestamp);
    }

    public void addTask(
            @NonNull File file,
            @NonNull String taskKey,
            @Nullable String workId,
            @NonNull TaskExecutionConfig config,
            long timestamp
    ) {
        addTaskInternal(file, taskKey, workId, config.requestedModelName, config, timestamp);
    }

    private void addTaskInternal(
            @NonNull File file,
            @NonNull String taskKey,
            @Nullable String workId,
            @Nullable String modelName,
            @Nullable TaskExecutionConfig config,
            long timestamp
    ) {
        List<TaskEntry> snapshot;
        synchronized (this) {
            for (TaskEntry entry : taskEntries) {
                if (entry.taskKey.equals(taskKey)) {
                    return;
                }
            }
            taskEntries.add(new TaskEntry(
                    file,
                    taskKey,
                    TaskStatus.RUNNING,
                    null,
                    workId,
                    0,
                    true,
                    true,
                    modelName,
                    timestamp,
                    null,
                    null,
                    config
            ));
            snapshot = getTasksSnapshot();
            updateLastPersistedLogsLocked(snapshot);
            saveTaskEntriesToDisk(snapshot);
        }
        dispatchLiveDataSnapshot(snapshot);
    }

    public void addPendingModelTask(
            @NonNull File file,
            @NonNull String taskKey,
            @Nullable String modelName,
            long timestamp
    ) {
        List<TaskEntry> snapshot;
        synchronized (this) {
            for (TaskEntry entry : taskEntries) {
                if (entry.taskKey.equals(taskKey)) {
                    return;
                }
            }
            taskEntries.add(new TaskEntry(
                    file,
                    taskKey,
                    TaskStatus.MODEL_MISSING,
                    null,
                    null,
                    0,
                    true,
                    true,
                    modelName,
                    timestamp
            ));
            snapshot = getTasksSnapshot();
            updateLastPersistedLogsLocked(snapshot);
            saveTaskEntriesToDisk(snapshot);
        }
        dispatchLiveDataSnapshot(snapshot);
    }

    public boolean resetTaskForResend(
            @NonNull String taskKey,
            @Nullable String workId,
            @Nullable String modelName
    ) {
        return resetTaskForResendInternal(taskKey, workId, modelName, null, false);
    }

    public boolean resetTaskForResend(
            @NonNull String taskKey,
            @Nullable String workId,
            @NonNull TaskExecutionConfig config
    ) {
        return resetTaskForResendInternal(taskKey, workId, config.requestedModelName, config, true);
    }

    private boolean resetTaskForResendInternal(
            @NonNull String taskKey,
            @Nullable String workId,
            @Nullable String modelName,
            @Nullable TaskExecutionConfig config,
            boolean updateConfig
    ) {
        List<TaskEntry> snapshot = null;
        synchronized (this) {
            for (TaskEntry entry : taskEntries) {
                if (entry.taskKey.equals(taskKey)) {
                    entry.status = TaskStatus.RUNNING;
                    entry.resultText = null;
                    entry.progressMsg = null;
                    entry.elapsedTimeMs = 0;
                    entry.runStartTimeMs = 0L;
                    entry.workId = workId;
                    entry.modelName = (modelName != null && !modelName.isEmpty()) ? modelName : null;
                    if (updateConfig) {
                        entry.executionConfig = config;
                    }
                    snapshot = getTasksSnapshot();
                    updateLastPersistedLogsLocked(snapshot);
                    saveTaskEntriesToDisk(snapshot);
                    break;
                }
            }
        }
        if (snapshot != null) {
            dispatchLiveDataSnapshot(snapshot);
            return true;
        }
        return false;
    }

    public void removeTask(@NonNull String taskKey) {
        List<TaskEntry> snapshot = null;
        synchronized (this) {
            for (int i = taskEntries.size() - 1; i >= 0; i--) {
                if (taskEntries.get(i).taskKey.equals(taskKey)) {
                    taskEntries.remove(i);
                    lastPersistedTaskLogs.remove(taskKey);
                    snapshot = getTasksSnapshot();
                    saveTaskEntriesToDisk(snapshot);
                    break;
                }
            }
        }
        if (snapshot != null) {
            dispatchLiveDataSnapshot(snapshot);
        }
    }

    public void markTaskExecutionStarted(
            @NonNull String taskKey,
            long startTimeMs
    ) {
        markTaskExecutionStarted(taskKey, null, startTimeMs);
    }

    public void markTaskExecutionStarted(
            @NonNull String taskKey,
            @Nullable String expectedWorkId,
            long startTimeMs
    ) {
        if (startTimeMs <= 0L) {
            return;
        }
        List<TaskEntry> snapshot = null;
        synchronized (this) {
            for (TaskEntry entry : taskEntries) {
                if (entry.taskKey.equals(taskKey)) {
                    if (expectedWorkId != null && entry.workId != null && !entry.workId.equals(expectedWorkId)) {
                        break;
                    }
                    if (entry.status != TaskStatus.RUNNING) {
                        break;
                    }
                    if (entry.runStartTimeMs != startTimeMs) {
                        entry.runStartTimeMs = startTimeMs;
                        snapshot = getTasksSnapshot();
                    }
                    break;
                }
            }
        }
        if (snapshot != null) {
            dispatchLiveDataSnapshot(snapshot);
        }
    }

    public void updateTaskProgress(
            @NonNull String taskKey,
            @Nullable String progressMsg,
            @Nullable String modelName
    ) {
        updateTaskProgress(taskKey, null, progressMsg, modelName);
    }

    public void updateTaskProgress(
            @NonNull String taskKey,
            @Nullable String expectedWorkId,
            @Nullable String progressMsg,
            @Nullable String modelName
    ) {
        List<TaskEntry> snapshot = null;
        synchronized (this) {
            for (TaskEntry entry : taskEntries) {
                if (entry.taskKey.equals(taskKey)) {
                    if (expectedWorkId != null && entry.workId != null && !entry.workId.equals(expectedWorkId)) {
                        break;
                    }
                    if (entry.status != TaskStatus.RUNNING) {
                        break;
                    }
                    boolean updated = false;
                    if (!Objects.equals(entry.progressMsg, progressMsg)) {
                        entry.progressMsg = progressMsg;
                        updated = true;
                    }
                    if (modelName != null && !modelName.isEmpty() && !Objects.equals(entry.modelName, modelName)) {
                        entry.modelName = modelName;
                        updated = true;
                    }
                    if (updated) {
                        snapshot = getTasksSnapshot();
                    }
                    break;
                }
            }
        }
        if (snapshot != null) {
            dispatchLiveDataSnapshot(snapshot);
        }
    }

    public void updateTaskResult(
            @NonNull String taskKey,
            @NonNull TaskStatus status,
            @Nullable String resultText,
            @Nullable String modelName,
            long elapsedTimeMs
    ) {
        updateTaskResult(taskKey, null, status, resultText, modelName, elapsedTimeMs);
    }

    public void updateTaskResult(
            @NonNull String taskKey,
            @Nullable String expectedWorkId,
            @NonNull TaskStatus status,
            @Nullable String resultText,
            @Nullable String modelName,
            long elapsedTimeMs
    ) {
        List<TaskEntry> snapshot = null;
        synchronized (this) {
            boolean updated = false;
            for (TaskEntry entry : taskEntries) {
                if (entry.taskKey.equals(taskKey)) {
                    if (expectedWorkId != null && entry.workId != null && !entry.workId.equals(expectedWorkId)) {
                        return;
                    }
                    if (entry.status != status) {
                        entry.status = status;
                        updated = true;
                    }
                    if (status == TaskStatus.CANCELLED && entry.resultText != null && resultText == null) {
                        entry.resultText = null;
                        updated = true;
                    } else if (resultText != null && !Objects.equals(entry.resultText, resultText)) {
                        entry.resultText = resultText;
                        updated = true;
                    }
                    if (modelName != null && !modelName.isEmpty() && !Objects.equals(entry.modelName, modelName)) {
                        entry.modelName = modelName;
                        updated = true;
                    }
                    if (elapsedTimeMs > 0 && entry.elapsedTimeMs != elapsedTimeMs) {
                        entry.elapsedTimeMs = elapsedTimeMs;
                        updated = true;
                    }
                    boolean isTerminal = (status == TaskStatus.SUCCEEDED || status == TaskStatus.FAILED || status == TaskStatus.CANCELLED);
                    if (isTerminal) {
                        if (entry.progressMsg != null) {
                            entry.progressMsg = null;
                            updated = true;
                        }
                        if (entry.runStartTimeMs != 0L) {
                            entry.runStartTimeMs = 0L;
                            updated = true;
                        }
                        if (entry.executionConfig != null && entry.executionConfig.geminiApiKey != null) {
                            entry.executionConfig = entry.executionConfig.withoutApiKey();
                            updated = true;
                        }
                        if (!Objects.equals(entry.taskLogs, lastPersistedTaskLogs.get(entry.taskKey))) {
                            updated = true;
                        }
                    }
                    break;
                }
            }
            if (updated) {
                snapshot = getTasksSnapshot();
                updateLastPersistedLogsLocked(snapshot);
                saveTaskEntriesToDisk(snapshot);
            }
        }
        if (snapshot != null) {
            dispatchLiveDataSnapshot(snapshot);
        }
    }

    private void updateLastPersistedLogsLocked(@NonNull List<TaskEntry> snapshot) {
        for (TaskEntry entry : snapshot) {
            lastPersistedTaskLogs.put(entry.taskKey, entry.taskLogs);
        }
    }

    /**
     * Reconciles a task's terminal state only if it is still {@link TaskStatus#RUNNING}.
     * Used as a fallback if WorkManager terminates externally without running worker finalization,
     * ensuring a single canonical update and preventing duplicate emissions.
     */
    public boolean reconcileTerminalStateIfRunning(
            @NonNull String taskKey,
            @NonNull TaskStatus terminalStatus,
            @Nullable String resultText,
            @Nullable String modelName,
            long elapsedTimeMs
    ) {
        if (terminalStatus == TaskStatus.RUNNING) {
            return false;
        }
        List<TaskEntry> snapshot = null;
        synchronized (this) {
            for (TaskEntry entry : taskEntries) {
                if (entry.taskKey.equals(taskKey)) {
                    if (entry.status != TaskStatus.RUNNING) {
                        return false;
                    }
                    entry.status = terminalStatus;
                    entry.resultText = resultText;
                    entry.progressMsg = null;
                    entry.runStartTimeMs = 0L;
                    if (modelName != null && !modelName.isEmpty()) {
                        entry.modelName = modelName;
                    }
                    if (elapsedTimeMs > 0) {
                        entry.elapsedTimeMs = elapsedTimeMs;
                    }
                    if (entry.executionConfig != null && entry.executionConfig.geminiApiKey != null) {
                        entry.executionConfig = entry.executionConfig.withoutApiKey();
                    }
                    snapshot = getTasksSnapshot();
                    saveTaskEntriesToDisk(snapshot);
                    break;
                }
            }
        }
        if (snapshot != null) {
            dispatchLiveDataSnapshot(snapshot);
            return true;
        }
        return false;
    }

    public void updateTaskModelName(@NonNull String taskKey, @NonNull String modelName) {
        List<TaskEntry> snapshot = null;
        synchronized (this) {
            for (TaskEntry entry : taskEntries) {
                if (entry.taskKey.equals(taskKey)) {
                    if (!Objects.equals(entry.modelName, modelName)) {
                        entry.modelName = modelName;
                        snapshot = getTasksSnapshot();
                        saveTaskEntriesToDisk(snapshot);
                    }
                    break;
                }
            }
        }
        if (snapshot != null) {
            dispatchLiveDataSnapshot(snapshot);
        }
    }

    public void updateTaskWorkId(@NonNull String taskKey, @NonNull String workId) {
        List<TaskEntry> snapshot = null;
        synchronized (this) {
            for (TaskEntry entry : taskEntries) {
                if (entry.taskKey.equals(taskKey)) {
                    if (!Objects.equals(entry.workId, workId)) {
                        entry.workId = workId;
                        snapshot = getTasksSnapshot();
                        saveTaskEntriesToDisk(snapshot);
                    }
                    break;
                }
            }
        }
        if (snapshot != null) {
            dispatchLiveDataSnapshot(snapshot);
        }
    }

    public boolean updateTaskStatusAndWorkId(
            @NonNull String taskKey,
            @NonNull TaskStatus newStatus,
            @Nullable String workId,
            @Nullable String modelName
    ) {
        return updateTaskStatusAndWorkIdInternal(taskKey, newStatus, workId, modelName, null, false);
    }

    public boolean updateTaskStatusAndWorkId(
            @NonNull String taskKey,
            @NonNull TaskStatus newStatus,
            @Nullable String workId,
            @NonNull TaskExecutionConfig config
    ) {
        return updateTaskStatusAndWorkIdInternal(taskKey, newStatus, workId, config.requestedModelName, config, true);
    }

    private boolean updateTaskStatusAndWorkIdInternal(
            @NonNull String taskKey,
            @NonNull TaskStatus newStatus,
            @Nullable String workId,
            @Nullable String modelName,
            @Nullable TaskExecutionConfig config,
            boolean updateConfig
    ) {
        List<TaskEntry> snapshot = null;
        synchronized (this) {
            for (TaskEntry entry : taskEntries) {
                if (entry.taskKey.equals(taskKey)) {
                    entry.status = newStatus;
                    entry.workId = workId;
                    if (modelName != null) {
                        entry.modelName = modelName;
                    }
                    if (updateConfig) {
                        entry.executionConfig = config;
                    }
                    snapshot = getTasksSnapshot();
                    saveTaskEntriesToDisk(snapshot);
                    break;
                }
            }
        }
        if (snapshot != null) {
            dispatchLiveDataSnapshot(snapshot);
            return true;
        }
        return false;
    }

    public void updateTaskFile(@NonNull String taskKey, @NonNull File newFile) {
        List<TaskEntry> snapshot = null;
        synchronized (this) {
            for (TaskEntry entry : taskEntries) {
                if (entry.taskKey.equals(taskKey)) {
                    entry.file = newFile;
                    snapshot = getTasksSnapshot();
                    saveTaskEntriesToDisk(snapshot);
                    break;
                }
            }
        }
        if (snapshot != null) {
            dispatchLiveDataSnapshot(snapshot);
        }
    }

    public void updateTaskExpandState(@NonNull String taskKey, boolean isSummaryExpanded, boolean isTranscriptionExpanded) {
        List<TaskEntry> snapshot = null;
        synchronized (this) {
            for (TaskEntry entry : taskEntries) {
                if (entry.taskKey.equals(taskKey)) {
                    if (entry.isSummaryExpanded != isSummaryExpanded || entry.isTranscriptionExpanded != isTranscriptionExpanded) {
                        entry.isSummaryExpanded = isSummaryExpanded;
                        entry.isTranscriptionExpanded = isTranscriptionExpanded;
                        snapshot = getTasksSnapshot();
                        saveTaskEntriesToDisk(snapshot);
                    }
                    break;
                }
            }
        }
        if (snapshot != null) {
            dispatchLiveDataSnapshot(snapshot);
        }
    }

    public void toggleSummaryExpanded(@NonNull String taskKey) {
        List<TaskEntry> snapshot = null;
        synchronized (this) {
            for (TaskEntry entry : taskEntries) {
                if (entry.taskKey.equals(taskKey)) {
                    entry.isSummaryExpanded = !entry.isSummaryExpanded;
                    snapshot = getTasksSnapshot();
                    saveTaskEntriesToDisk(snapshot);
                    break;
                }
            }
        }
        if (snapshot != null) {
            dispatchLiveDataSnapshot(snapshot);
        }
    }

    public void toggleTranscriptionExpanded(@NonNull String taskKey) {
        List<TaskEntry> snapshot = null;
        synchronized (this) {
            for (TaskEntry entry : taskEntries) {
                if (entry.taskKey.equals(taskKey)) {
                    entry.isTranscriptionExpanded = !entry.isTranscriptionExpanded;
                    snapshot = getTasksSnapshot();
                    saveTaskEntriesToDisk(snapshot);
                    break;
                }
            }
        }
        if (snapshot != null) {
            dispatchLiveDataSnapshot(snapshot);
        }
    }

    public void toggleCardExpanded(@NonNull String taskKey) {
        List<TaskEntry> snapshot = null;
        synchronized (this) {
            for (TaskEntry entry : taskEntries) {
                if (entry.taskKey.equals(taskKey)) {
                    boolean newState = !(entry.isSummaryExpanded || entry.isTranscriptionExpanded);
                    entry.isSummaryExpanded = newState;
                    entry.isTranscriptionExpanded = newState;
                    snapshot = getTasksSnapshot();
                    saveTaskEntriesToDisk(snapshot);
                    break;
                }
            }
        }
        if (snapshot != null) {
            dispatchLiveDataSnapshot(snapshot);
        }
    }

    public void updateAllTaskExpandStates(boolean isSummaryExpanded, boolean isTranscriptionExpanded) {
        List<TaskEntry> snapshot = null;
        synchronized (this) {
            boolean updated = false;
            for (TaskEntry entry : taskEntries) {
                if (entry.isSummaryExpanded != isSummaryExpanded || entry.isTranscriptionExpanded != isTranscriptionExpanded) {
                    entry.isSummaryExpanded = isSummaryExpanded;
                    entry.isTranscriptionExpanded = isTranscriptionExpanded;
                    updated = true;
                }
            }
            if (updated) {
                snapshot = getTasksSnapshot();
                saveTaskEntriesToDisk(snapshot);
            }
        }
        if (snapshot != null) {
            dispatchLiveDataSnapshot(snapshot);
        }
    }

    public void setOtherTasksMinimized(@NonNull String keepTaskKey) {
        List<TaskEntry> snapshot = null;
        synchronized (this) {
            boolean updated = false;
            for (TaskEntry entry : taskEntries) {
                boolean shouldExpand = Objects.equals(entry.taskKey, keepTaskKey);
                if (entry.isSummaryExpanded != shouldExpand || entry.isTranscriptionExpanded != shouldExpand) {
                    entry.isSummaryExpanded = shouldExpand;
                    entry.isTranscriptionExpanded = shouldExpand;
                    updated = true;
                }
            }
            if (updated) {
                snapshot = getTasksSnapshot();
                saveTaskEntriesToDisk(snapshot);
            }
        }
        if (snapshot != null) {
            dispatchLiveDataSnapshot(snapshot);
        }
    }

    public void appendTaskLog(@NonNull String taskKey, @NonNull String logMessage) {
        if (taskKey == null || taskKey.isEmpty() || logMessage == null || logMessage.isEmpty()) {
            return;
        }
        synchronized (this) {
            for (TaskEntry entry : taskEntries) {
                if (entry.taskKey.equals(taskKey)) {
                    if (entry.taskLogs == null) {
                        entry.taskLogs = logMessage;
                    } else {
                        StringBuilder sb = new StringBuilder(entry.taskLogs.length() + logMessage.length());
                        sb.append(entry.taskLogs).append(logMessage);
                        entry.taskLogs = sb.toString();
                    }
                    if (entry.taskLogs.length() > 50_000) {
                        int cutIndex = entry.taskLogs.length() - 50_000;
                        int nextNewline = entry.taskLogs.indexOf('\n', cutIndex);
                        if (nextNewline != -1 && nextNewline < cutIndex + 200) {
                            cutIndex = nextNewline + 1;
                        } else if (cutIndex < entry.taskLogs.length() && Character.isLowSurrogate(entry.taskLogs.charAt(cutIndex))) {
                            cutIndex++;
                        }
                        entry.taskLogs = entry.taskLogs.substring(cutIndex);
                    }
                    break;
                }
            }
        }
    }

    public void clearTaskLog(@NonNull String taskKey) {
        if (taskKey == null || taskKey.isEmpty()) {
            return;
        }
        List<TaskEntry> snapshot = null;
        synchronized (this) {
            for (TaskEntry entry : taskEntries) {
                if (entry.taskKey.equals(taskKey)) {
                    if (entry.taskLogs != null) {
                        entry.taskLogs = null;
                        lastPersistedTaskLogs.put(taskKey, null);
                        snapshot = getTasksSnapshot();
                        saveTaskEntriesToDisk(snapshot);
                    }
                    break;
                }
            }
        }
        if (snapshot != null) {
            dispatchLiveDataSnapshot(snapshot);
        }
    }

    public void clearAllTasks() {
        List<TaskEntry> snapshot = null;
        synchronized (this) {
            if (!taskEntries.isEmpty()) {
                taskEntries.clear();
                lastPersistedTaskLogs.clear();
                snapshot = getTasksSnapshot();
                saveTaskEntriesToDisk(snapshot);
            }
        }
        if (snapshot != null) {
            dispatchLiveDataSnapshot(snapshot);
        }
    }
}
