package il.co.bensavit.beep;

import android.content.Context;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.work.ExistingWorkPolicy;
import androidx.work.OneTimeWorkRequest;
import androidx.work.WorkInfo;
import androidx.work.WorkManager;

import java.io.File;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import il.co.bensavit.beep.data.TaskEntry;
import il.co.bensavit.beep.data.TaskExecutionConfig;
import il.co.bensavit.beep.data.TaskRepository;
import il.co.bensavit.beep.data.TaskStatus;
import il.co.bensavit.beep.services.TranscriptionWorker;

/**
 * Single-responsibility orchestrator managing active transcription task lifecycles:
 * atomic creation/enqueuing, resend/removal, process-death WorkManager re-attachment,
 * and one-shot completion callbacks.
 *
 * <p><b>Architecture Metadata:</b></p>
 * <ul>
 *   <li><b>Threading Model:</b> Main Thread / Thread-Safe</li>
 *   <li><b>Singleton / Scope:</b> ViewModel-Scoped (Owned by MainViewModel)</li>
 *   <li><b>Architectural Role:</b> Presentation Coordinator / Task Execution Orchestrator</li>
 *   <li><b>Statefulness:</b> Stateful (Holds active task completion notification state)</li>
 * </ul>
 */
public class TaskExecutionCoordinator implements TaskStateListener {

    public interface CompletionCallback {
        void onTaskSucceeded(@NonNull String resultText);
        default void onTaskSucceeded(@NonNull TaskEntry entry) {
            if (entry.resultText != null) {
                onTaskSucceeded(entry.resultText);
            }
        }
        void onTaskOutOfMemory();
    }

    private final Context appContext;
    private final TaskRepository taskRepository;
    private final CompletionCallback completionCallback;
    private final Set<String> notifiedCompletions = new HashSet<>();
    private final Set<String> pendingEnqueueKeys = new HashSet<>();
    private final Set<String> locallyInitiatedKeys = new HashSet<>();
    private boolean disposed = false;
    private boolean initialReconciliationDone = false;

    public TaskExecutionCoordinator(
            @NonNull Context context,
            @NonNull TaskRepository taskRepository,
            @NonNull CompletionCallback completionCallback
    ) {
        this.appContext = context.getApplicationContext();
        this.taskRepository = taskRepository;
        this.completionCallback = completionCallback;
    }

    /**
     * Atomically creates a WorkManager request, persists the TaskEntry once with its workId
     * and self-contained {@link TaskExecutionConfig}, and enqueues execution.
     */
    @Nullable
    public synchronized String startTask(
            @NonNull File file,
            @NonNull TaskExecutionConfig config
    ) {
        if (disposed) {
            return null;
        }
        long timestamp = System.currentTimeMillis();
        String taskKey = file.getAbsolutePath() + "_" + timestamp;
        OneTimeWorkRequest workRequest = TranscriptionTaskViewModel.createWorkRequest(
                file, config.language, config.useGemini, taskKey
        );
        String workId = workRequest.getId().toString();

        pendingEnqueueKeys.add(taskKey);
        locallyInitiatedKeys.add(taskKey);
        try {
            notifiedCompletions.remove(taskKey);
            taskRepository.addTask(file, taskKey, workId, config, timestamp);
            enqueueWorkRequest(workRequest);
            return taskKey;
        } finally {
            pendingEnqueueKeys.remove(taskKey);
        }
    }

    /**
     * Atomically creates a WorkManager request, persists the TaskEntry once with its workId,
     * and enqueues execution.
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
        locallyInitiatedKeys.add(taskKey);
        try {
            notifiedCompletions.remove(taskKey);
            taskRepository.addTask(file, taskKey, workId, initialModelName, timestamp);
            enqueueWorkRequest(workRequest);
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
     * Transitions a task from TaskStatus.MODEL_MISSING to RUNNING with a self-contained {@link TaskExecutionConfig}.
     */
    public synchronized void startPendingModelTask(
            @NonNull String taskKey,
            @NonNull File file,
            @NonNull TaskExecutionConfig config
    ) {
        if (disposed) {
            return;
        }
        OneTimeWorkRequest workRequest = TranscriptionTaskViewModel.createWorkRequest(
                file, config.language, config.useGemini, taskKey
        );
        String workId = workRequest.getId().toString();

        pendingEnqueueKeys.add(taskKey);
        locallyInitiatedKeys.add(taskKey);
        try {
            notifiedCompletions.remove(taskKey);
            if (!taskRepository.updateTaskStatusAndWorkId(taskKey, TaskStatus.RUNNING, workId, config)) {
                return;
            }
            enqueueWorkRequest(workRequest);
        } finally {
            pendingEnqueueKeys.remove(taskKey);
        }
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
        locallyInitiatedKeys.add(taskKey);
        try {
            notifiedCompletions.remove(taskKey);
            if (!taskRepository.updateTaskStatusAndWorkId(taskKey, TaskStatus.RUNNING, workId, modelName)) {
                return;
            }
            enqueueWorkRequest(workRequest);
        } finally {
            pendingEnqueueKeys.remove(taskKey);
        }
    }

    /**
     * Atomically resets an existing non-running task with a self-contained {@link TaskExecutionConfig}
     * and enqueues a new WorkManager job.
     */
    public synchronized void resendTask(
            @NonNull String taskKey,
            @NonNull File file,
            @NonNull TaskExecutionConfig config
    ) {
        if (disposed) {
            return;
        }
        TaskEntry existing = taskRepository.getTask(taskKey);
        if (existing != null && existing.status == TaskStatus.RUNNING) {
            return;
        }

        OneTimeWorkRequest workRequest = TranscriptionTaskViewModel.createWorkRequest(
                file, config.language, config.useGemini, taskKey
        );
        String workId = workRequest.getId().toString();

        pendingEnqueueKeys.add(taskKey);
        locallyInitiatedKeys.add(taskKey);
        try {
            notifiedCompletions.remove(taskKey);
            if (!taskRepository.resetTaskForResend(taskKey, workId, config)) {
                return;
            }
            enqueueWorkRequest(workRequest);
        } finally {
            pendingEnqueueKeys.remove(taskKey);
        }
    }

    /**
     * Atomically resets an existing task to RUNNING with a fresh WorkManager request.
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
        // Disallow resending tasks while actively RUNNING to protect in-progress
        // native Whisper C++ or Gemini API inference from being prematurely aborted
        // and to prevent scheduling duplicate background WorkManager jobs.
        TaskEntry existing = taskRepository.getTask(taskKey);
        if (existing != null && existing.status == TaskStatus.RUNNING) {
            return;
        }

        OneTimeWorkRequest workRequest = TranscriptionTaskViewModel.createWorkRequest(
                file, language, useGemini, taskKey
        );
        String workId = workRequest.getId().toString();

        pendingEnqueueKeys.add(taskKey);
        locallyInitiatedKeys.add(taskKey);
        try {
            notifiedCompletions.remove(taskKey);
            if (!taskRepository.resetTaskForResend(taskKey, workId, modelName)) {
                return;
            }
            enqueueWorkRequest(workRequest);
        } finally {
            pendingEnqueueKeys.remove(taskKey);
        }
    }

    public synchronized void removeTask(@NonNull String taskKey) {
        if (disposed) {
            return;
        }
        notifiedCompletions.remove(taskKey);
        locallyInitiatedKeys.remove(taskKey);
        TaskEntry entry = taskRepository.getTask(taskKey);
        if (entry != null && entry.status == TaskStatus.RUNNING && entry.workId != null && !entry.workId.isEmpty()) {
            try {
                WorkManager.getInstance(appContext).cancelWorkById(UUID.fromString(entry.workId));
            } catch (Exception ignored) {
                // WorkManager is not initialized in unit tests or workId is invalid
            }
        }
        taskRepository.removeTask(taskKey);
    }

    public synchronized void clearAllTasks() {
        if (disposed) {
            return;
        }
        try {
            WorkManager.getInstance(appContext).cancelUniqueWork(TranscriptionTaskViewModel.TRANSCRIPTION_QUEUE_NAME);
        } catch (Throwable ignored) {
            // WorkManager may not be initialized in unit tests.
        }
        notifiedCompletions.clear();
        locallyInitiatedKeys.clear();
        taskRepository.clearAllTasks();
    }

    /**
     * Reconciles completion callbacks directly from TaskRepository SSOT entries across process death.
     */
    public synchronized void reconcileRunningTasks(@Nullable List<TaskEntry> tasks) {
        if (disposed) {
            return;
        }
        boolean isFirstPass = !initialReconciliationDone;
        if (tasks != null) {
            for (TaskEntry entry : tasks) {
                if (entry == null) {
                    continue;
                }
                if (entry.status == TaskStatus.SUCCEEDED) {
                    if (notifiedCompletions.add(entry.taskKey)) {
                        boolean shouldNotify = !isFirstPass || locallyInitiatedKeys.contains(entry.taskKey);
                        if (shouldNotify && entry.resultText != null && !entry.resultText.isEmpty()) {
                            completionCallback.onTaskSucceeded(entry);
                        }
                    }
                } else if (entry.status == TaskStatus.FAILED) {
                    if (notifiedCompletions.add(entry.taskKey)) {
                        boolean shouldNotify = !isFirstPass || locallyInitiatedKeys.contains(entry.taskKey);
                        if (shouldNotify && TranscriptionWorker.ERROR_OUT_OF_MEMORY.equals(entry.resultText)) {
                            completionCallback.onTaskOutOfMemory();
                        }
                    }
                }
            }
            initialReconciliationDone = true;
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
        taskRepository.updateTaskProgress(taskKey, progressMessage, modelName);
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
        if (finalState == WorkInfo.State.CANCELLED || finalState == WorkInfo.State.FAILED) {
            TaskStatus terminalStatus = (finalState == WorkInfo.State.CANCELLED) ? TaskStatus.CANCELLED : TaskStatus.FAILED;
            taskRepository.reconcileTerminalStateIfRunning(taskKey, terminalStatus, outputError, outputModelName, fallbackElapsedMs);
        }
        reconcileRunningTasks(taskRepository.getTasksSnapshot());
    }

    public synchronized void dispose() {
        disposed = true;
        initialReconciliationDone = false;
        locallyInitiatedKeys.clear();
        notifiedCompletions.clear();
        pendingEnqueueKeys.clear();
    }

    private void enqueueWorkRequest(@NonNull OneTimeWorkRequest workRequest) {
        try {
            TranscriptionTaskViewModel.enqueueWork(appContext, workRequest);
        } catch (Throwable ignored) {
            // WorkManager is not initialized in unit tests
        }
    }
}
