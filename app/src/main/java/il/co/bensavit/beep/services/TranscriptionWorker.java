package il.co.bensavit.beep.services;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.content.Context;
import android.content.pm.ServiceInfo;
import android.os.Build;
import android.os.Process;

import androidx.annotation.NonNull;
import androidx.annotation.VisibleForTesting;
import androidx.core.app.NotificationCompat;
import androidx.work.Data;
import androidx.work.ForegroundInfo;
import androidx.work.Worker;
import androidx.work.WorkerParameters;

import com.google.common.util.concurrent.FutureCallback;
import com.google.common.util.concurrent.Futures;
import com.google.common.util.concurrent.ListenableFuture;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

import il.co.bensavit.beep.R;
import il.co.bensavit.beep.data.TaskEntry;
import il.co.bensavit.beep.data.TaskExecutionConfig;
import il.co.bensavit.beep.data.TaskRepository;
import il.co.bensavit.beep.data.TaskStatus;
import il.co.bensavit.beep.services.engine.GeminiApiEngine;
import il.co.bensavit.beep.services.engine.LocalWhisperEngine;
import il.co.bensavit.beep.services.engine.TranscriptionEngine;
import il.co.bensavit.beep.services.gemini.GeminiErrorFormatter;
import il.co.bensavit.beep.utils.Logger;
import il.co.bensavit.beep.utils.ModelUtils;
import il.co.bensavit.beep.utils.MonotonicClock;
import il.co.bensavit.beep.utils.StorageUtils;
import il.co.bensavit.beep.utils.TaskProgressProtocol;
import il.co.bensavit.beep.utils.TaskTimeoutScheduler;

/**
 * WorkManager background worker managing persistent execution of offline Whisper or online Gemini transcription tasks.
 *
 * <p><b>Architecture Metadata:</b></p>
 * <ul>
 *   <li><b>Threading Model:</b> Background Thread - Executes inside WorkManager background worker thread</li>
 *   <li><b>Singleton / Scope:</b> Not a Singleton (Instantiated per WorkManager execution job)</li>
 *   <li><b>Architectural Role:</b> Background Execution / WorkManager Worker Task</li>
 *   <li><b>Statefulness:</b> Stateful (Manages job parameters, foreground notifications, and task completion)</li>
 * </ul>
 */
public class TranscriptionWorker extends Worker {
    private static final String TAG = "TranscriptionWorker";
    private final int notificationId = getId().hashCode();
    private static final String CHANNEL_ID = "transcription_channel";

    public static final String KEY_TASK_KEY = "task_key";
    public static final String KEY_FILE_PATH = "file_path";
    public static final String KEY_LANGUAGE = "language";
    public static final String KEY_USE_GEMINI = "use_gemini";
    public static final String KEY_PROGRESS = "progress_msg";
    public static final String KEY_RESULT = "transcription_result";
    public static final String KEY_ERROR = "error_msg";
    public static final String KEY_MODEL_NAME = "model_name";
    public static final String ERROR_OUT_OF_MEMORY = "OUT_OF_MEMORY";

    private volatile String activeRequestId;
    private volatile CountDownLatch workLatch;
    private final AtomicBoolean isCancelledRequested = new AtomicBoolean(false);
    private final AtomicBoolean isInternallyAborted = new AtomicBoolean(false);
    private final Object notificationLock = new Object();
    private volatile boolean isFinalized = false;
    private volatile boolean isResultPersisted = false;

    @VisibleForTesting
    static class TaskOutcome {
        final TaskStatus status;
        final String message;
        final boolean isError;

        TaskOutcome(TaskStatus status, String message, boolean isError) {
            this.status = status;
            this.message = message;
            this.isError = isError;
        }
    }

    public TranscriptionWorker(@NonNull Context context, @NonNull WorkerParameters workerParams) {
        super(context, workerParams);
    }

    @NonNull
    @Override
    public ForegroundInfo getForegroundInfo() {
        return createForegroundInfo(getApplicationContext().getString(R.string.transcription_starting));
    }

    private void ensureNotificationChannel(@NonNull Context context) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            NotificationManager notificationManager = (NotificationManager) context.getSystemService(Context.NOTIFICATION_SERVICE);
            if (notificationManager != null && notificationManager.getNotificationChannel(CHANNEL_ID) == null) {
                NotificationChannel channel = new NotificationChannel(
                        CHANNEL_ID,
                        context.getString(R.string.app_name) + " Transcription",
                        NotificationManager.IMPORTANCE_LOW
                );
                notificationManager.createNotificationChannel(channel);
            }
        }
    }

    private ForegroundInfo createForegroundInfo(@NonNull String progressMsg) {
        Context context = getApplicationContext();
        ensureNotificationChannel(context);

        NotificationCompat.Builder builder = new NotificationCompat.Builder(context, CHANNEL_ID)
                .setContentTitle(context.getString(R.string.app_name) + " Transcription")
                .setContentText(progressMsg)
                .setSmallIcon(R.mipmap.ic_launcher)
                .setOngoing(true)
                .setPriority(NotificationCompat.PRIORITY_LOW);

        Notification notification = builder.build();

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            return new ForegroundInfo(
                    notificationId,
                    notification,
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
            );
        }
        return new ForegroundInfo(notificationId, notification);
    }

    @NonNull
    @Override
    public Result doWork() {
        try {
            Process.setThreadPriority(Process.THREAD_PRIORITY_MORE_FAVORABLE);
        } catch (Throwable t) {
            Logger.w(TAG, "Failed to set thread priority for transcription worker: " + t.getMessage());
        }

        final String taskKey = getInputData().getString(KEY_TASK_KEY);
        final long startTime = MonotonicClock.positiveElapsedRealtimeMs();
        final TaskRepository taskRepository = TaskRepository.getInstance(getApplicationContext());
        final AtomicReference<String> actualModelSelected = new AtomicReference<>();
        final AtomicReference<TaskOutcome> outcomeRef = new AtomicReference<>();

        try {
            final TaskEntry entry = taskKey != null ? taskRepository.getTask(taskKey) : null;
            if (taskKey != null && entry == null) {
                Logger.w(TAG, "Task entry " + taskKey + " no longer exists in repository. Aborting worker early.");
                cancelActiveRequest();
                return Result.success();
            }
            if (entry != null && entry.workId != null && !entry.workId.equals(getId().toString())) {
                Logger.w(TAG, "Worker for task " + taskKey + " superseded by newer workId " + entry.workId + ". Aborting stale worker.");
                cancelActiveRequest();
                return Result.success();
            }
            if (entry != null && entry.status != TaskStatus.RUNNING) {
                Logger.w(TAG, "Task " + taskKey + " is no longer RUNNING (status=" + entry.status + "). Aborting stale worker.");
                cancelActiveRequest();
                return Result.success();
            }
            if (isCancelledRequested()) {
                Logger.taskW(taskKey, TAG, "Worker was stopped before processing");
                cancelActiveRequest();
                return finalizeWork(taskKey, startTime, new TaskOutcome(TaskStatus.CANCELLED, null, true), actualModelSelected.get());
            }

            try {
                ListenableFuture<Void> foregroundFuture = setForegroundAsync(createForegroundInfo(getApplicationContext().getString(R.string.transcription_starting)));
                foregroundFuture.addListener(() -> {
                    try {
                        foregroundFuture.get();
                    } catch (Exception e) {
                        Logger.w(TAG, "Failed to set foreground status: " + e.getMessage());
                    }
                }, Runnable::run);
            } catch (Exception e) {
                Logger.w(TAG, "Failed to set foreground status: " + e.getMessage());
            }

            final String inputFilePath = getInputData().getString(KEY_FILE_PATH);
            final File file = (entry != null && entry.file != null)
                    ? entry.file
                    : (inputFilePath != null ? new File(inputFilePath) : null);

            if (file == null) {
                Logger.taskE(taskKey, TAG, "Error: File path is null");
                return finalizeWork(taskKey, startTime, new TaskOutcome(TaskStatus.FAILED, "File path is null", true), null);
            }

            final TaskExecutionConfig config;
            if (entry != null && entry.executionConfig != null) {
                config = entry.executionConfig;
            } else {
                config = new TaskExecutionConfig(
                        getInputData().getBoolean(KEY_USE_GEMINI, false),
                        entry != null ? entry.modelName : null,
                        getInputData().getString(KEY_LANGUAGE),
                        null,
                        true,
                        TaskExecutionConfig.DEFAULT_TIMEOUT_MINUTES,
                        true,
                        false
                );
            }

            final boolean useGemini = config.useGemini;
            final String language = config.language;
            final int timeoutMinutes = config.timeoutMinutes;

            Logger.taskI(taskKey, TAG, "Starting transcription for " + file.getName()
                    + " [Mode: " + (useGemini ? "Online/Gemini" : "Offline/Whisper")
                    + ", Model: " + (config.requestedModelName != null ? config.requestedModelName : "default")
                    + ", Language: " + language + "]");

            workLatch = new CountDownLatch(1);
            if (isCancelledRequested()) {
                Logger.taskW(taskKey, TAG, "Worker was stopped before processing");
                cancelActiveRequest();
                return finalizeWork(taskKey, startTime, new TaskOutcome(TaskStatus.CANCELLED, null, true), actualModelSelected.get());
            }

            if (taskKey != null) {
                try {
                    taskRepository.markTaskExecutionStarted(taskKey, getId().toString(), startTime);
                } catch (Exception e) {
                    Logger.w(TAG, "Failed to record task execution start time: " + e.getMessage());
                }
            }

            TranscriptionCallback callback = createTranscriptionCallback(
                    taskKey,
                    taskRepository,
                    actualModelSelected,
                    outcomeRef
            );

            if (isCancelledRequested()) {
                cancelActiveRequest();
                return finalizeWork(taskKey, startTime, new TaskOutcome(TaskStatus.CANCELLED, null, true), actualModelSelected.get());
            }

            String reqId = UUID.randomUUID().toString();
            activeRequestId = reqId;

            TranscriptionEngine engine = useGemini ? new GeminiApiEngine() : new LocalWhisperEngine();
            engine.executeTranscription(getApplicationContext(), file, config, reqId, callback);

            if (isCancelledRequested()) {
                cancelActiveRequest();
            }

            try (TaskTimeoutScheduler.TimeoutRegistration timeoutReg = TaskTimeoutScheduler.getInstance().scheduleTimeout(
                    activeRequestId,
                    timeoutMinutes,
                    () -> {
                        Logger.e(TAG, "Worker timed out after " + timeoutMinutes + " minutes");
                        recordTimeoutOutcome(taskKey, timeoutMinutes, outcomeRef);
                        abortActiveRequest();
                        if (workLatch != null) {
                            workLatch.countDown();
                        }
                    })) {

                try {
                    workLatch.await();
                } catch (InterruptedException ie) {
                    Logger.i(TAG, "Worker interrupted, stopping transcription: " + ie.getMessage());
                    Thread.currentThread().interrupt();
                    TaskOutcome outcome = resolveInterruptedOutcome(outcomeRef);
                    return finalizeWork(taskKey, startTime, outcome, actualModelSelected.get());
                }
            }

            TaskOutcome outcome = resolveFallbackOutcome(outcomeRef);
            return finalizeWork(taskKey, startTime, outcome, actualModelSelected.get());

        } catch (Throwable t) {
            return handleUnexpectedError(taskKey, startTime, t, outcomeRef, actualModelSelected.get());
        }
    }

    @VisibleForTesting
    Result handleUnexpectedError(
            String taskKey,
            long startTime,
            @NonNull Throwable t,
            @NonNull AtomicReference<TaskOutcome> outcomeRef,
            String selectedModel
    ) {
        Logger.e(TAG, "Unexpected error in doWork background thread", t);
        if (isFinalized) {
            boolean cancelled = isCancelledRequested();
            abortActiveRequest();
            synchronized (notificationLock) {
                if (!isResultPersisted && taskKey != null) {
                    try {
                        TaskStatus fallbackStatus = cancelled ? TaskStatus.CANCELLED : TaskStatus.FAILED;
                        String fallbackError = cancelled
                                ? null
                                : ((t instanceof OutOfMemoryError)
                                        ? ERROR_OUT_OF_MEMORY
                                        : "Error: " + GeminiErrorFormatter.summarizeThrowable(t));
                        TaskRepository.getInstance(getApplicationContext()).updateTaskResult(
                                taskKey,
                                getId().toString(),
                                fallbackStatus,
                                fallbackError,
                                selectedModel,
                                Math.max(0L, MonotonicClock.elapsedRealtimeMs() - startTime)
                        );
                        isResultPersisted = true;
                    } catch (Throwable ignored) {
                        // Best-effort persistence under OOM/post-finalization error.
                    }
                }
            }
            return Result.success();
        }
        boolean cancelled = isCancelledRequested();
        recordUnexpectedErrorOutcome(taskKey, t, outcomeRef);
        abortActiveRequest();
        TaskOutcome outcome = outcomeRef.get();
        if (outcome == null) {
            outcome = cancelled
                    ? new TaskOutcome(TaskStatus.CANCELLED, null, true)
                    : new TaskOutcome(TaskStatus.FAILED, "Error: " + GeminiErrorFormatter.summarizeThrowable(t), true);
        }
        return finalizeWork(taskKey, startTime, outcome, selectedModel);
    }

    @VisibleForTesting
    void recordTimeoutOutcome(
            String taskKey,
            int timeoutMinutes,
            @NonNull AtomicReference<TaskOutcome> outcomeRef
    ) {
        if (isFinalized) {
            return;
        }
        boolean cancelled = isCancelledRequested();
        TaskOutcome outcome = cancelled
                ? new TaskOutcome(TaskStatus.CANCELLED, null, true)
                : new TaskOutcome(TaskStatus.FAILED, "Transcription timed out", true);
        if (outcomeRef.compareAndSet(null, outcome) && !cancelled) {
            synchronized (notificationLock) {
                if (!isFinalized && !isCancelledRequested()) {
                    Logger.taskE(taskKey, TAG, "Worker timed out after " + timeoutMinutes + " minutes");
                }
            }
        }
    }

    @VisibleForTesting
    void recordUnexpectedErrorOutcome(
            String taskKey,
            @NonNull Throwable t,
            @NonNull AtomicReference<TaskOutcome> outcomeRef
    ) {
        if (isFinalized) {
            return;
        }
        boolean cancelled = isCancelledRequested();
        String errorDetail = cancelled ? null : GeminiErrorFormatter.summarizeThrowable(t);
        TaskOutcome errorOutcome = cancelled
                ? new TaskOutcome(TaskStatus.CANCELLED, null, true)
                : new TaskOutcome(TaskStatus.FAILED, "Error: " + errorDetail, true);
        if (outcomeRef.compareAndSet(null, errorOutcome) && !cancelled) {
            synchronized (notificationLock) {
                if (!isFinalized && !isCancelledRequested()) {
                    Logger.taskE(taskKey, TAG, "Unexpected worker error: " + errorDetail);
                }
            }
        }
    }

    @VisibleForTesting
    TaskOutcome resolveInterruptedOutcome(@NonNull AtomicReference<TaskOutcome> outcomeRef) {
        boolean cancelled = isCancelledRequested();
        TaskOutcome interruptedOutcome = cancelled
                ? new TaskOutcome(TaskStatus.CANCELLED, null, true)
                : new TaskOutcome(TaskStatus.FAILED, "Interrupted", true);
        outcomeRef.compareAndSet(null, interruptedOutcome);
        if (cancelled) {
            cancelActiveRequest();
        } else {
            abortActiveRequest();
        }
        return outcomeRef.get();
    }

    @VisibleForTesting
    TaskOutcome resolveFallbackOutcome(@NonNull AtomicReference<TaskOutcome> outcomeRef) {
        TaskOutcome existing = outcomeRef.get();
        if (existing != null) {
            return existing;
        }
        boolean cancelled = isCancelledRequested();
        TaskOutcome fallbackOutcome = new TaskOutcome(
                cancelled ? TaskStatus.CANCELLED : TaskStatus.FAILED,
                cancelled ? null : "Unknown error",
                true);
        outcomeRef.compareAndSet(null, fallbackOutcome);
        return outcomeRef.get();
    }

    @VisibleForTesting
    TranscriptionCallback createTranscriptionCallback(
            String taskKey,
            @NonNull TaskRepository taskRepository,
            @NonNull AtomicReference<String> actualModelSelected,
            @NonNull AtomicReference<TaskOutcome> outcomeRef
    ) {
        return new TranscriptionCallback() {
            @Override
            public void onLog(String message) {
                if (message == null || message.isEmpty()) {
                    return;
                }
                synchronized (notificationLock) {
                    if (!isFinalized && !isCancelledRequested() && !isInternallyAborted.get() && outcomeRef.get() == null) {
                        Logger.taskW(taskKey, TAG, message);
                    }
                }
            }

            @Override
            public void onProgress(String message) {
                if (isFinalized || isCancelledRequested() || isInternallyAborted.get() || outcomeRef.get() != null) {
                    return;
                }
                String displayMessage = TaskProgressProtocol.extractDisplayMessage(message);
                if (displayMessage != null && !displayMessage.isEmpty()) {
                    synchronized (notificationLock) {
                        if (!isFinalized && !isCancelledRequested() && !isInternallyAborted.get() && outcomeRef.get() == null) {
                            Logger.taskI(taskKey, TAG, displayMessage);
                        }
                    }
                }
                String parsedSelectedModel = TaskProgressProtocol.extractSelectedModelId(message);
                if (parsedSelectedModel != null) {
                    actualModelSelected.set(parsedSelectedModel);
                }
                String selectedModel = actualModelSelected.get();
                if (taskKey != null) {
                    try {
                        taskRepository.updateTaskProgress(taskKey, getId().toString(), message, selectedModel);
                    } catch (Exception e) {
                        Logger.w(TAG, "Failed to update task repository progress: " + e.getMessage());
                    }
                }
                Data.Builder progressBuilder = new Data.Builder().putString(KEY_PROGRESS, message);
                if (selectedModel != null && !selectedModel.isEmpty()) {
                    progressBuilder.putString(KEY_MODEL_NAME, selectedModel);
                }
                try {
                    Futures.addCallback(
                            setProgressAsync(progressBuilder.build()),
                            new FutureCallback<>() {
                                @Override
                                public void onSuccess(Void result) {
                                    // Progress update persisted successfully.
                                }

                                @Override
                                public void onFailure(@NonNull Throwable t) {
                                    Logger.w(TAG, "Failed to update WorkManager progress: " + t.getMessage());
                                }
                            },
                            Runnable::run
                    );
                    Context context = getApplicationContext();
                    NotificationManager notificationManager = (NotificationManager) context.getSystemService(Context.NOTIFICATION_SERVICE);
                    if (notificationManager != null) {
                        String notificationText = formatNotificationText(context, message, displayMessage, selectedModel);
                        Notification notification = new NotificationCompat.Builder(context, CHANNEL_ID)
                                .setContentTitle(context.getString(R.string.app_name) + " Transcription")
                                .setContentText(notificationText)
                                .setSmallIcon(R.mipmap.ic_launcher)
                                .setOngoing(true)
                                .setPriority(NotificationCompat.PRIORITY_LOW)
                                .build();
                        synchronized (notificationLock) {
                            if (!isFinalized && !isCancelledRequested() && !isInternallyAborted.get() && outcomeRef.get() == null) {
                                notificationManager.notify(notificationId, notification);
                            }
                        }
                    }
                } catch (Exception e) {
                    // Ignore notification update error if worker is finishing or stopped
                }
            }

            @Override
            public void onSuccess(String result) {
                if (isFinalized) {
                    return;
                }
                boolean cancelled = isCancelledRequested();
                try {
                    TaskOutcome outcome = cancelled
                            ? new TaskOutcome(TaskStatus.CANCELLED, null, true)
                            : new TaskOutcome(TaskStatus.SUCCEEDED, result, false);
                    if (outcomeRef.compareAndSet(null, outcome) && !cancelled) {
                        synchronized (notificationLock) {
                            if (!isFinalized && !isCancelledRequested()) {
                                Logger.taskI(taskKey, TAG, "Transcription completed successfully.");
                            }
                        }
                    }
                } finally {
                    if (workLatch != null) {
                        workLatch.countDown();
                    }
                }
            }

            @Override
            public void onError(String error) {
                if (isFinalized) {
                    return;
                }
                boolean cancelled = isCancelledRequested();
                try {
                    TaskOutcome outcome = cancelled
                            ? new TaskOutcome(TaskStatus.CANCELLED, null, true)
                            : new TaskOutcome(TaskStatus.FAILED, error, true);
                    if (outcomeRef.compareAndSet(null, outcome) && !cancelled) {
                        synchronized (notificationLock) {
                            if (!isFinalized && !isCancelledRequested()) {
                                Logger.taskE(taskKey, TAG, "Transcription error: " + error);
                            }
                        }
                    }
                } finally {
                    if (workLatch != null) {
                        workLatch.countDown();
                    }
                }
            }
        };
    }

    @VisibleForTesting
    Result finalizeWork(String taskKey, long startTime, TaskOutcome outcome, String selectedModel) {
        long elapsedTimeMs = Math.max(0L, MonotonicClock.elapsedRealtimeMs() - startTime);
        String finalOutputText = outcome.message;
        boolean cancelled = isCancelledRequested();
        boolean isCancelledErrorOutcome = outcome.isError && (outcome.status == TaskStatus.CANCELLED || cancelled);

        if (outcome.isError) {
            abortActiveRequest();
            if (isCancelledErrorOutcome) {
                finalOutputText = null;
            } else {
                if (finalOutputText != null && (finalOutputText.contains("OutOfMemory") || finalOutputText.contains("alloc"))) {
                    finalOutputText = ERROR_OUT_OF_MEMORY;
                }
                if (finalOutputText == null) {
                    finalOutputText = "Unknown error";
                }
            }
        }

        synchronized (notificationLock) {
            isFinalized = true;
            try {
                NotificationManager notificationManager = (NotificationManager) getApplicationContext().getSystemService(Context.NOTIFICATION_SERVICE);
                if (notificationManager != null) {
                    notificationManager.cancel(notificationId);
                }
            } catch (Throwable t) {
                Logger.w(TAG, "Failed to cancel notification: " + t.getMessage());
            }

            if (taskKey != null && !isResultPersisted) {
                try {
                    TaskStatus statusToSave = isCancelledErrorOutcome ? TaskStatus.CANCELLED : outcome.status;
                    TaskRepository.getInstance(getApplicationContext()).updateTaskResult(
                            taskKey,
                            getId().toString(),
                            statusToSave,
                            finalOutputText,
                            selectedModel,
                            elapsedTimeMs
                    );
                    isResultPersisted = true;
                } catch (Exception e) {
                    Logger.e(TAG, "Failed to update task repository result", e);
                }
            }
        }

        Data.Builder outputBuilder = new Data.Builder();
        if (selectedModel != null && !selectedModel.isEmpty()) {
            outputBuilder.putString(KEY_MODEL_NAME, selectedModel);
        }

        if (!outcome.isError) {
            if (finalOutputText != null && finalOutputText.getBytes(StandardCharsets.UTF_8).length <= 8000) {
                outputBuilder.putString(KEY_RESULT, finalOutputText);
            }
        } else {
            if (finalOutputText != null && finalOutputText.getBytes(StandardCharsets.UTF_8).length > 8000) {
                int limit = Math.min(finalOutputText.length(), 2000);
                if (limit > 0 && Character.isHighSurrogate(finalOutputText.charAt(limit - 1))) {
                    limit--;
                }
                finalOutputText = finalOutputText.substring(0, limit) + "... [Truncated]";
            }
            if (finalOutputText != null) {
                outputBuilder.putString(KEY_ERROR, finalOutputText);
            }
        }
        return Result.success(outputBuilder.build());
    }

    @VisibleForTesting
    static String formatNotificationText(
            @NonNull Context context,
            String rawMessage,
            String displayMessage,
            String selectedModel
    ) {
        if (TaskProgressProtocol.isModelSelectedPayload(rawMessage)) {
            String modelId = TaskProgressProtocol.extractSelectedModelId(rawMessage);
            String displayName = ModelUtils.formatModelDisplayName(context, modelId != null ? modelId : "");
            if (displayName != null && !displayName.isEmpty()) {
                return context.getString(R.string.model_subtitle, displayName);
            }
            return context.getString(R.string.transcription_starting);
        }
        if (TaskProgressProtocol.isFetchingModelsPayload(rawMessage)) {
            return context.getString(R.string.fetching_models);
        }
        String normalizedDisplay = TaskProgressProtocol.normalize(displayMessage);
        String text = normalizedDisplay != null
                ? normalizedDisplay
                : context.getString(R.string.transcription_starting);
        if (text.equals(context.getString(R.string.fetching_models))) {
            return text;
        }
        String normalizedModel = TaskProgressProtocol.normalize(selectedModel);
        if (normalizedModel != null && !"auto".equalsIgnoreCase(normalizedModel)) {
            String modelDisplay = ModelUtils.formatModelDisplayName(context, normalizedModel);
            boolean alreadyPrefixed = text.equals(modelDisplay)
                    || text.startsWith(modelDisplay + " •");
            if (!modelDisplay.isEmpty() && !alreadyPrefixed) {
                return context.getString(R.string.notification_model_stage_format, modelDisplay, text);
            }
        }
        return text;
    }

    private boolean isCancelledRequested() {
        return isStopped() || isCancelledRequested.get()
                || (!isInternallyAborted.get() && activeRequestId != null && WhisperService.INSTANCE.isCancelled(activeRequestId));
    }

    private void abortActiveRequest() {
        isInternallyAborted.set(true);
        String reqId = activeRequestId;
        if (reqId != null) {
            WhisperService.INSTANCE.cancelRequest(reqId);
        }
    }

    private void cancelActiveRequest() {
        isCancelledRequested.set(true);
        String reqId = activeRequestId;
        if (reqId != null) {
            WhisperService.INSTANCE.cancelRequest(reqId);
        }
    }

    @Override
    public void onStopped() {
        super.onStopped();
        isCancelledRequested.set(true);
        Logger.i(TAG, "onStopped called, cancelling transcription");
        cancelActiveRequest();
        CountDownLatch latch = workLatch;
        if (latch != null) {
            latch.countDown();
        }
    }
}
