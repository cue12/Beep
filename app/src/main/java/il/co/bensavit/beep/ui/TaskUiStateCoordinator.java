package il.co.bensavit.beep.ui;

import android.content.Context;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.lifecycle.LiveData;
import androidx.lifecycle.MediatorLiveData;
import androidx.lifecycle.MutableLiveData;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

import il.co.bensavit.beep.AppExecutionStateTracker;
import il.co.bensavit.beep.TaskExecutionCoordinator;
import il.co.bensavit.beep.data.SettingsManager;
import il.co.bensavit.beep.data.TaskEntry;
import il.co.bensavit.beep.data.TaskRepository;
import il.co.bensavit.beep.data.TaskStatus;
import il.co.bensavit.beep.ui.adapter.TaskCardUiState;
import il.co.bensavit.beep.ui.adapter.TaskCardUiStateMapper;
import il.co.bensavit.beep.ui.adapter.TaskResultParser;
import il.co.bensavit.beep.utils.VibrationUtils;

/**
 * Single-responsibility coordinator acting as a reactive pipeline for task UI state mapping,
 * newly added task event tracking, and auto-copy text parsing.
 *
 * <p>Architectural Role: Reactive pipeline following the Single Source of Truth (SSOT) pattern.
 * Consumes persistent state from SSOT data authorities ({@link TaskRepository}, {@link SettingsManager},
 * and {@link TaskExecutionCoordinator}) and exposes read-only {@link LiveData} streams to the presentation layer.</p>
 *
 * <p><b>Architecture Metadata:</b></p>
 * <ul>
 *   <li><b>Threading Model:</b> Main Thread / State Owner - Observes SSOT streams and posts task UI state updates</li>
 *   <li><b>Singleton / Scope:</b> ViewModel-Scoped (Owned by MainViewModel)</li>
 *   <li><b>Architectural Role:</b> Presentation Coordinator / Task UI State Mapper &amp; Event Pipeline</li>
 *   <li><b>Statefulness:</b> Stateful (Holds active task UI state and event LiveData)</li>
 * </ul>
 */
public class TaskUiStateCoordinator {

    private final Context appContext;
    private final TaskRepository taskRepository;
    private final SettingsManager settingsManager;
    private final TaskExecutionCoordinator taskExecutionCoordinator;

    private final MutableLiveData<String> _newlyAddedTaskKey = new MutableLiveData<>(null);
    public final LiveData<String> newlyAddedTaskKey = _newlyAddedTaskKey;

    private final MutableLiveData<String> _autoCopyTextEvent = new MutableLiveData<>(null);
    public final LiveData<String> autoCopyTextEvent = _autoCopyTextEvent;

    private final MediatorLiveData<List<TaskCardUiState>> _taskUiItems = new MediatorLiveData<>();
    public final LiveData<List<TaskCardUiState>> taskUiItems = _taskUiItems;

    private final Map<String, TaskStatus> previousStatusMap = new HashMap<>();

    public TaskUiStateCoordinator(
            @Nullable Context context,
            @NonNull TaskRepository taskRepository,
            @NonNull SettingsManager settingsManager,
            @NonNull TaskExecutionCoordinator taskExecutionCoordinator
    ) {
        this.appContext = context != null ? context.getApplicationContext() : null;
        this.taskRepository = taskRepository;
        this.settingsManager = settingsManager;
        this.taskExecutionCoordinator = taskExecutionCoordinator;

        setupTaskUiItemsMediator();
    }

    public TaskUiStateCoordinator(
            @NonNull TaskRepository taskRepository,
            @NonNull SettingsManager settingsManager,
            @NonNull TaskExecutionCoordinator taskExecutionCoordinator
    ) {
        this(null, taskRepository, settingsManager, taskExecutionCoordinator);
    }

    private void setupTaskUiItemsMediator() {
        _taskUiItems.addSource(taskRepository.getTasksLiveData(), tasks -> rebuildTaskUiItems());
        _taskUiItems.addSource(settingsManager.isSortTasksNewestFirstLiveData, newestFirst -> rebuildTaskUiItems());
        _taskUiItems.addSource(settingsManager.isGeminiSelectedLiveData, selected -> rebuildTaskUiItems());
        _taskUiItems.addSource(settingsManager.modelNameLiveData, model -> rebuildTaskUiItems());
        _taskUiItems.addSource(settingsManager.geminiModelNameLiveData, model -> rebuildTaskUiItems());
    }

    public void rebuildTaskUiItems() {
        List<TaskEntry> tasks = taskRepository.getTasksLiveData().getValue();
        boolean newestFirst = settingsManager.isSortTasksNewestFirst();
        String defaultModelName = settingsManager.isGeminiSelected()
                ? settingsManager.getGeminiModelName()
                : settingsManager.getModelName();

        if (tasks != null) {
            for (TaskEntry entry : tasks) {
                if (entry != null) {
                    TaskStatus previous = previousStatusMap.get(entry.taskKey);
                    if (previous == TaskStatus.RUNNING && entry.status == TaskStatus.SUCCEEDED) {
                        if (appContext != null) {
                            VibrationUtils.vibrateCompletion(appContext);
                        }
                    }
                    previousStatusMap.put(entry.taskKey, entry.status);
                }
            }
        }

        List<TaskCardUiState> previous = _taskUiItems.getValue();
        List<TaskCardUiState> next = TaskCardUiStateMapper.mapSortedList(
                tasks,
                newestFirst,
                defaultModelName,
                previous
        );
        if (!Objects.equals(previous, next)) {
            _taskUiItems.setValue(next);
        }
    }

    public void notifyNewlyAddedTask(@NonNull String taskKey) {
        if (AppExecutionStateTracker.isOnMainThread()) {
            _newlyAddedTaskKey.setValue(taskKey);
        } else {
            _newlyAddedTaskKey.postValue(taskKey);
        }
    }

    public void consumeNewlyAddedTaskKey() {
        if (_newlyAddedTaskKey.getValue() != null) {
            _newlyAddedTaskKey.setValue(null);
        }
    }

    public void consumeAutoCopyTextEvent() {
        if (_autoCopyTextEvent.getValue() != null) {
            _autoCopyTextEvent.setValue(null);
        }
    }

    public void checkAndAutoCopy(@Nullable String rawResult) {
        if (!settingsManager.isAutoCopyEnabled() || rawResult == null || rawResult.isEmpty()) {
            return;
        }
        String copyText = extractCleanTextForCopy(rawResult);
        if (copyText.isEmpty()) {
            return;
        }
        if (AppExecutionStateTracker.isOnMainThread()) {
            _autoCopyTextEvent.setValue(copyText);
        } else {
            _autoCopyTextEvent.postValue(copyText);
        }
    }

    private String extractCleanTextForCopy(@NonNull String rawResult) {
        return TaskResultParser.parse(rawResult).getPrimaryText();
    }

    public void dispose() {
        _taskUiItems.removeSource(taskRepository.getTasksLiveData());
        _taskUiItems.removeSource(settingsManager.isSortTasksNewestFirstLiveData);
        _taskUiItems.removeSource(settingsManager.isGeminiSelectedLiveData);
        _taskUiItems.removeSource(settingsManager.modelNameLiveData);
        _taskUiItems.removeSource(settingsManager.geminiModelNameLiveData);
        previousStatusMap.clear();
    }
}
