package il.co.bensavit.beep.data;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.Looper;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.lifecycle.LiveData;
import androidx.lifecycle.MutableLiveData;
import androidx.security.crypto.EncryptedSharedPreferences;
import androidx.security.crypto.MasterKey;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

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

    private final List<TaskEntry> taskEntries = new ArrayList<>();
    private SharedPreferences taskPrefs;

    private TaskRepository(@NonNull Context context) {
        this.appContext = context.getApplicationContext();
        loadTaskEntriesFromDisk();
    }

    public static synchronized TaskRepository getInstance(@NonNull Context context) {
        if (instance == null) {
            instance = new TaskRepository(context);
        }
        return instance;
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
            } catch (Exception e) {
                Logger.e(TAG, "Failed to initialize EncryptedSharedPreferences for tasks, falling back to standard prefs", e);
                taskPrefs = appContext.getSharedPreferences(PREFS_NAME_TASKS, Context.MODE_PRIVATE);
            }
        }
        return taskPrefs;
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
            notifyLiveData();
            return;
        }

        try {
            JSONArray array = new JSONArray(jsonStr);
            synchronized (this) {
                taskEntries.clear();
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
                        long timestamp = obj.optLong("timestamp", 0);
                        if (timestamp == 0 && taskKey.contains("_")) {
                            try {
                                String[] parts = taskKey.split("_");
                                timestamp = Long.parseLong(parts[parts.length - 1]);
                            } catch (Exception ignored) {}
                        }

                        File file = new File(filePath);
                        if (timestamp == 0 && file.exists()) {
                            timestamp = file.lastModified();
                        }
                        taskEntries.add(new TaskEntry(file, taskKey, status, resultText, workId, elapsedTimeMs, isSummaryExpanded, isTranscriptionExpanded, modelName, timestamp));
                    } catch (Exception itemException) {
                        Logger.e(TAG, "Error parsing task entry at index " + i + ", skipping item", itemException);
                    }
                }
            }
            notifyLiveData();
        } catch (Exception e) {
            Logger.e(TAG, "Failed to load task entries JSON array from disk", e);
            notifyLiveData();
        }
    }

    private synchronized void saveTaskEntriesToDisk() {
        List<TaskEntry> copyForSave = getTasksSnapshot();
        executorService.execute(() -> {
            try {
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
                    obj.put("isSummaryExpanded", entry.isSummaryExpanded);
                    obj.put("isTranscriptionExpanded", entry.isTranscriptionExpanded);
                    array.put(obj);
                }
                getTaskSharedPreferences().edit().putString(PREF_KEY_SAVED_TASKS, array.toString()).apply();
                SharedPreferences legacyPrefs = appContext.getSharedPreferences(PREFS_NAME_TASKS, Context.MODE_PRIVATE);
                if (legacyPrefs.contains(PREF_KEY_SAVED_TASKS)) {
                    legacyPrefs.edit().remove(PREF_KEY_SAVED_TASKS).apply();
                }
            } catch (Exception e) {
                Logger.e(TAG, "Failed to save task entries to disk", e);
            }
        });
    }

    private synchronized void notifyLiveData() {
        List<TaskEntry> snapshot = getTasksSnapshot();
        if (Looper.myLooper() == Looper.getMainLooper()) {
            _tasksLiveData.setValue(snapshot);
        } else {
            _tasksLiveData.postValue(snapshot);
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

    public synchronized void addTask(@NonNull File file, @NonNull String taskKey) {
        // Check if task exists first
        for (TaskEntry entry : taskEntries) {
            if (entry.taskKey.equals(taskKey)) {
                return;
            }
        }
        taskEntries.add(new TaskEntry(file, taskKey));
        saveTaskEntriesToDisk();
        notifyLiveData();
    }

    public synchronized void removeTask(@NonNull String taskKey) {
        boolean removed = false;
        for (int i = taskEntries.size() - 1; i >= 0; i--) {
            if (taskEntries.get(i).taskKey.equals(taskKey)) {
                taskEntries.remove(i);
                removed = true;
                break;
            }
        }
        if (removed) {
            saveTaskEntriesToDisk();
            notifyLiveData();
        }
    }

    public synchronized void updateTaskResult(@NonNull String taskKey, @NonNull TaskStatus status, @Nullable String resultText, @Nullable String modelName, long elapsedTimeMs) {
        boolean updated = false;
        for (TaskEntry entry : taskEntries) {
            if (entry.taskKey.equals(taskKey)) {
                if (entry.status != status) {
                    entry.status = status;
                    updated = true;
                }
                if (resultText != null && !Objects.equals(entry.resultText, resultText)) {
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
                break;
            }
        }
        if (updated) {
            saveTaskEntriesToDisk();
            notifyLiveData();
        }
    }

    public synchronized void updateTaskModelName(@NonNull String taskKey, @NonNull String modelName) {
        boolean updated = false;
        for (TaskEntry entry : taskEntries) {
            if (entry.taskKey.equals(taskKey)) {
                if (!Objects.equals(entry.modelName, modelName)) {
                    entry.modelName = modelName;
                    updated = true;
                }
                break;
            }
        }
        if (updated) {
            saveTaskEntriesToDisk();
            notifyLiveData();
        }
    }

    public synchronized void updateTaskWorkId(@NonNull String taskKey, @NonNull String workId) {
        boolean updated = false;
        for (TaskEntry entry : taskEntries) {
            if (entry.taskKey.equals(taskKey)) {
                if (!Objects.equals(entry.workId, workId)) {
                    entry.workId = workId;
                    updated = true;
                }
                break;
            }
        }
        if (updated) {
            saveTaskEntriesToDisk();
            notifyLiveData();
        }
    }

    public synchronized void updateTaskFile(@NonNull String taskKey, @NonNull File newFile) {
        boolean updated = false;
        for (TaskEntry entry : taskEntries) {
            if (entry.taskKey.equals(taskKey)) {
                entry.file = newFile;
                updated = true;
                break;
            }
        }
        if (updated) {
            saveTaskEntriesToDisk();
            notifyLiveData();
        }
    }

    public synchronized void updateTaskExpandState(@NonNull String taskKey, boolean isSummaryExpanded, boolean isTranscriptionExpanded) {
        boolean updated = false;
        for (TaskEntry entry : taskEntries) {
            if (entry.taskKey.equals(taskKey)) {
                if (entry.isSummaryExpanded != isSummaryExpanded || entry.isTranscriptionExpanded != isTranscriptionExpanded) {
                    entry.isSummaryExpanded = isSummaryExpanded;
                    entry.isTranscriptionExpanded = isTranscriptionExpanded;
                    updated = true;
                }
                break;
            }
        }
        if (updated) {
            saveTaskEntriesToDisk();
            notifyLiveData();
        }
    }

    public synchronized void updateAllTaskExpandStates(boolean isSummaryExpanded, boolean isTranscriptionExpanded) {
        boolean updated = false;
        for (TaskEntry entry : taskEntries) {
            if (entry.isSummaryExpanded != isSummaryExpanded || entry.isTranscriptionExpanded != isTranscriptionExpanded) {
                entry.isSummaryExpanded = isSummaryExpanded;
                entry.isTranscriptionExpanded = isTranscriptionExpanded;
                updated = true;
            }
        }
        if (updated) {
            saveTaskEntriesToDisk();
            notifyLiveData();
        }
    }

    public synchronized void setOtherTasksMinimized(@NonNull String keepTaskKey) {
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
            saveTaskEntriesToDisk();
            notifyLiveData();
        }
    }

    public synchronized void clearAllTasks() {
        if (!taskEntries.isEmpty()) {
            taskEntries.clear();
            saveTaskEntriesToDisk();
            notifyLiveData();
        }
    }
}
