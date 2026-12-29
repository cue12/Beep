package il.co.bensavit.beep.services;

import android.annotation.SuppressLint;
import android.app.Application;
import android.app.NotificationManager;
import android.content.Context;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.arch.core.executor.ArchTaskExecutor;
import androidx.arch.core.executor.TaskExecutor;
import androidx.work.Data;
import androidx.work.ListenableWorker;
import androidx.work.WorkInfo;
import androidx.work.WorkerFactory;
import androidx.work.WorkerParameters;
import androidx.work.impl.utils.SerialExecutorImpl;

import com.google.common.util.concurrent.Futures;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.Shadows;
import org.robolectric.annotation.Config;
import org.robolectric.shadows.ShadowNotificationManager;

import java.io.File;
import java.util.Collections;
import java.util.UUID;
import java.util.concurrent.Executor;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import il.co.bensavit.beep.R;
import il.co.bensavit.beep.data.TaskEntry;
import il.co.bensavit.beep.data.TaskRepository;
import il.co.bensavit.beep.data.TaskStatus;
import il.co.bensavit.beep.utils.TaskProgressProtocol;
import kotlin.coroutines.EmptyCoroutineContext;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

@RunWith(RobolectricTestRunner.class)
@Config(application = Application.class)
public class TranscriptionWorkerTest {

    private Context context;
    private TaskRepository repository;

    @Before
    public void setUp() {
        ArchTaskExecutor.getInstance().setDelegate(new TaskExecutor() {
            @Override
            public void executeOnDiskIO(@NonNull Runnable runnable) {
                runnable.run();
            }

            @Override
            public void postToMainThread(@NonNull Runnable runnable) {
                runnable.run();
            }

            @Override
            public boolean isMainThread() {
                return true;
            }
        });
        context = RuntimeEnvironment.getApplication();
        TaskRepository.resetInstanceForTesting();
        repository = TaskRepository.getInstance(context);
        repository.clearAllTasks();
    }

    @After
    public void tearDown() {
        if (repository != null) {
            repository.clearAllTasks();
        }
        TaskRepository.resetInstanceForTesting();
        ArchTaskExecutor.getInstance().setDelegate(null);
    }

    @SuppressLint("RestrictedApi")
    private TranscriptionWorker createWorker(
            @NonNull UUID workId,
            @NonNull String taskKey,
            @NonNull File audioFile,
            @NonNull AtomicInteger foregroundCalls
    ) {
        Data inputData = new Data.Builder()
                .putString(TranscriptionWorker.KEY_TASK_KEY, taskKey)
                .putString(TranscriptionWorker.KEY_FILE_PATH, audioFile.getAbsolutePath())
                .putString(TranscriptionWorker.KEY_LANGUAGE, "auto")
                .putBoolean(TranscriptionWorker.KEY_USE_GEMINI, true)
                .build();

        Executor directExecutor = Runnable::run;
        androidx.work.impl.utils.taskexecutor.TaskExecutor workTaskExecutor =
                new androidx.work.impl.utils.taskexecutor.TaskExecutor() {
                    private final SerialExecutorImpl serialExecutor = new SerialExecutorImpl(directExecutor);

                    @NonNull
                    @Override
                    public Executor getMainThreadExecutor() {
                        return directExecutor;
                    }

                    @NonNull
                    @Override
                    public SerialExecutorImpl getSerialTaskExecutor() {
                        return serialExecutor;
                    }
                };

        WorkerParameters params = new WorkerParameters(
                workId,
                inputData,
                Collections.emptyList(),
                new WorkerParameters.RuntimeExtras(),
                0,
                0,
                directExecutor,
                EmptyCoroutineContext.INSTANCE,
                workTaskExecutor,
                new WorkerFactory() {
                    @Nullable
                    @Override
                    public ListenableWorker createWorker(
                            @NonNull Context appContext,
                            @NonNull String workerClassName,
                            @NonNull WorkerParameters workerParameters
                    ) {
                        return null;
                    }
                },
                (ctx, id, data) -> Futures.immediateFuture(null),
                (ctx, id, foregroundInfo) -> {
                    foregroundCalls.incrementAndGet();
                    return Futures.immediateFuture(null);
                }
        );

        return new TranscriptionWorker(context, params);
    }

    @Test
    public void doWork_supersededWorkId_abortsBeforeExecutionWithoutMutatingResentTask() {
        UUID staleWorkId = UUID.randomUUID();
        UUID currentWorkId = UUID.randomUUID();
        File audioFile = new File("/tmp/stale_worker_test.wav");
        String taskKey = "task_superseded_1";

        repository.addTask(audioFile, taskKey, staleWorkId.toString(), "auto", 1_000L);
        assertTrue(repository.resetTaskForResend(taskKey, currentWorkId.toString(), "gemini-2.5-flash"));

        AtomicInteger foregroundCalls = new AtomicInteger(0);
        TranscriptionWorker worker = createWorker(staleWorkId, taskKey, audioFile, foregroundCalls);
        ListenableWorker.Result result = worker.doWork();

        assertTrue(result instanceof ListenableWorker.Result.Success);
        assertEquals(0, foregroundCalls.get());
        TaskEntry entry = repository.getTask(taskKey);
        assertNotNull(entry);
        assertEquals(TaskStatus.RUNNING, entry.status);
        assertEquals(currentWorkId.toString(), entry.workId);
        assertEquals(0L, entry.runStartTimeMs);
        assertNull(entry.progressMsg);
        assertNull(entry.taskLogs);
        assertEquals("gemini-2.5-flash", entry.modelName);
    }

    @Test
    public void doWork_removedTask_abortsBeforeSettingForeground() {
        UUID workId = UUID.randomUUID();
        File audioFile = new File("/tmp/removed_worker_test.wav");
        String taskKey = "task_removed_1";

        AtomicInteger foregroundCalls = new AtomicInteger(0);
        TranscriptionWorker worker = createWorker(workId, taskKey, audioFile, foregroundCalls);
        ListenableWorker.Result result = worker.doWork();

        assertTrue(result instanceof ListenableWorker.Result.Success);
        assertEquals(0, foregroundCalls.get());
        assertNull(repository.getTask(taskKey));
    }

    @Test
    public void doWork_nonRunningTaskWithMatchingWorkId_abortsWithoutMutatingTerminalState() {
        UUID workId = UUID.randomUUID();
        File audioFile = new File("/tmp/terminal_worker_test.wav");
        String taskKey = "task_terminal_1";

        repository.addTask(audioFile, taskKey, workId.toString(), "gemini-2.5-flash", 1_000L);
        repository.updateTaskResult(taskKey, workId.toString(), TaskStatus.FAILED, "Process interrupted", "gemini-2.5-flash", 1_234L);

        AtomicInteger foregroundCalls = new AtomicInteger(0);
        TranscriptionWorker worker = createWorker(workId, taskKey, audioFile, foregroundCalls);
        ListenableWorker.Result result = worker.doWork();

        assertTrue(result instanceof ListenableWorker.Result.Success);
        assertEquals(0, foregroundCalls.get());
        TaskEntry entry = repository.getTask(taskKey);
        assertNotNull(entry);
        assertEquals(TaskStatus.FAILED, entry.status);
        assertEquals("Process interrupted", entry.resultText);
        assertEquals(1_234L, entry.elapsedTimeMs);
        assertEquals(0L, entry.runStartTimeMs);
        assertNull(entry.taskLogs);
    }

    @SuppressLint("RestrictedApi")
    @Test
    public void doWork_stoppedBeforeProcessing_abortsBeforeSettingForegroundAndMarksCancelled() {
        UUID workId = UUID.randomUUID();
        File audioFile = new File("/tmp/stopped_worker_test.wav");
        String taskKey = "task_stopped_1";

        repository.addTask(audioFile, taskKey, workId.toString(), "gemini-2.5-flash", 1_000L);

        AtomicInteger foregroundCalls = new AtomicInteger(0);
        TranscriptionWorker worker = createWorker(workId, taskKey, audioFile, foregroundCalls);
        worker.stop(WorkInfo.STOP_REASON_CANCELLED_BY_APP);
        assertTrue(worker.isStopped());
        ListenableWorker.Result result = worker.doWork();

        assertTrue(result instanceof ListenableWorker.Result.Success);
        assertEquals(0, foregroundCalls.get());
        TaskEntry entry = repository.getTask(taskKey);
        assertNotNull(entry);
        assertEquals(TaskStatus.CANCELLED, entry.status);
        assertNull(entry.resultText);
        assertEquals(0L, entry.runStartTimeMs);
        assertNull(entry.progressMsg);
    }

    @SuppressLint("RestrictedApi")
    @Test
    public void callback_afterCancellation_ignoresLateProgressAndLogAndDoesNotPostNotification() {
        UUID workId = UUID.randomUUID();
        File audioFile = new File("/tmp/late_cb_test.wav");
        String taskKey = "task_late_cb_1";
        repository.addTask(audioFile, taskKey, workId.toString(), "gemini-2.5-flash", 1_000L);

        AtomicInteger foregroundCalls = new AtomicInteger(0);
        TranscriptionWorker worker = createWorker(workId, taskKey, audioFile, foregroundCalls);
        TranscriptionCallback callback = worker.createTranscriptionCallback(
                taskKey,
                repository,
                new AtomicReference<>("gemini-2.5-flash"),
                new AtomicReference<>()
        );

        NotificationManager nm = (NotificationManager) context.getSystemService(Context.NOTIFICATION_SERVICE);
        ShadowNotificationManager shadowNm = Shadows.shadowOf(nm);
        nm.cancelAll();

        worker.stop(WorkInfo.STOP_REASON_CANCELLED_BY_APP);
        callback.onLog("Late warning after stop");
        callback.onProgress("GEMINI_STAGE:2/3|Late progress after stop");

        assertEquals("Late progress after stop must not post an ongoing notification", 0, shadowNm.size());
        TaskEntry entry = repository.getTask(taskKey);
        assertNotNull(entry);
        assertNull("Late progress after stop must not overwrite progressMsg", entry.progressMsg);
        assertNull("Late log/progress after stop must not append taskLogs", entry.taskLogs);
    }

    @Test
    public void formatNotificationText_avoidsPrefixCollisionAndStaleModelDuringFetchingModels() {
        String fallbackFromLiteToFlash = TranscriptionWorker.formatNotificationText(
                context,
                "GEMINI_STAGE:2/3|Gemini 2.5 Flash Lite quota reached — trying next model (2/3)…",
                "Gemini 2.5 Flash Lite quota reached — trying next model (2/3)…",
                "gemini-2.5-flash"
        );
        assertEquals(
                "Gemini 2.5 Flash • Gemini 2.5 Flash Lite quota reached — trying next model (2/3)…",
                fallbackFromLiteToFlash
        );

        String fetchingText = context.getString(R.string.fetching_models);
        String duringRefresh = TranscriptionWorker.formatNotificationText(
                context,
                fetchingText,
                fetchingText,
                "gemini-retired-flash"
        );
        assertEquals(fetchingText, duringRefresh);

        String structuredCrossLocaleRefresh = TranscriptionWorker.formatNotificationText(
                context,
                TaskProgressProtocol.FETCHING_MODELS_PREFIX + "Buscando modelos en línea...",
                "Buscando modelos en línea...",
                "gemini-retired-flash"
        );
        assertEquals(fetchingText, structuredCrossLocaleRefresh);

        String bareTokenRefresh = TranscriptionWorker.formatNotificationText(
                context,
                TaskProgressProtocol.FETCHING_MODELS_TOKEN,
                null,
                "gemini-retired-flash"
        );
        assertEquals(fetchingText, bareTokenRefresh);

        String startingText = context.getString(R.string.transcription_starting);
        assertEquals(
                startingText,
                TranscriptionWorker.formatNotificationText(
                        context,
                        TaskProgressProtocol.MODEL_SELECTED_PREFIX + "|2/3",
                        null,
                        null
                )
        );
        assertEquals(
                startingText,
                TranscriptionWorker.formatNotificationText(
                        context,
                        TaskProgressProtocol.MODEL_SELECTED_PREFIX,
                        null,
                        null
                )
        );
        assertEquals(
                context.getString(R.string.model_subtitle, "Gemini 2.5 Flash"),
                TranscriptionWorker.formatNotificationText(
                        context,
                        "  " + TaskProgressProtocol.MODEL_SELECTED_PREFIX + "gemini-2.5-flash|2/3  ",
                        null,
                        null
                )
        );
        assertEquals(
                fetchingText,
                TranscriptionWorker.formatNotificationText(
                        context,
                        "  " + TaskProgressProtocol.FETCHING_MODELS_TOKEN + "  ",
                        null,
                        "gemini-retired-flash"
                )
        );
        assertEquals(
                context.getString(R.string.notification_model_stage_format, "Gemini 2.5 Flash", startingText),
                TranscriptionWorker.formatNotificationText(
                        context,
                        "   ",
                        "   ",
                        "  gemini-2.5-flash  "
                )
        );
        assertEquals(
                fetchingText,
                TranscriptionWorker.formatNotificationText(
                        context,
                        "  " + fetchingText + "  ",
                        "  " + fetchingText + "  ",
                        "gemini-retired-flash"
                )
        );
        assertEquals(
                "Transcribing audio...",
                TranscriptionWorker.formatNotificationText(
                        context,
                        "Transcribing audio...",
                        "  Transcribing audio...  ",
                        "  auto  "
                )
        );
    }

    @SuppressLint("RestrictedApi")
    @Test
    public void callback_onSuccessAfterStop_recordsCancelledWithoutLoggingSuccess() {
        UUID workId = UUID.randomUUID();
        File audioFile = new File("/tmp/late_success_test.wav");
        String taskKey = "task_late_success_1";
        repository.addTask(audioFile, taskKey, workId.toString(), "gemini-2.5-flash", 1_000L);

        AtomicInteger foregroundCalls = new AtomicInteger(0);
        TranscriptionWorker worker = createWorker(workId, taskKey, audioFile, foregroundCalls);
        AtomicReference<TranscriptionWorker.TaskOutcome> outcomeRef = new AtomicReference<>();
        TranscriptionCallback callback = worker.createTranscriptionCallback(
                taskKey,
                repository,
                new AtomicReference<>("gemini-2.5-flash"),
                outcomeRef
        );

        worker.stop(WorkInfo.STOP_REASON_CANCELLED_BY_APP);
        callback.onSuccess("Late transcription result");

        TranscriptionWorker.TaskOutcome outcome = outcomeRef.get();
        assertNotNull(outcome);
        assertEquals(TaskStatus.CANCELLED, outcome.status);
        assertTrue(outcome.isError);
        assertNull(outcome.message);

        TaskEntry entry = repository.getTask(taskKey);
        assertNotNull(entry);
        assertNull("Cancelled onSuccess must not append completion log", entry.taskLogs);
    }

    @SuppressLint("RestrictedApi")
    @Test
    public void callback_afterFinalization_ignoresLateSuccessAndError() {
        UUID workId = UUID.randomUUID();
        File audioFile = new File("/tmp/post_finalize_cb_test.wav");
        String taskKey = "task_post_finalize_1";
        repository.addTask(audioFile, taskKey, workId.toString(), "gemini-2.5-flash", 1_000L);

        AtomicInteger foregroundCalls = new AtomicInteger(0);
        TranscriptionWorker worker = createWorker(workId, taskKey, audioFile, foregroundCalls);
        worker.stop(WorkInfo.STOP_REASON_CANCELLED_BY_APP);
        worker.doWork();

        TaskEntry finalizedEntry = repository.getTask(taskKey);
        assertNotNull(finalizedEntry);
        String logsAfterFinalize = finalizedEntry.taskLogs;

        AtomicReference<TranscriptionWorker.TaskOutcome> outcomeRef = new AtomicReference<>();
        TranscriptionCallback callback = worker.createTranscriptionCallback(
                taskKey,
                repository,
                new AtomicReference<>("gemini-2.5-flash"),
                outcomeRef
        );

        callback.onSuccess("Too late result");
        callback.onError("Too late error");

        assertNull("Late callbacks after finalization must not record outcomes", outcomeRef.get());
        TaskEntry entryAfterLateCallbacks = repository.getTask(taskKey);
        assertNotNull(entryAfterLateCallbacks);
        assertEquals("Late callbacks after finalization must not append taskLogs",
                logsAfterFinalize, entryAfterLateCallbacks.taskLogs);
    }

    @SuppressLint("RestrictedApi")
    @Test
    public void callback_onErrorAfterStop_recordsCancelledWithoutLoggingError() {
        UUID workId = UUID.randomUUID();
        File audioFile = new File("/tmp/late_error_test.wav");
        String taskKey = "task_late_error_1";
        repository.addTask(audioFile, taskKey, workId.toString(), "gemini-2.5-flash", 1_000L);

        AtomicInteger foregroundCalls = new AtomicInteger(0);
        TranscriptionWorker worker = createWorker(workId, taskKey, audioFile, foregroundCalls);
        AtomicReference<TranscriptionWorker.TaskOutcome> outcomeRef = new AtomicReference<>();
        TranscriptionCallback callback = worker.createTranscriptionCallback(
                taskKey,
                repository,
                new AtomicReference<>("gemini-2.5-flash"),
                outcomeRef
        );

        worker.stop(WorkInfo.STOP_REASON_CANCELLED_BY_APP);
        callback.onError("Transcription cancelled");

        TranscriptionWorker.TaskOutcome outcome = outcomeRef.get();
        assertNotNull(outcome);
        assertEquals(TaskStatus.CANCELLED, outcome.status);
        assertTrue(outcome.isError);
        assertNull(outcome.message);

        TaskEntry entry = repository.getTask(taskKey);
        assertNotNull(entry);
        assertNull("Cancelled onError must not append error log", entry.taskLogs);
    }

    @SuppressLint("RestrictedApi")
    @Test
    public void callback_whenOutcomeAlreadyClaimed_ignoresSubsequentSuccessAndErrorWithoutLogging() {
        UUID workId = UUID.randomUUID();
        File audioFile = new File("/tmp/claimed_outcome_test.wav");
        String taskKey = "task_claimed_outcome_1";
        repository.addTask(audioFile, taskKey, workId.toString(), "gemini-2.5-flash", 1_000L);

        AtomicInteger foregroundCalls = new AtomicInteger(0);
        TranscriptionWorker worker = createWorker(workId, taskKey, audioFile, foregroundCalls);
        TranscriptionWorker.TaskOutcome initialOutcome =
                new TranscriptionWorker.TaskOutcome(TaskStatus.FAILED, "Transcription timed out", true);
        AtomicReference<TranscriptionWorker.TaskOutcome> outcomeRef = new AtomicReference<>(initialOutcome);
        TranscriptionCallback callback = worker.createTranscriptionCallback(
                taskKey,
                repository,
                new AtomicReference<>("gemini-2.5-flash"),
                outcomeRef
        );

        callback.onSuccess("Late result after timeout");
        callback.onError("Late error after timeout");

        TranscriptionWorker.TaskOutcome outcome = outcomeRef.get();
        assertNotNull(outcome);
        assertEquals(TaskStatus.FAILED, outcome.status);
        assertTrue(outcome.isError);
        assertEquals("Transcription timed out", outcome.message);

        TaskEntry entry = repository.getTask(taskKey);
        assertNotNull(entry);
        assertNull("Losing terminal callbacks must not append taskLogs", entry.taskLogs);
    }

    @Test
    public void callback_whenOutcomeAlreadyClaimed_ignoresLateLogProgressAndNotifications() {
        UUID workId = UUID.randomUUID();
        File audioFile = new File("/tmp/claimed_progress_test.wav");
        String taskKey = "task_claimed_progress_1";
        repository.addTask(audioFile, taskKey, workId.toString(), "gemini-2.5-flash", 1_000L);

        AtomicInteger foregroundCalls = new AtomicInteger(0);
        TranscriptionWorker worker = createWorker(workId, taskKey, audioFile, foregroundCalls);
        TranscriptionWorker.TaskOutcome initialOutcome =
                new TranscriptionWorker.TaskOutcome(TaskStatus.FAILED, "Transcription timed out", true);
        AtomicReference<TranscriptionWorker.TaskOutcome> outcomeRef = new AtomicReference<>(initialOutcome);
        TranscriptionCallback callback = worker.createTranscriptionCallback(
                taskKey,
                repository,
                new AtomicReference<>("gemini-2.5-flash"),
                outcomeRef
        );

        NotificationManager nm = (NotificationManager) context.getSystemService(Context.NOTIFICATION_SERVICE);
        ShadowNotificationManager shadowNm = Shadows.shadowOf(nm);
        nm.cancelAll();

        callback.onLog("Late warning after timeout");
        callback.onProgress("GEMINI_STAGE:2/3|Late progress after timeout");

        assertEquals("Late progress after claimed outcome must not post notification", 0, shadowNm.size());
        TaskEntry entry = repository.getTask(taskKey);
        assertNotNull(entry);
        assertNull("Late progress after claimed outcome must not update progressMsg", entry.progressMsg);
        assertNull("Late log/progress after claimed outcome must not append taskLogs", entry.taskLogs);
    }

    @Test
    public void callback_winningTerminalCallbacks_logOnceAndIgnoreSubsequentTerminalCallbacks() {
        UUID successWorkId = UUID.randomUUID();
        File audioFile = new File("/tmp/winning_cb_test.wav");
        String successKey = "task_winning_success_1";
        repository.addTask(audioFile, successKey, successWorkId.toString(), "gemini-2.5-flash", 1_000L);

        TranscriptionWorker successWorker = createWorker(successWorkId, successKey, audioFile, new AtomicInteger(0));
        AtomicReference<TranscriptionWorker.TaskOutcome> successOutcomeRef = new AtomicReference<>();
        TranscriptionCallback successCallback = successWorker.createTranscriptionCallback(
                successKey,
                repository,
                new AtomicReference<>("gemini-2.5-flash"),
                successOutcomeRef
        );

        successCallback.onSuccess("Hello world");
        successCallback.onError("Spurious late error");

        assertNotNull(successOutcomeRef.get());
        assertEquals(TaskStatus.SUCCEEDED, successOutcomeRef.get().status);
        assertEquals("Hello world", successOutcomeRef.get().message);
        TaskEntry successEntry = repository.getTask(successKey);
        assertNotNull(successEntry);
        assertNotNull(successEntry.taskLogs);
        assertTrue(successEntry.taskLogs.contains("Transcription completed successfully."));
        assertFalse(successEntry.taskLogs.contains("Spurious late error"));

        UUID errorWorkId = UUID.randomUUID();
        String errorKey = "task_winning_error_1";
        repository.addTask(audioFile, errorKey, errorWorkId.toString(), "gemini-2.5-flash", 1_000L);

        TranscriptionWorker errorWorker = createWorker(errorWorkId, errorKey, audioFile, new AtomicInteger(0));
        AtomicReference<TranscriptionWorker.TaskOutcome> errorOutcomeRef = new AtomicReference<>();
        TranscriptionCallback errorCallback = errorWorker.createTranscriptionCallback(
                errorKey,
                repository,
                new AtomicReference<>("gemini-2.5-flash"),
                errorOutcomeRef
        );

        errorCallback.onError("Network failure");
        errorCallback.onSuccess("Spurious late success");

        assertNotNull(errorOutcomeRef.get());
        assertEquals(TaskStatus.FAILED, errorOutcomeRef.get().status);
        assertEquals("Network failure", errorOutcomeRef.get().message);
        TaskEntry errorEntry = repository.getTask(errorKey);
        assertNotNull(errorEntry);
        assertNotNull(errorEntry.taskLogs);
        assertTrue(errorEntry.taskLogs.contains("Transcription error: Network failure"));
        assertFalse(errorEntry.taskLogs.contains("Transcription completed successfully."));
    }

    @Test
    public void finalizeWork_failedOutcomes_persistFailedStatusAndErrorText() {
        File audioFile = new File("/tmp/failed_finalize_test.wav");

        UUID normalWorkId = UUID.randomUUID();
        String normalKey = "task_failed_normal_1";
        repository.addTask(audioFile, normalKey, normalWorkId.toString(), "gemini-2.5-flash", 1_000L);
        TranscriptionWorker normalWorker = createWorker(normalWorkId, normalKey, audioFile, new AtomicInteger(0));
        ListenableWorker.Result normalResult = normalWorker.finalizeWork(
                normalKey,
                100L,
                new TranscriptionWorker.TaskOutcome(TaskStatus.FAILED, "API error 500", true),
                "gemini-2.5-flash"
        );
        assertTrue(normalResult instanceof ListenableWorker.Result.Success);
        assertEquals("API error 500", normalResult.getOutputData().getString(TranscriptionWorker.KEY_ERROR));
        TaskEntry normalEntry = repository.getTask(normalKey);
        assertNotNull(normalEntry);
        assertEquals(TaskStatus.FAILED, normalEntry.status);
        assertEquals("API error 500", normalEntry.resultText);

        UUID oomWorkId = UUID.randomUUID();
        String oomKey = "task_failed_oom_1";
        repository.addTask(audioFile, oomKey, oomWorkId.toString(), "ggml-base.bin", 1_000L);
        TranscriptionWorker oomWorker = createWorker(oomWorkId, oomKey, audioFile, new AtomicInteger(0));
        ListenableWorker.Result oomResult = oomWorker.finalizeWork(
                oomKey,
                100L,
                new TranscriptionWorker.TaskOutcome(TaskStatus.FAILED, "Native OutOfMemory during alloc", true),
                "ggml-base.bin"
        );
        assertEquals(TranscriptionWorker.ERROR_OUT_OF_MEMORY, oomResult.getOutputData().getString(TranscriptionWorker.KEY_ERROR));
        TaskEntry oomEntry = repository.getTask(oomKey);
        assertNotNull(oomEntry);
        assertEquals(TaskStatus.FAILED, oomEntry.status);
        assertEquals(TranscriptionWorker.ERROR_OUT_OF_MEMORY, oomEntry.resultText);

        UUID nullMsgWorkId = UUID.randomUUID();
        String nullMsgKey = "task_failed_null_msg_1";
        repository.addTask(audioFile, nullMsgKey, nullMsgWorkId.toString(), "gemini-2.5-flash", 1_000L);
        TranscriptionWorker nullMsgWorker = createWorker(nullMsgWorkId, nullMsgKey, audioFile, new AtomicInteger(0));
        ListenableWorker.Result nullMsgResult = nullMsgWorker.finalizeWork(
                nullMsgKey,
                100L,
                new TranscriptionWorker.TaskOutcome(TaskStatus.FAILED, null, true),
                "gemini-2.5-flash"
        );
        assertEquals("Unknown error", nullMsgResult.getOutputData().getString(TranscriptionWorker.KEY_ERROR));
        TaskEntry nullMsgEntry = repository.getTask(nullMsgKey);
        assertNotNull(nullMsgEntry);
        assertEquals(TaskStatus.FAILED, nullMsgEntry.status);
        assertEquals("Unknown error", nullMsgEntry.resultText);
    }

    @Test
    public void resolveInterruptedOutcome_preservesAlreadyClaimedOutcomeAndPersistsSuccess() {
        UUID workId = UUID.randomUUID();
        File audioFile = new File("/tmp/interrupted_claimed_test.wav");
        String taskKey = "task_interrupted_claimed_1";
        repository.addTask(audioFile, taskKey, workId.toString(), "gemini-2.5-flash", 1_000L);

        TranscriptionWorker worker = createWorker(workId, taskKey, audioFile, new AtomicInteger(0));
        TranscriptionWorker.TaskOutcome winningOutcome =
                new TranscriptionWorker.TaskOutcome(TaskStatus.SUCCEEDED, "Completed transcript", false);
        AtomicReference<TranscriptionWorker.TaskOutcome> outcomeRef = new AtomicReference<>(winningOutcome);

        TranscriptionWorker.TaskOutcome resolved = worker.resolveInterruptedOutcome(outcomeRef);
        assertEquals(TaskStatus.SUCCEEDED, resolved.status);
        assertEquals("Completed transcript", resolved.message);
        assertFalse(resolved.isError);

        ListenableWorker.Result result = worker.finalizeWork(taskKey, 100L, resolved, "gemini-2.5-flash");
        assertEquals("Completed transcript", result.getOutputData().getString(TranscriptionWorker.KEY_RESULT));
        TaskEntry entry = repository.getTask(taskKey);
        assertNotNull(entry);
        assertEquals(TaskStatus.SUCCEEDED, entry.status);
        assertEquals("Completed transcript", entry.resultText);
    }

    @Test
    public void resolveInterruptedOutcome_whenUnclaimedAndNotStopped_persistsFailedInterrupted() {
        UUID workId = UUID.randomUUID();
        File audioFile = new File("/tmp/interrupted_failed_test.wav");
        String taskKey = "task_interrupted_failed_1";
        repository.addTask(audioFile, taskKey, workId.toString(), "gemini-2.5-flash", 1_000L);

        TranscriptionWorker worker = createWorker(workId, taskKey, audioFile, new AtomicInteger(0));
        AtomicReference<TranscriptionWorker.TaskOutcome> outcomeRef = new AtomicReference<>();

        TranscriptionWorker.TaskOutcome resolved = worker.resolveInterruptedOutcome(outcomeRef);
        assertNotNull(resolved);
        assertEquals(TaskStatus.FAILED, resolved.status);
        assertEquals("Interrupted", resolved.message);
        assertTrue(resolved.isError);

        ListenableWorker.Result result = worker.finalizeWork(taskKey, 100L, resolved, "gemini-2.5-flash");
        assertEquals("Interrupted", result.getOutputData().getString(TranscriptionWorker.KEY_ERROR));
        TaskEntry entry = repository.getTask(taskKey);
        assertNotNull(entry);
        assertEquals(TaskStatus.FAILED, entry.status);
        assertEquals("Interrupted", entry.resultText);
    }

    @SuppressLint("RestrictedApi")
    @Test
    public void resolveInterruptedOutcome_whenStopped_persistsCancelledWithoutKeyError() {
        UUID workId = UUID.randomUUID();
        File audioFile = new File("/tmp/interrupted_cancelled_test.wav");
        String taskKey = "task_interrupted_cancelled_1";
        repository.addTask(audioFile, taskKey, workId.toString(), "gemini-2.5-flash", 1_000L);

        TranscriptionWorker worker = createWorker(workId, taskKey, audioFile, new AtomicInteger(0));
        worker.stop(WorkInfo.STOP_REASON_CANCELLED_BY_APP);
        AtomicReference<TranscriptionWorker.TaskOutcome> outcomeRef = new AtomicReference<>();

        TranscriptionWorker.TaskOutcome resolved = worker.resolveInterruptedOutcome(outcomeRef);
        assertNotNull(resolved);
        assertEquals(TaskStatus.CANCELLED, resolved.status);
        assertNull(resolved.message);
        assertTrue(resolved.isError);

        ListenableWorker.Result result = worker.finalizeWork(taskKey, 100L, resolved, "gemini-2.5-flash");
        assertNull(result.getOutputData().getString(TranscriptionWorker.KEY_ERROR));
        TaskEntry entry = repository.getTask(taskKey);
        assertNotNull(entry);
        assertEquals(TaskStatus.CANCELLED, entry.status);
        assertNull(entry.resultText);
    }

    @SuppressLint("RestrictedApi")
    @Test
    public void resolveFallbackOutcome_handlesCancelledAndUnclaimedFailuresConsistently() {
        File audioFile = new File("/tmp/fallback_outcome_test.wav");

        UUID cancelledWorkId = UUID.randomUUID();
        String cancelledKey = "task_fallback_cancelled_1";
        repository.addTask(audioFile, cancelledKey, cancelledWorkId.toString(), "gemini-2.5-flash", 1_000L);
        TranscriptionWorker cancelledWorker = createWorker(cancelledWorkId, cancelledKey, audioFile, new AtomicInteger(0));
        cancelledWorker.stop(WorkInfo.STOP_REASON_CANCELLED_BY_APP);

        TranscriptionWorker.TaskOutcome cancelledOutcome =
                cancelledWorker.resolveFallbackOutcome(new AtomicReference<>());
        assertEquals(TaskStatus.CANCELLED, cancelledOutcome.status);
        assertNull(cancelledOutcome.message);
        assertTrue(cancelledOutcome.isError);
        ListenableWorker.Result cancelledResult =
                cancelledWorker.finalizeWork(cancelledKey, 100L, cancelledOutcome, "gemini-2.5-flash");
        assertNull(cancelledResult.getOutputData().getString(TranscriptionWorker.KEY_ERROR));
        TaskEntry cancelledEntry = repository.getTask(cancelledKey);
        assertNotNull(cancelledEntry);
        assertEquals(TaskStatus.CANCELLED, cancelledEntry.status);
        assertNull(cancelledEntry.resultText);

        UUID failedWorkId = UUID.randomUUID();
        String failedKey = "task_fallback_failed_1";
        repository.addTask(audioFile, failedKey, failedWorkId.toString(), "gemini-2.5-flash", 1_000L);
        TranscriptionWorker failedWorker = createWorker(failedWorkId, failedKey, audioFile, new AtomicInteger(0));

        TranscriptionWorker.TaskOutcome failedOutcome =
                failedWorker.resolveFallbackOutcome(new AtomicReference<>());
        assertEquals(TaskStatus.FAILED, failedOutcome.status);
        assertEquals("Unknown error", failedOutcome.message);
        assertTrue(failedOutcome.isError);
        ListenableWorker.Result failedResult =
                failedWorker.finalizeWork(failedKey, 100L, failedOutcome, "gemini-2.5-flash");
        assertEquals("Unknown error", failedResult.getOutputData().getString(TranscriptionWorker.KEY_ERROR));
        TaskEntry failedEntry = repository.getTask(failedKey);
        assertNotNull(failedEntry);
        assertEquals(TaskStatus.FAILED, failedEntry.status);
        assertEquals("Unknown error", failedEntry.resultText);
    }

    @SuppressLint("RestrictedApi")
    @Test
    public void recordTimeoutOutcome_logsOnlyWhenClaimingActiveUnfinalizedOutcome() {
        File audioFile = new File("/tmp/timeout_log_test.wav");

        // 1. Active worker claiming outcome logs timeout to taskLogs
        UUID activeWorkId = UUID.randomUUID();
        String activeKey = "task_timeout_active_1";
        repository.addTask(audioFile, activeKey, activeWorkId.toString(), "gemini-2.5-flash", 1_000L);
        TranscriptionWorker activeWorker = createWorker(activeWorkId, activeKey, audioFile, new AtomicInteger(0));
        AtomicReference<TranscriptionWorker.TaskOutcome> activeOutcomeRef = new AtomicReference<>();

        activeWorker.recordTimeoutOutcome(activeKey, 5, activeOutcomeRef);

        assertNotNull(activeOutcomeRef.get());
        assertEquals(TaskStatus.FAILED, activeOutcomeRef.get().status);
        assertEquals("Transcription timed out", activeOutcomeRef.get().message);
        TaskEntry activeEntry = repository.getTask(activeKey);
        assertNotNull(activeEntry);
        assertNotNull(activeEntry.taskLogs);
        assertTrue(activeEntry.taskLogs.contains("Worker timed out after 5 minutes"));

        // 2. Already-claimed outcome does not append duplicate timeout log
        UUID claimedWorkId = UUID.randomUUID();
        String claimedKey = "task_timeout_claimed_1";
        repository.addTask(audioFile, claimedKey, claimedWorkId.toString(), "gemini-2.5-flash", 1_000L);
        TranscriptionWorker claimedWorker = createWorker(claimedWorkId, claimedKey, audioFile, new AtomicInteger(0));
        AtomicReference<TranscriptionWorker.TaskOutcome> claimedOutcomeRef = new AtomicReference<>(
                new TranscriptionWorker.TaskOutcome(TaskStatus.SUCCEEDED, "Done", false));

        claimedWorker.recordTimeoutOutcome(claimedKey, 5, claimedOutcomeRef);

        TaskEntry claimedEntry = repository.getTask(claimedKey);
        assertNotNull(claimedEntry);
        assertNull("Losing timeout must not append taskLogs", claimedEntry.taskLogs);

        // 3. Stopped/cancelled worker records CANCELLED with null message and does not log timeout error
        UUID cancelledWorkId = UUID.randomUUID();
        String cancelledKey = "task_timeout_cancelled_1";
        repository.addTask(audioFile, cancelledKey, cancelledWorkId.toString(), "gemini-2.5-flash", 1_000L);
        TranscriptionWorker cancelledWorker = createWorker(cancelledWorkId, cancelledKey, audioFile, new AtomicInteger(0));
        cancelledWorker.stop(WorkInfo.STOP_REASON_CANCELLED_BY_APP);
        AtomicReference<TranscriptionWorker.TaskOutcome> cancelledOutcomeRef = new AtomicReference<>();

        cancelledWorker.recordTimeoutOutcome(cancelledKey, 5, cancelledOutcomeRef);

        assertNotNull(cancelledOutcomeRef.get());
        assertEquals(TaskStatus.CANCELLED, cancelledOutcomeRef.get().status);
        assertNull(cancelledOutcomeRef.get().message);
        TaskEntry cancelledEntry = repository.getTask(cancelledKey);
        assertNotNull(cancelledEntry);
        assertNull("Cancelled worker must not append timeout log", cancelledEntry.taskLogs);

        // 4. Finalized worker ignores late timeout outcome
        UUID finalizedWorkId = UUID.randomUUID();
        String finalizedKey = "task_timeout_finalized_1";
        repository.addTask(audioFile, finalizedKey, finalizedWorkId.toString(), "gemini-2.5-flash", 1_000L);
        TranscriptionWorker finalizedWorker = createWorker(finalizedWorkId, finalizedKey, audioFile, new AtomicInteger(0));
        finalizedWorker.finalizeWork(
                finalizedKey,
                100L,
                new TranscriptionWorker.TaskOutcome(TaskStatus.SUCCEEDED, "Done", false),
                "gemini-2.5-flash");
        AtomicReference<TranscriptionWorker.TaskOutcome> finalizedOutcomeRef = new AtomicReference<>();

        finalizedWorker.recordTimeoutOutcome(finalizedKey, 5, finalizedOutcomeRef);

        assertNull("Finalized worker must not record timeout outcome", finalizedOutcomeRef.get());
    }

    @SuppressLint("RestrictedApi")
    @Test
    public void recordUnexpectedErrorOutcome_handlesNullMessageAndMapsOutOfMemoryError() {
        File audioFile = new File("/tmp/unexpected_error_test.wav");

        // 1. Message-less NullPointerException logs class name instead of "null"
        UUID npeWorkId = UUID.randomUUID();
        String npeKey = "task_unexpected_npe_1";
        repository.addTask(audioFile, npeKey, npeWorkId.toString(), "gemini-2.5-flash", 1_000L);
        TranscriptionWorker npeWorker = createWorker(npeWorkId, npeKey, audioFile, new AtomicInteger(0));
        AtomicReference<TranscriptionWorker.TaskOutcome> npeOutcomeRef = new AtomicReference<>();

        npeWorker.recordUnexpectedErrorOutcome(npeKey, new NullPointerException(), npeOutcomeRef);

        assertNotNull(npeOutcomeRef.get());
        assertEquals("Error: NullPointerException", npeOutcomeRef.get().message);
        TaskEntry npeEntry = repository.getTask(npeKey);
        assertNotNull(npeEntry);
        assertNotNull(npeEntry.taskLogs);
        assertTrue(npeEntry.taskLogs.contains("Unexpected worker error: NullPointerException"));
        assertFalse(npeEntry.taskLogs.contains("Unexpected worker error: null"));

        // 2. Message-less OutOfMemoryError preserves class name and maps to ERROR_OUT_OF_MEMORY in finalizeWork
        UUID oomWorkId = UUID.randomUUID();
        String oomKey = "task_unexpected_oom_1";
        repository.addTask(audioFile, oomKey, oomWorkId.toString(), "gemini-2.5-flash", 1_000L);
        TranscriptionWorker oomWorker = createWorker(oomWorkId, oomKey, audioFile, new AtomicInteger(0));
        AtomicReference<TranscriptionWorker.TaskOutcome> oomOutcomeRef = new AtomicReference<>();

        oomWorker.recordUnexpectedErrorOutcome(oomKey, new OutOfMemoryError(), oomOutcomeRef);

        assertNotNull(oomOutcomeRef.get());
        assertEquals("Error: OutOfMemoryError", oomOutcomeRef.get().message);
        ListenableWorker.Result oomResult =
                oomWorker.finalizeWork(oomKey, 100L, oomOutcomeRef.get(), "gemini-2.5-flash");
        assertEquals(TranscriptionWorker.ERROR_OUT_OF_MEMORY,
                oomResult.getOutputData().getString(TranscriptionWorker.KEY_ERROR));
        TaskEntry oomEntry = repository.getTask(oomKey);
        assertNotNull(oomEntry);
        assertEquals(TranscriptionWorker.ERROR_OUT_OF_MEMORY, oomEntry.resultText);
        assertNotNull(oomEntry.taskLogs);
        assertTrue(oomEntry.taskLogs.contains("Unexpected worker error: OutOfMemoryError"));

        // 3. OutOfMemoryError with non-null message without "OutOfMemory"/"alloc" preserves class name and maps to OOM
        UUID heapOomWorkId = UUID.randomUUID();
        String heapOomKey = "task_unexpected_heap_oom_1";
        repository.addTask(audioFile, heapOomKey, heapOomWorkId.toString(), "gemini-2.5-flash", 1_000L);
        TranscriptionWorker heapOomWorker = createWorker(heapOomWorkId, heapOomKey, audioFile, new AtomicInteger(0));
        AtomicReference<TranscriptionWorker.TaskOutcome> heapOomOutcomeRef = new AtomicReference<>();

        heapOomWorker.recordUnexpectedErrorOutcome(
                heapOomKey, new OutOfMemoryError("Java heap space"), heapOomOutcomeRef);

        assertNotNull(heapOomOutcomeRef.get());
        assertEquals("Error: OutOfMemoryError: Java heap space", heapOomOutcomeRef.get().message);
        ListenableWorker.Result heapOomResult =
                heapOomWorker.finalizeWork(heapOomKey, 100L, heapOomOutcomeRef.get(), "gemini-2.5-flash");
        assertEquals(TranscriptionWorker.ERROR_OUT_OF_MEMORY,
                heapOomResult.getOutputData().getString(TranscriptionWorker.KEY_ERROR));
        TaskEntry heapOomEntry = repository.getTask(heapOomKey);
        assertNotNull(heapOomEntry);
        assertEquals(TranscriptionWorker.ERROR_OUT_OF_MEMORY, heapOomEntry.resultText);

        // 4. Stopped/cancelled worker records CANCELLED with null message and does not log error
        UUID cancelledWorkId = UUID.randomUUID();
        String cancelledKey = "task_unexpected_cancelled_1";
        repository.addTask(audioFile, cancelledKey, cancelledWorkId.toString(), "gemini-2.5-flash", 1_000L);
        TranscriptionWorker cancelledWorker = createWorker(cancelledWorkId, cancelledKey, audioFile, new AtomicInteger(0));
        cancelledWorker.stop(WorkInfo.STOP_REASON_CANCELLED_BY_APP);
        AtomicReference<TranscriptionWorker.TaskOutcome> cancelledOutcomeRef = new AtomicReference<>();

        cancelledWorker.recordUnexpectedErrorOutcome(
                cancelledKey, new IllegalStateException("Late failure"), cancelledOutcomeRef);

        assertNotNull(cancelledOutcomeRef.get());
        assertEquals(TaskStatus.CANCELLED, cancelledOutcomeRef.get().status);
        assertNull(cancelledOutcomeRef.get().message);
        TaskEntry cancelledEntry = repository.getTask(cancelledKey);
        assertNotNull(cancelledEntry);
        assertNull("Cancelled worker must not append unexpected error log", cancelledEntry.taskLogs);

        // 5. Finalized worker ignores late unexpected error outcome
        AtomicReference<TranscriptionWorker.TaskOutcome> finalizedOutcomeRef = new AtomicReference<>();
        heapOomWorker.recordUnexpectedErrorOutcome(
                heapOomKey, new IllegalStateException("Too late"), finalizedOutcomeRef);
        assertNull("Finalized worker must not record unexpected error outcome", finalizedOutcomeRef.get());

        // 6. handleUnexpectedError after finalizeWork with null outcomeRef returns success without NPE or overwriting persisted result
        ListenableWorker.Result postFinalizedResult = heapOomWorker.handleUnexpectedError(
                heapOomKey,
                100L,
                new OutOfMemoryError("Post-finalization error"),
                new AtomicReference<>(),
                "gemini-2.5-flash");
        assertEquals(ListenableWorker.Result.success(), postFinalizedResult);
        TaskEntry postFinalizedEntry = repository.getTask(heapOomKey);
        assertNotNull(postFinalizedEntry);
        assertEquals(TranscriptionWorker.ERROR_OUT_OF_MEMORY, postFinalizedEntry.resultText);
    }

    @SuppressLint("RestrictedApi")
    @Test
    public void handleUnexpectedError_unfinalizedWorkerPersistsFailureAndCancellationAsSuccessResult() {
        File audioFile = new File("/tmp/unexpected_handler_test.wav");

        UUID failedWorkId = UUID.randomUUID();
        String failedKey = "task_unexpected_handler_failed_1";
        repository.addTask(audioFile, failedKey, failedWorkId.toString(), "gemini-2.5-flash", 1_000L);
        TranscriptionWorker failedWorker = createWorker(failedWorkId, failedKey, audioFile, new AtomicInteger(0));
        ListenableWorker.Result failedResult = failedWorker.handleUnexpectedError(
                failedKey,
                100L,
                new IllegalStateException("Unexpected crash"),
                new AtomicReference<>(),
                "gemini-2.5-flash");
        assertTrue(failedResult instanceof ListenableWorker.Result.Success);
        assertEquals("Error: Unexpected crash", failedResult.getOutputData().getString(TranscriptionWorker.KEY_ERROR));
        TaskEntry failedEntry = repository.getTask(failedKey);
        assertNotNull(failedEntry);
        assertEquals(TaskStatus.FAILED, failedEntry.status);
        assertEquals("Error: Unexpected crash", failedEntry.resultText);

        UUID cancelledWorkId = UUID.randomUUID();
        String cancelledKey = "task_unexpected_handler_cancelled_1";
        repository.addTask(audioFile, cancelledKey, cancelledWorkId.toString(), "gemini-2.5-flash", 1_000L);
        TranscriptionWorker cancelledWorker = createWorker(cancelledWorkId, cancelledKey, audioFile, new AtomicInteger(0));
        cancelledWorker.stop(WorkInfo.STOP_REASON_CANCELLED_BY_APP);
        ListenableWorker.Result cancelledResult = cancelledWorker.handleUnexpectedError(
                cancelledKey,
                100L,
                new IllegalStateException("Cancelled crash"),
                new AtomicReference<>(),
                "gemini-2.5-flash");
        assertTrue(cancelledResult instanceof ListenableWorker.Result.Success);
        assertNull(cancelledResult.getOutputData().getString(TranscriptionWorker.KEY_ERROR));
        TaskEntry cancelledEntry = repository.getTask(cancelledKey);
        assertNotNull(cancelledEntry);
        assertEquals(TaskStatus.CANCELLED, cancelledEntry.status);
        assertNull(cancelledEntry.resultText);
    }

    @SuppressLint("RestrictedApi")
    @Test
    public void finalizeWork_andHandleUnexpectedError_doNotOverwritePersistedSuccess() {
        File audioFile = new File("/tmp/race_condition_test.wav");
        UUID workId = UUID.randomUUID();
        String taskKey = "task_race_condition_1";
        repository.addTask(audioFile, taskKey, workId.toString(), "gemini-2.5-flash", 1_000L);

        TranscriptionWorker worker = createWorker(workId, taskKey, audioFile, new AtomicInteger(0));
        TranscriptionWorker.TaskOutcome successOutcome =
                new TranscriptionWorker.TaskOutcome(TaskStatus.SUCCEEDED, "Transcribed text", false);

        worker.finalizeWork(taskKey, 100L, successOutcome, "gemini-2.5-flash");

        ListenableWorker.Result postFinalizeResult = worker.handleUnexpectedError(
                taskKey,
                100L,
                new RuntimeException("Late exception during worker teardown"),
                new AtomicReference<>(),
                "gemini-2.5-flash");

        assertEquals(ListenableWorker.Result.success(), postFinalizeResult);
        TaskEntry entry = repository.getTask(taskKey);
        assertNotNull(entry);
        assertEquals(TaskStatus.SUCCEEDED, entry.status);
        assertEquals("Transcribed text", entry.resultText);
    }

    @SuppressLint("RestrictedApi")
    @Test
    public void finalizeWork_whenStoppedWithFailedAllocOutcome_persistsCancelledAndOmitsKeyError() {
        File audioFile = new File("/tmp/cancelled_alloc_test.wav");
        UUID workId = UUID.randomUUID();
        String taskKey = "task_cancelled_alloc_1";
        repository.addTask(audioFile, taskKey, workId.toString(), "gemini-2.5-flash", 1_000L);

        TranscriptionWorker worker = createWorker(workId, taskKey, audioFile, new AtomicInteger(0));
        worker.stop(WorkInfo.STOP_REASON_CANCELLED_BY_APP);

        ListenableWorker.Result result = worker.finalizeWork(
                taskKey,
                100L,
                new TranscriptionWorker.TaskOutcome(TaskStatus.FAILED, "Failed to alloc buffer", true),
                "gemini-2.5-flash");

        assertTrue(result instanceof ListenableWorker.Result.Success);
        assertNull("Cancelled outcome must omit KEY_ERROR from WorkManager output",
                result.getOutputData().getString(TranscriptionWorker.KEY_ERROR));
        TaskEntry entry = repository.getTask(taskKey);
        assertNotNull(entry);
        assertEquals(TaskStatus.CANCELLED, entry.status);
        assertNull(entry.resultText);
    }

    @Test
    public void callback_fallbackModelSelectedPayload_updatesActualModelWithoutAttemptSuffix() {
        File audioFile = new File("/tmp/fallback_model_selected_test.wav");
        UUID workId = UUID.randomUUID();
        String taskKey = "task_fallback_model_selected_1";
        repository.addTask(audioFile, taskKey, workId.toString(), "auto", 1_000L);

        TranscriptionWorker worker = createWorker(workId, taskKey, audioFile, new AtomicInteger(0));
        AtomicReference<String> actualModel = new AtomicReference<>();
        TranscriptionCallback callback = worker.createTranscriptionCallback(
                taskKey,
                repository,
                actualModel,
                new AtomicReference<>()
        );

        callback.onProgress("MODEL_SELECTED:gemini-2.5-flash-lite|2/4");

        assertEquals("gemini-2.5-flash-lite", actualModel.get());
        TaskEntry entry = repository.getTask(taskKey);
        assertNotNull(entry);
        assertEquals("gemini-2.5-flash-lite", entry.modelName);
        assertEquals(
                context.getString(R.string.model_subtitle, "Gemini 2.5 Flash Lite"),
                TranscriptionWorker.formatNotificationText(
                        context,
                        "MODEL_SELECTED:gemini-2.5-flash-lite|2/4",
                        "MODEL_SELECTED:gemini-2.5-flash-lite",
                        "gemini-2.5-flash-lite"));
    }
}
