package il.co.bensavit.beep;

import android.app.Application;
import android.os.Looper;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.lifecycle.LiveData;
import androidx.lifecycle.MutableLiveData;
import androidx.lifecycle.ViewModelProvider;
import androidx.lifecycle.ViewModelStore;
import androidx.work.OneTimeWorkRequest;
import androidx.work.WorkInfo;

import java.io.File;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

import il.co.bensavit.beep.data.TaskEntry;
import il.co.bensavit.beep.data.TaskRepository;
import il.co.bensavit.beep.data.TaskStatus;
import il.co.bensavit.beep.services.TranscriptionWorker;
import il.co.bensavit.beep.ui.adapter.TaskProgress;
import il.co.bensavit.beep.ui.adapter.TaskProgressParser;

/**
 * Single-responsibility orchestrator managing active transcription task lifecycles:
 * atomic creation/enqueuing, resend/removal, process-death WorkManager re-attachment,
 * transient in-memory progress tracking, and one-shot completion callbacks.
 *
 * <p><b>Architecture Metadata:</b></p>
 * <ul>
 *   <li><b>Threading Model:</b> Main Thread / Thread-Safe (Synchronized store mutations &amp; Main Looper progress dispatch)</li>
 *   <li><b>Singleton / Scope:</b> ViewModel-Scoped (Owned by MainViewModel)</li>
 *   <li><b>Architectural Role:</b> Presentation Coordinator / Task Execution Orchestrator</li>
 *   <li><b>Statefulness:</b> Stateful (Holds task runners, active task observers, and transient progress map)</li>
 * </ul>
 */
public class TaskExecutionCoordinator implements TaskStateListener {

    public interface CompletionCallback {
        void onTaskSucceeded(@NonNull String resultText);
        void onTaskOutOfMemory();
    }

    interface TaskRunner {
        void initTask(@NonNull String taskKey, @Nullable TaskStateListener taskStateListener);
        void enqueueAndObserveWork(@NonNull OneTimeWorkRequest workRequest);
        void observeExistingWork(@Nullable String workIdStr);
        void cancelWithoutPersisting();
        void dispose();
    }

    interface TaskRunnerFactory {
        @NonNull
        TaskRunner create(@NonNull String taskKey);

        default void clearAll() {}
    }

    private final TaskRepository taskRepository;
    private final CompletionCallback completionCallback;
    private final TaskRunnerFactory taskRunnerFactory;
    private final Map<String, TaskRunner> activeTaskRunners = new HashMap<>();
    private final Map<String, TaskProgress> progressBackingMap = new HashMap<>();
    private final Set<String> notifiedCompletions = new HashSet<>();
    private final Set<String> pendingEnqueueKeys = new HashSet<>();
    private boolean disposed = false;

    private final MutableLiveData<Map<String, TaskProgress>> _taskProgressMap =
            new MutableLiveData<>(Collections.emptyMap());
    public final LiveData<Map<String, TaskProgress>> taskProgressMap = _taskProgressMap;

    public TaskExecutionCoordinator(
            @NonNull Application application,
            @NonNull TaskRepository taskRepository,
            @NonNull CompletionCallback completionCallback
    ) {
        this(taskRepository, completionCallback, createDefaultTaskRunnerFactory(application));
    }

    TaskExecutionCoordinator(
            @NonNull TaskRepository taskRepository,
            @NonNull CompletionCallback completionCallback,
            @NonNull TaskRunnerFactory taskRunnerFactory
    ) {
        this.taskRepository = taskRepository;
        this.completionCallback = completionCallback;
        this.taskRunnerFactory = taskRunnerFactory;
    }

    @NonNull
    private static TaskRunnerFactory createDefaultTaskRunnerFactory(@NonNull Application application) {
        ViewModelStore taskViewModelStore = new ViewModelStore();
        return new TaskRunnerFactory() {
            @NonNull
            @Override
            public TaskRunner create(@NonNull String taskKey) {
                return new ViewModelProvider(
                        taskViewModelStore,
                        new ViewModelProvider.AndroidViewModelFactory(application)
                ).get(taskKey, TranscriptionTaskViewModel.class);
            }

            @Override
            public void clearAll() {
                taskViewModelStore.clear();
            }
        };
    }

    /**
     * Atomically creates a WorkManager request, persists the TaskEntry once with its workId,
     * seeds initial transient progress synchronously, and enqueues execution.
     */
    @Nullable
    public synchronized String startTask(
            @NonNull File file,
            @Nullable String language,
            boolean useGemini,
            @Nullable String initialModelName
    ) {
        if (disposed) {
            return null;
        }
        long timestamp = System.currentTimeMillis();
        String taskKey = file.getAbsolutePath() + "_" + timestamp;
        OneTimeWorkRequest workRequest = TranscriptionTaskViewModel.createWorkRequest(
                file, language, useGemini, taskKey
        );
        String workId = workRequest.getId().toString();

        pendingEnqueueKeys.add(taskKey);
        try {
            notifiedCompletions.remove(taskKey);
            setTaskProgress(taskKey, TaskProgress.starting());
            taskRepository.addTask(file, taskKey, workId, initialModelName, timestamp);

            TaskRunner taskRunner = getOrCreateTaskRunner(taskKey);
            taskRunner.initTask(taskKey, this);
            taskRunner.enqueueAndObserveWork(workRequest);
            return taskKey;
        } finally {
            pendingEnqueueKeys.remove(taskKey);
        }
    }

    /**
     * Creates a task entry in TaskStatus.MODEL_MISSING state without scheduling WorkManager execution.
     */
    @Nullable
    public synchronized String createPendingModelTask(@NonNull File file) {
        if (disposed) {
            return null;
        }
        long timestamp = System.currentTimeMillis();
        String taskKey = file.getAbsolutePath() + "_" + timestamp;
        taskRepository.addPendingModelTask(file, taskKey, null, timestamp);
        return taskKey;
    }

    /**
     * Transitions a task from TaskStatus.MODEL_MISSING to RUNNING by creating a WorkManager request.
     */
    public synchronized void startPendingModelTask(
            @NonNull String taskKey,
            @NonNull File file,
            @Nullable String language,
            boolean useGemini,
            @Nullable String modelName
    ) {
        if (disposed) {
            return;
        }
        OneTimeWorkRequest workRequest = TranscriptionTaskViewModel.createWorkRequest(
                file, language, useGemini, taskKey
        );
        String workId = workRequest.getId().toString();

        pendingEnqueueKeys.add(taskKey);
        try {
            notifiedCompletions.remove(taskKey);
            setTaskProgress(taskKey, TaskProgress.starting());
            if (!taskRepository.updateTaskStatusAndWorkId(taskKey, TaskStatus.RUNNING, workId, modelName)) {
                clearTaskProgress(taskKey);
                return;
            }

            TaskRunner taskRunner = getOrCreateTaskRunner(taskKey);
            taskRunner.initTask(taskKey, this);
            taskRunner.enqueueAndObserveWork(workRequest);
        } finally {
            pendingEnqueueKeys.remove(taskKey);
        }
    }

    /**
     * Atomically resets an existing task to RUNNING with a fresh WorkManager request
     * without emitting intermediate CANCELLED states or keeping stale results.
     */
    public synchronized void resendTask(
            @NonNull String taskKey,
            @NonNull File file,
            @Nullable String language,
            @Nullable String modelName,
            boolean useGemini
    ) {
        if (disposed) {
            return;
        }
        OneTimeWorkRequest workRequest = TranscriptionTaskViewModel.createWorkRequest(
                file, language, useGemini, taskKey
        );
        String workId = workRequest.getId().toString();

        pendingEnqueueKeys.add(taskKey);
        try {
            notifiedCompletions.remove(taskKey);
            TaskRunner existingRunner = activeTaskRunners.get(taskKey);
            if (existingRunner != null) {
                existingRunner.cancelWithoutPersisting();
            }

            if (!taskRepository.resetTaskForResend(taskKey, workId, modelName)) {
                removeTaskRunner(taskKey);
                clearTaskProgress(taskKey);
                return;
            }

            TaskRunner taskRunner = getOrCreateTaskRunner(taskKey);
            taskRunner.initTask(taskKey, this);
            setTaskProgress(taskKey, TaskProgress.starting());
            taskRunner.enqueueAndObserveWork(workRequest);
        } finally {
            pendingEnqueueKeys.remove(taskKey);
        }
    }

    public synchronized void removeTask(@NonNull String taskKey) {
        if (disposed) {
            return;
        }
        removeTaskRunner(taskKey);
        clearTaskProgress(taskKey);
        notifiedCompletions.remove(taskKey);
        taskRepository.removeTask(taskKey);
    }

    public synchronized void clearAllTasks() {
        if (disposed) {
            return;
        }
        for (TaskRunner runner : new ArrayList<>(activeTaskRunners.values())) {
            if (runner != null) {
                runner.dispose();
            }
        }
        activeTaskRunners.clear();
        taskRunnerFactory.clearAll();
        notifiedCompletions.clear();
        clearAllTaskProgress();
        taskRepository.clearAllTasks();
    }

    /**
     * Ensures every persisted RUNNING task has an active WorkManager observer attached
     * (surviving process death / configuration changes without ViewHolder involvement)
     * and prunes stale transient progress entries for finished tasks.
     */
    public synchronized void reconcileRunningTasks(@Nullable List<TaskEntry> tasks) {
        if (disposed) {
            return;
        }
        Set<String> runningKeys = new HashSet<>();
        if (tasks != null) {
            for (TaskEntry entry : tasks) {
                if (entry == null) {
                    continue;
                }
                if (entry.status == TaskStatus.RUNNING) {
                    runningKeys.add(entry.taskKey);
                    if (!pendingEnqueueKeys.contains(entry.taskKey)
                            && entry.workId != null
                            && !entry.workId.isEmpty()) {
                        TaskRunner taskRunner = getOrCreateTaskRunner(entry.taskKey);
                        taskRunner.initTask(entry.taskKey, this);
                        taskRunner.observeExistingWork(entry.workId);
                    }
                }
            }
        }

        boolean progressRemoved = false;
        for (String key : new ArrayList<>(progressBackingMap.keySet())) {
            if (!runningKeys.contains(key)) {
                progressBackingMap.remove(key);
                progressRemoved = true;
            }
        }
        if (progressRemoved) {
            publishProgressSnapshot();
        }
    }

    @Override
    public synchronized void onTaskProgress(
            @NonNull String taskKey,
            @Nullable String progressMessage,
            @Nullable String modelName
    ) {
        if (disposed) {
            return;
        }
        TaskProgress previous = progressBackingMap.get(taskKey);
        TaskProgress next = TaskProgressParser.parse(previous, progressMessage, modelName);
        if (!Objects.equals(previous, next)) {
            progressBackingMap.put(taskKey, next);
            publishProgressSnapshot();
        }
    }

    @Override
    public synchronized void onTaskFinished(
            @NonNull String taskKey,
            @NonNull WorkInfo.State finalState,
            @Nullable String outputResult,
            @Nullable String outputError,
            @Nullable String outputModelName,
            long fallbackElapsedMs
    ) {
        if (disposed) {
            return;
        }
        clearTaskProgress(taskKey);

        if (taskRepository.getTask(taskKey) == null) {
            return;
        }

        TaskStatus terminalStatus = mapWorkStateToTaskStatus(finalState);
        String fallbackResultText = null;
        if (terminalStatus == TaskStatus.SUCCEEDED) {
            fallbackResultText = outputResult;
        } else if (terminalStatus == TaskStatus.FAILED) {
            fallbackResultText = outputError != null ? outputError : "Unknown error";
        }

        // Only updates TaskRepository if TranscriptionWorker.finalizeWork did not already persist terminal state.
        taskRepository.reconcileTerminalStateIfRunning(
                taskKey,
                terminalStatus,
                fallbackResultText,
                outputModelName,
                fallbackElapsedMs
        );

        if (!notifiedCompletions.add(taskKey)) {
            return;
        }

        TaskEntry entry = taskRepository.getTask(taskKey);
        if (entry == null) {
            return;
        }
        if (terminalStatus == TaskStatus.SUCCEEDED) {
            String finalResult = entry.resultText != null ? entry.resultText : outputResult;
            if (finalResult != null && !finalResult.isEmpty()) {
                completionCallback.onTaskSucceeded(finalResult);
            }
        } else if (terminalStatus == TaskStatus.FAILED) {
            String finalError = entry.resultText != null ? entry.resultText : outputError;
            if (TranscriptionWorker.ERROR_OUT_OF_MEMORY.equals(finalError)) {
                completionCallback.onTaskOutOfMemory();
            }
        }
    }

    public synchronized void dispose() {
        disposed = true;
        for (TaskRunner runner : new ArrayList<>(activeTaskRunners.values())) {
            if (runner != null) {
                runner.dispose();
            }
        }
        activeTaskRunners.clear();
        taskRunnerFactory.clearAll();
        progressBackingMap.clear();
        notifiedCompletions.clear();
        pendingEnqueueKeys.clear();
    }

    @NonNull
    private TaskRunner getOrCreateTaskRunner(@NonNull String taskKey) {
        TaskRunner runner = activeTaskRunners.get(taskKey);
        if (runner == null) {
            runner = taskRunnerFactory.create(taskKey);
            activeTaskRunners.put(taskKey, runner);
        }
        return runner;
    }

    private void removeTaskRunner(@NonNull String taskKey) {
        TaskRunner runner = activeTaskRunners.remove(taskKey);
        if (runner != null) {
            runner.dispose();
        }
    }

    private void setTaskProgress(@NonNull String taskKey, @NonNull TaskProgress progress) {
        if (!Objects.equals(progressBackingMap.get(taskKey), progress)) {
            progressBackingMap.put(taskKey, progress);
            publishProgressSnapshot();
        }
    }

    private void clearTaskProgress(@NonNull String taskKey) {
        if (progressBackingMap.remove(taskKey) != null) {
            publishProgressSnapshot();
        }
    }

    private void clearAllTaskProgress() {
        if (!progressBackingMap.isEmpty()) {
            progressBackingMap.clear();
            publishProgressSnapshot();
        }
    }

    private void publishProgressSnapshot() {
        Map<String, TaskProgress> snapshot = progressBackingMap.isEmpty()
                ? Collections.emptyMap()
                : Collections.unmodifiableMap(new HashMap<>(progressBackingMap));
        Looper mainLooper = Looper.getMainLooper();
        if (mainLooper != null && Looper.myLooper() == mainLooper) {
            _taskProgressMap.setValue(snapshot);
        } else {
            _taskProgressMap.postValue(snapshot);
        }
    }

    @NonNull
    private static TaskStatus mapWorkStateToTaskStatus(@NonNull WorkInfo.State state) {
        if (state == WorkInfo.State.SUCCEEDED) {
            return TaskStatus.SUCCEEDED;
        }
        if (state == WorkInfo.State.CANCELLED) {
            return TaskStatus.CANCELLED;
        }
        return TaskStatus.FAILED;
    }
}
