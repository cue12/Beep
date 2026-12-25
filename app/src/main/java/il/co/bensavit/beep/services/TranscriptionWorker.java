package il.co.bensavit.beep.services;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.content.Context;
import android.content.pm.ServiceInfo;
import android.os.Build;
import android.os.Process;

import androidx.annotation.NonNull;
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
import il.co.bensavit.beep.utils.Logger;
import il.co.bensavit.beep.utils.ModelUtils;
import il.co.bensavit.beep.utils.StorageUtils;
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

    private static class TaskOutcome {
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
        final long startTime = System.currentTimeMillis();
        final TaskRepository taskRepository = TaskRepository.getInstance(getApplicationContext());
        final AtomicReference<String> actualModelSelected = new AtomicReference<>();
        final AtomicReference<TaskOutcome> outcomeRef = new AtomicReference<>();

        try {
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

            final TaskEntry entry = taskKey != null ? taskRepository.getTask(taskKey) : null;
            if (taskKey != null && entry == null) {
                Logger.taskW(taskKey, TAG, "Task entry no longer exists in repository. Aborting worker early.");
                cancelActiveRequest();
                return finalizeWork(taskKey, startTime, new TaskOutcome(TaskStatus.CANCELLED, "Task removed", true), actualModelSelected.get());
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
            if (isStopped()) {
                Logger.taskW(taskKey, TAG, "Worker was stopped before processing");
                cancelActiveRequest();
                return finalizeWork(taskKey, startTime, new TaskOutcome(TaskStatus.CANCELLED, null, true), actualModelSelected.get());
            }

            TranscriptionCallback callback = new TranscriptionCallback() {
                @Override
                public void onProgress(String message) {
                    if (message != null && !message.isEmpty()) {
                        Logger.taskI(taskKey, TAG, message);
                    }
                    if (message != null && message.startsWith("MODEL_SELECTED:")) {
                        actualModelSelected.set(message.substring("MODEL_SELECTED:".length()));
                    }
                    String selectedModel = actualModelSelected.get();
                    if (taskKey != null) {
                        try {
                            taskRepository.updateTaskProgress(taskKey, message, selectedModel);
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
                            String notificationText = message;
                            if (message != null && message.startsWith("MODEL_SELECTED:")) {
                                String modelId = message.substring("MODEL_SELECTED:".length());
                                notificationText = context.getString(R.string.model_subtitle, ModelUtils.formatModelDisplayName(context, modelId));
                            }
                            Notification notification = new NotificationCompat.Builder(context, CHANNEL_ID)
                                    .setContentTitle(context.getString(R.string.app_name) + " Transcription")
                                    .setContentText(notificationText)
                                    .setSmallIcon(R.mipmap.ic_launcher)
                                    .setOngoing(true)
                                    .setPriority(NotificationCompat.PRIORITY_LOW)
                                    .build();
                            notificationManager.notify(notificationId, notification);
                        }
                    } catch (Exception e) {
                        // Ignore notification update error if worker is finishing or stopped
                    }
                }

                @Override
                public void onSuccess(String result) {
                    Logger.taskI(taskKey, TAG, "Transcription completed successfully.");
                    try {
                        outcomeRef.compareAndSet(null, new TaskOutcome(TaskStatus.SUCCEEDED, result, false));
                    } finally {
                        if (workLatch != null) {
                            workLatch.countDown();
                        }
                    }
                }

                @Override
                public void onError(String error) {
                    Logger.taskE(taskKey, TAG, "Transcription error: " + error);
                    try {
                        boolean cancelled = isCancelledRequested();
                        TaskStatus status = cancelled ? TaskStatus.CANCELLED : TaskStatus.FAILED;
                        outcomeRef.compareAndSet(null, new TaskOutcome(status, error, true));
                    } finally {
                        if (workLatch != null) {
                            workLatch.countDown();
                        }
                    }
                }
            };

            if (isCancelledRequested()) {
                cancelActiveRequest();
                return finalizeWork(taskKey, startTime, new TaskOutcome(TaskStatus.CANCELLED, "Transcription cancelled", true), actualModelSelected.get());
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
                        outcomeRef.compareAndSet(null, new TaskOutcome(TaskStatus.FAILED, "Transcription timed out", true));
                        cancelActiveRequest();
                        if (workLatch != null) {
                            workLatch.countDown();
                        }
                    })) {

                try {
                    workLatch.await();
                } catch (InterruptedException ie) {
                    Logger.i(TAG, "Worker interrupted, stopping transcription: " + ie.getMessage());
                    Thread.currentThread().interrupt();
                    cancelActiveRequest();
                    return finalizeWork(taskKey, startTime, new TaskOutcome(TaskStatus.FAILED, "Interrupted", true), actualModelSelected.get());
                }
            }

            TaskOutcome outcome = outcomeRef.get();
            if (outcome == null) {
                outcome = new TaskOutcome(isCancelledRequested() ? TaskStatus.CANCELLED : TaskStatus.FAILED, isCancelledRequested() ? "Transcription cancelled" : "Unknown error", true);
            }
            return finalizeWork(taskKey, startTime, outcome, actualModelSelected.get());

        } catch (Throwable t) {
            Logger.e(TAG, "Unexpected error in doWork background thread", t);
            cancelActiveRequest();
            return finalizeWork(taskKey, startTime, new TaskOutcome(TaskStatus.FAILED, "Error: " + t.getMessage(), true), actualModelSelected.get());
        }
    }

    private Result finalizeWork(String taskKey, long startTime, TaskOutcome outcome, String selectedModel) {
        try {
            NotificationManager notificationManager = (NotificationManager) getApplicationContext().getSystemService(Context.NOTIFICATION_SERVICE);
            if (notificationManager != null) {
                notificationManager.cancel(notificationId);
            }
        } catch (Exception e) {
            Logger.w(TAG, "Failed to cancel notification: " + e.getMessage());
        }

        long elapsedTimeMs = System.currentTimeMillis() - startTime;
        String finalOutputText = outcome.message;

        if (outcome.isError) {
            cancelActiveRequest();
            if (finalOutputText != null && (finalOutputText.contains("OutOfMemory") || finalOutputText.contains("alloc"))) {
                finalOutputText = ERROR_OUT_OF_MEMORY;
            }
            if (finalOutputText == null && outcome.status != TaskStatus.CANCELLED && !isCancelledRequested()) {
                finalOutputText = "Unknown error";
            }
        }

        if (taskKey != null) {
            try {
                TaskStatus statusToSave = outcome.status;
                String persistedResultText = finalOutputText;
                if (outcome.isError && (statusToSave == TaskStatus.CANCELLED || isCancelledRequested())) {
                    statusToSave = TaskStatus.CANCELLED;
                    persistedResultText = null;
                }
                TaskRepository.getInstance(getApplicationContext()).updateTaskResult(
                        taskKey,
                        getId().toString(),
                        statusToSave,
                        persistedResultText,
                        selectedModel,
                        elapsedTimeMs
                );
            } catch (Exception e) {
                Logger.e(TAG, "Failed to update task repository result", e);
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

    private boolean isCancelledRequested() {
        return isStopped() || isCancelledRequested.get() || (activeRequestId != null && WhisperService.INSTANCE.isCancelled(activeRequestId));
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
