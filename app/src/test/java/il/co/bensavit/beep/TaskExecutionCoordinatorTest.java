package il.co.bensavit.beep;

import android.content.Context;
import android.content.ContextWrapper;
import android.content.SharedPreferences;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.arch.core.executor.ArchTaskExecutor;
import androidx.arch.core.executor.TaskExecutor;
import androidx.lifecycle.Observer;
import androidx.work.OneTimeWorkRequest;
import androidx.work.WorkInfo;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.io.File;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;

import il.co.bensavit.beep.data.TaskEntry;
import il.co.bensavit.beep.data.TaskRepository;
import il.co.bensavit.beep.data.TaskStatus;
import il.co.bensavit.beep.services.TranscriptionWorker;
import il.co.bensavit.beep.ui.adapter.TaskProgress;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

public class TaskExecutionCoordinatorTest {

    private TaskRepository repository;
    private FakeTaskRunnerFactory runnerFactory;
    private RecordingCompletionCallback completionCallback;
    private TaskExecutionCoordinator coordinator;

    private static final class FakeTaskRunner implements TaskExecutionCoordinator.TaskRunner {
        final String taskKey;
        final List<String> enqueuedWorkIds = new ArrayList<>();
        final List<String> observedWorkIds = new ArrayList<>();
        int initCount = 0;
        int cancelCount = 0;
        int disposeCount = 0;
        TaskStateListener lastListener;

        FakeTaskRunner(String taskKey) {
            this.taskKey = taskKey;
        }

        @Override
        public void initTask(@NonNull String taskKey, @Nullable TaskStateListener taskStateListener) {
            initCount++;
            lastListener = taskStateListener;
        }

        @Override
        public void enqueueAndObserveWork(@NonNull OneTimeWorkRequest workRequest) {
            enqueuedWorkIds.add(workRequest.getId().toString());
        }

        @Override
        public void observeExistingWork(@Nullable String workIdStr) {
            observedWorkIds.add(workIdStr);
        }

        @Override
        public void cancelWithoutPersisting() {
            cancelCount++;
        }

        @Override
        public void dispose() {
            disposeCount++;
        }
    }

    private static final class FakeTaskRunnerFactory implements TaskExecutionCoordinator.TaskRunnerFactory {
        final Map<String, FakeTaskRunner> runners = new HashMap<>();
        int createCount = 0;
        int clearAllCount = 0;

        @NonNull
        @Override
        public TaskExecutionCoordinator.TaskRunner create(@NonNull String taskKey) {
            createCount++;
            FakeTaskRunner runner = new FakeTaskRunner(taskKey);
            runners.put(taskKey, runner);
            return runner;
        }

        @Override
        public void clearAll() {
            clearAllCount++;
        }
    }

    private static final class RecordingCompletionCallback implements TaskExecutionCoordinator.CompletionCallback {
        final List<String> succeededResults = new ArrayList<>();
        final AtomicInteger oomCount = new AtomicInteger(0);

        @Override
        public void onTaskSucceeded(@NonNull String resultText) {
            succeededResults.add(resultText);
        }

        @Override
        public void onTaskOutOfMemory() {
            oomCount.incrementAndGet();
        }
    }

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

        repository = TaskRepository.getInstance(createTestContext());
        repository.clearAllTasks();
        runnerFactory = new FakeTaskRunnerFactory();
        completionCallback = new RecordingCompletionCallback();
        coordinator = new TaskExecutionCoordinator(repository, completionCallback, runnerFactory);
    }

    @After
    public void tearDown() {
        coordinator.dispose();
        repository.clearAllTasks();
        ArchTaskExecutor.getInstance().setDelegate(null);
    }

    @Test
    public void startTask_andResendTask_doNotPrematurelyObserveWorkDuringReentrantReconcile() {
        Observer<List<TaskEntry>> reentrantObserver = tasks -> coordinator.reconcileRunningTasks(tasks);
        repository.getTasksLiveData().observeForever(reentrantObserver);
        try {
            File file = new File("/storage/reentrant.wav");
            String taskKey = coordinator.startTask(file, "en", false, "ggml-base.bin");
            assertNotNull(taskKey);

            TaskEntry added = repository.getTask(taskKey);
            assertNotNull(added);
            assertNotNull(added.workId);

            FakeTaskRunner runner = runnerFactory.runners.get(taskKey);
            assertNotNull(runner);
            assertTrue("Reentrant reconcile must not call observeExistingWork during startTask",
                    runner.observedWorkIds.isEmpty());
            assertEquals(Collections.singletonList(added.workId), runner.enqueuedWorkIds);
            assertEquals("startTask must not cancel the newly created work", 0, runner.cancelCount);
            Map<String, TaskProgress> progressMap = coordinator.taskProgressMap.getValue();
            assertNotNull(progressMap);
            assertNotNull(progressMap.get(taskKey));

            // Resend the same task while re-entrant observer is still active
            coordinator.resendTask(taskKey, file, "en", "gemini-2.5-flash", true);

            TaskEntry resent = repository.getTask(taskKey);
            assertNotNull(resent);
            assertNotNull(resent.workId);
            assertEquals("gemini-2.5-flash", resent.modelName);
            assertTrue("Reentrant reconcile must not call observeExistingWork during resendTask",
                    runner.observedWorkIds.isEmpty());
            assertEquals(1, runner.cancelCount);
            assertEquals(2, runner.enqueuedWorkIds.size());
            assertEquals(resent.workId, runner.enqueuedWorkIds.get(1));
        } finally {
            repository.getTasksLiveData().removeObserver(reentrantObserver);
        }
    }

    @Test
    public void resendTask_abortsWithoutEnqueuingWhenTaskWasDeleted() {
        File file = new File("/storage/deleted.wav");
        coordinator.resendTask("missing_task_key", file, "auto", "gemini-2.5-flash", true);

        assertEquals("Deleted task resend must not create or enqueue a runner", 0, runnerFactory.createCount);
        Map<String, TaskProgress> progressMap = coordinator.taskProgressMap.getValue();
        assertNotNull(progressMap);
        assertTrue(progressMap.isEmpty());
    }

    @Test
    public void onTaskFinished_suppressesCallbacksForDeletedTask() {
        coordinator.onTaskFinished(
                "removed_task", WorkInfo.State.SUCCEEDED, "Orphaned text", null, "gemini-2.5-flash", 1000L
        );
        coordinator.onTaskFinished(
                "removed_oom_task", WorkInfo.State.FAILED, null, TranscriptionWorker.ERROR_OUT_OF_MEMORY, "ggml-base.bin", 1000L
        );

        assertTrue(completionCallback.succeededResults.isEmpty());
        assertEquals(0, completionCallback.oomCount.get());
    }

    @Test
    public void onTaskFinished_deduplicatesCallbacksAndResetsOnResend() {
        File file = new File("/storage/complete.wav");
        String taskKey = coordinator.startTask(file, "auto", true, "gemini-2.5-flash");
        assertNotNull(taskKey);

        repository.updateTaskResult(taskKey, TaskStatus.SUCCEEDED, "First transcript", "gemini-2.5-flash", 1200L);
        coordinator.reconcileRunningTasks(repository.getTasksSnapshot());
        coordinator.reconcileRunningTasks(repository.getTasksSnapshot());

        assertEquals(Collections.singletonList("First transcript"), completionCallback.succeededResults);
        assertNull("Progress must be cleared once finished", coordinator.taskProgressMap.getValue().get(taskKey));
        assertEquals(TaskStatus.SUCCEEDED, repository.getTask(taskKey).status);

        // Resend resets one-shot deduplication so next completion notifies again
        coordinator.resendTask(taskKey, file, "auto", "gemini-2.5-flash", true);
        repository.updateTaskResult(taskKey, TaskStatus.SUCCEEDED, "Second transcript", "gemini-2.5-flash", 800L);
        coordinator.reconcileRunningTasks(repository.getTasksSnapshot());
        assertEquals(2, completionCallback.succeededResults.size());
        assertEquals("Second transcript", completionCallback.succeededResults.get(1));

        // OOM failure fires onTaskOutOfMemory
        coordinator.resendTask(taskKey, file, "auto", "ggml-large.bin", false);
        repository.updateTaskResult(taskKey, TaskStatus.FAILED, TranscriptionWorker.ERROR_OUT_OF_MEMORY, "ggml-large.bin", 500L);
        coordinator.reconcileRunningTasks(repository.getTasksSnapshot());
        assertEquals(1, completionCallback.oomCount.get());
        assertEquals(TaskStatus.FAILED, repository.getTask(taskKey).status);
    }

    @Test
    public void reconcileRunningTasks_coldStart_doesNotTriggerCompletionCallbacksForHistoricalTasks() {
        File file1 = new File("/storage/history_succeeded.wav");
        File file2 = new File("/storage/history_failed.wav");
        repository.addTask(file1, "key_succeeded", "work-id-1", "ggml-base.bin", 1000L);
        repository.updateTaskResult("key_succeeded", TaskStatus.SUCCEEDED, "Historical transcript", "ggml-base.bin", 2000L);

        repository.addTask(file2, "key_oom", "work-id-2", "ggml-base.bin", 1000L);
        repository.updateTaskResult("key_oom", TaskStatus.FAILED, TranscriptionWorker.ERROR_OUT_OF_MEMORY, "ggml-base.bin", 500L);

        TaskExecutionCoordinator freshCoordinator = new TaskExecutionCoordinator(repository, completionCallback, runnerFactory);
        freshCoordinator.reconcileRunningTasks(repository.getTasksSnapshot());

        assertTrue("Cold-start reconciliation MUST NOT trigger onTaskSucceeded for historical tasks",
                completionCallback.succeededResults.isEmpty());
        assertEquals("Cold-start reconciliation MUST NOT trigger onTaskOutOfMemory for historical tasks",
                0, completionCallback.oomCount.get());
    }

    @Test
    public void reconcileRunningTasks_updatesProgressAndPrunesStaleProgress() {
        File file = new File("/storage/reattach.wav");
        repository.addTask(file, "key_persisted", "persisted-work-id", "ggml-base.bin", 1000L);
        coordinator.onTaskProgress("stale_finished_key", "50%", null);
        assertNotNull(coordinator.taskProgressMap.getValue().get("stale_finished_key"));

        coordinator.reconcileRunningTasks(repository.getTasksSnapshot());

        assertNull("Stale progress for non-running task must be pruned",
                coordinator.taskProgressMap.getValue().get("stale_finished_key"));
    }

    @Test
    public void onTaskProgress_removeTask_andClearAllTasks_manageRunnersAndProgress() {
        File file1 = new File("/storage/one.wav");
        File file2 = new File("/storage/two.wav");
        String key1 = coordinator.startTask(file1, "auto", false, "ggml-base.bin");
        String key2 = coordinator.startTask(file2, "auto", false, "ggml-base.bin");
        assertNotNull(key1);
        assertNotNull(key2);

        FakeTaskRunner runner1 = runnerFactory.runners.get(key1);
        FakeTaskRunner runner2 = runnerFactory.runners.get(key2);
        assertNotNull(runner1);
        assertNotNull(runner2);

        coordinator.onTaskProgress(key1, "42%", null);
        Map<String, TaskProgress> progressMap = coordinator.taskProgressMap.getValue();
        assertNotNull(progressMap);
        TaskProgress progress = progressMap.get(key1);
        assertNotNull(progress);
        assertEquals(42, progress.percent);

        coordinator.removeTask(key1);
        assertEquals(1, runner1.disposeCount);
        Map<String, TaskProgress> afterRemove = coordinator.taskProgressMap.getValue();
        assertNotNull(afterRemove);
        assertNull(afterRemove.get(key1));
        assertNull(repository.getTask(key1));

        coordinator.clearAllTasks();
        assertEquals(1, runner2.disposeCount);
        assertEquals(1, runnerFactory.clearAllCount);
        Map<String, TaskProgress> afterClear = coordinator.taskProgressMap.getValue();
        assertNotNull(afterClear);
        assertTrue(afterClear.isEmpty());
        assertTrue(repository.getTasksSnapshot().isEmpty());
    }

    @Test
    public void postDispose_ignoresAllLifecycleAndCallbackInvocations() {
        File file = new File("/storage/after_dispose.wav");
        repository.addTask(file, "key_existing", "work-existing", "ggml-base.bin", 1000L);

        coordinator.dispose();
        int createsAfterDispose = runnerFactory.createCount;

        assertNull("startTask after dispose must return null",
                coordinator.startTask(file, "auto", false, "ggml-base.bin"));
        coordinator.resendTask("key_existing", file, "auto", "gemini-2.5-flash", true);
        coordinator.reconcileRunningTasks(repository.getTasksSnapshot());
        coordinator.onTaskProgress("key_existing", "75%", null);
        coordinator.onTaskFinished("key_existing", WorkInfo.State.SUCCEEDED, "Late result", null, "ggml-base.bin", 400L);

        assertEquals("No runners may be created after dispose", createsAfterDispose, runnerFactory.createCount);
        assertTrue("No completion callbacks may fire after dispose", completionCallback.succeededResults.isEmpty());
        assertEquals(0, completionCallback.oomCount.get());
        assertEquals("Existing persisted task should remain untouched by post-dispose onTaskFinished",
                TaskStatus.RUNNING, repository.getTask("key_existing").status);
    }

    @Test
    public void startTask_seriesOfOfflineTasks_createsSeparateRunnersAndEnqueuesWork() {
        for (int i = 1; i <= 3; i++) {
            File file = new File("test_offline_" + i + ".wav");
            String taskKey = coordinator.startTask(file, "en", false, "ggml-base.bin");
            assertNotNull("Task key should be returned for offline task " + i, taskKey);

            FakeTaskRunner runner = runnerFactory.runners.get(taskKey);
            assertNotNull("Runner should be created for task " + i, runner);
            assertEquals("Enqueue work count should be 1", 1, runner.enqueuedWorkIds.size());
            assertEquals("Task status in repository should be RUNNING", TaskStatus.RUNNING, repository.getTask(taskKey).status);
        }
        assertEquals("3 runners should be created for 3 offline tasks", 3, runnerFactory.createCount);
    }

    @Test
    public void startTask_seriesOfOnlineTasks_createsSeparateRunnersAndEnqueuesWork() {
        for (int i = 1; i <= 3; i++) {
            File file = new File("test_online_" + i + ".mp3");
            String taskKey = coordinator.startTask(file, "auto", true, "gemini-2.5-flash");
            assertNotNull("Task key should be returned for online task " + i, taskKey);

            FakeTaskRunner runner = runnerFactory.runners.get(taskKey);
            assertNotNull("Runner should be created for online task " + i, runner);
            assertEquals("Enqueue work count should be 1", 1, runner.enqueuedWorkIds.size());
            assertEquals("Task status in repository should be RUNNING", TaskStatus.RUNNING, repository.getTask(taskKey).status);
        }
        assertEquals("3 runners should be created for 3 online tasks", 3, runnerFactory.createCount);
    }

    @Test
    public void startTask_mixedOnlineOfflineSeries_handlesEngineSwitches() {
        File file1 = new File("offline_sample.wav");
        String key1 = coordinator.startTask(file1, "he", false, "ggml-small.bin");
        assertNotNull(key1);

        File file2 = new File("online_sample.mp3");
        String key2 = coordinator.startTask(file2, "auto", true, "gemini-2.5-flash");
        assertNotNull(key2);

        File file3 = new File("offline_sample_2.wav");
        String key3 = coordinator.startTask(file3, "en", false, "ggml-base.bin");
        assertNotNull(key3);

        assertEquals(3, runnerFactory.createCount);
        assertEquals(TaskStatus.RUNNING, repository.getTask(key1).status);
        assertEquals(TaskStatus.RUNNING, repository.getTask(key2).status);
        assertEquals(TaskStatus.RUNNING, repository.getTask(key3).status);
    }

    @Test
    public void startTask_recordingTaskSubmission_enqueuesValidTask() {
        File recordedWav = new File("recorded_audio_123456789.wav");
        String taskKey = coordinator.startTask(recordedWav, "auto", false, "ggml-base.bin");
        assertNotNull("Recorded audio task should return a valid key", taskKey);

        FakeTaskRunner runner = runnerFactory.runners.get(taskKey);
        assertNotNull("Runner should be initialized for recorded audio task", runner);
        assertEquals(1, runner.enqueuedWorkIds.size());
        assertEquals("recorded_audio_123456789.wav", repository.getTask(taskKey).file.getName());
    }

    @Test
    public void resendTask_cancelsExistingAndEnqueuesFreshWork() {
        File file = new File("resend_test.wav");
        String taskKey = coordinator.startTask(file, "en", false, "ggml-base.bin");
        assertNotNull(taskKey);

        FakeTaskRunner runner = runnerFactory.runners.get(taskKey);
        assertNotNull(runner);
        int initialCancelCount = runner.cancelCount;

        coordinator.resendTask(taskKey, file, "he", "gemini-2.5-flash", true);

        assertEquals("cancelWithoutPersisting should be called on resend", initialCancelCount + 1, runner.cancelCount);
        assertEquals("New work request should be enqueued", 2, runner.enqueuedWorkIds.size());
        assertEquals(TaskStatus.RUNNING, repository.getTask(taskKey).status);
    }

    @Test
    public void onTaskFinished_failedTask_doesNotBlockSubsequentTasks() {
        File file1 = new File("failing_task.wav");
        String key1 = coordinator.startTask(file1, "en", false, "ggml-base.bin");
        assertNotNull(key1);

        File file2 = new File("subsequent_task.wav");
        String key2 = coordinator.startTask(file2, "en", false, "ggml-base.bin");
        assertNotNull(key2);

        // Fail Task 1
        repository.updateTaskResult(key1, TaskStatus.FAILED, "Native OOM Error", "ggml-base.bin", 500L);
        coordinator.reconcileRunningTasks(repository.getTasksSnapshot());
        assertEquals(TaskStatus.FAILED, repository.getTask(key1).status);

        // Task 2 completes successfully
        repository.updateTaskResult(key2, TaskStatus.SUCCEEDED, "Success Result", "ggml-base.bin", 300L);
        coordinator.reconcileRunningTasks(repository.getTasksSnapshot());
        assertEquals(TaskStatus.SUCCEEDED, repository.getTask(key2).status);
        assertTrue("Success callback should record result for Task 2", completionCallback.succeededResults.contains("Success Result"));
    }

    @Test
    public void createPendingModelTask_addsPendingModelTaskToRepository() {
        File file = new File("pending_audio.wav");
        String taskKey = coordinator.createPendingModelTask(file);

        assertNotNull("taskKey should not be null", taskKey);
        TaskEntry entry = repository.getTask(taskKey);
        assertNotNull("Task entry should exist in repository", entry);
        assertEquals("Task status should be MODEL_MISSING", TaskStatus.MODEL_MISSING, entry.status);
    }

    @Test
    public void startPendingModelTask_transitionsStatusToRunningAndEnqueuesWork() {
        File file = new File("pending_audio.wav");
        String taskKey = coordinator.createPendingModelTask(file);
        assertNotNull(taskKey);

        coordinator.startPendingModelTask(taskKey, file, "auto", false, "ggml-base.bin");

        TaskEntry entry = repository.getTask(taskKey);
        assertNotNull(entry);
        assertEquals("Task status should transition to RUNNING", TaskStatus.RUNNING, entry.status);
        assertEquals("Model name should be updated", "ggml-base.bin", entry.modelName);

        FakeTaskRunner runner = runnerFactory.runners.get(taskKey);
        assertNotNull("Task runner should be created", runner);
        assertEquals("Work should be enqueued", 1, runner.enqueuedWorkIds.size());
    }

    @Test
    public void startPendingModelTask_aborts_whenTaskNotInRepository() {
        File file = new File("missing_audio.wav");
        String nonExistentKey = "non_existent_task_key";

        coordinator.startPendingModelTask(nonExistentKey, file, "auto", false, "ggml-base.bin");

        assertNull("Task entry should not exist in repository", repository.getTask(nonExistentKey));
        FakeTaskRunner runner = runnerFactory.runners.get(nonExistentKey);
        assertNull("Task runner should not be created for non-existent key", runner);
    }

    private Context createTestContext() {
        Map<String, Object> prefsMap = new HashMap<>();
        SharedPreferences mockPrefs = new SharedPreferences() {
            @Override
            public Map<String, ?> getAll() { return prefsMap; }
            @Override
            public String getString(String key, String defValue) { return (String) prefsMap.getOrDefault(key, defValue); }
            @Override
            public Set<String> getStringSet(String key, Set<String> defValues) { return defValues; }
            @Override
            public int getInt(String key, int defValue) { return defValue; }
            @Override
            public long getLong(String key, long defValue) { return defValue; }
            @Override
            public float getFloat(String key, float defValue) { return defValue; }
            @Override
            public boolean getBoolean(String key, boolean defValue) { return defValue; }
            @Override
            public boolean contains(String key) { return prefsMap.containsKey(key); }
            @Override
            public Editor edit() {
                return new Editor() {
                    @Override
                    public Editor putString(String key, String value) { prefsMap.put(key, value); return this; }
                    @Override
                    public Editor putStringSet(String key, Set<String> values) { prefsMap.put(key, values); return this; }
                    @Override
                    public Editor putInt(String key, int value) { prefsMap.put(key, value); return this; }
                    @Override
                    public Editor putLong(String key, long value) { prefsMap.put(key, value); return this; }
                    @Override
                    public Editor putFloat(String key, float value) { prefsMap.put(key, value); return this; }
                    @Override
                    public Editor putBoolean(String key, boolean value) { prefsMap.put(key, value); return this; }
                    @Override
                    public Editor remove(String key) { prefsMap.remove(key); return this; }
                    @Override
                    public Editor clear() { prefsMap.clear(); return this; }
                    @Override
                    public boolean commit() { return true; }
                    @Override
                    public void apply() {}
                };
            }
            @Override
            public void registerOnSharedPreferenceChangeListener(OnSharedPreferenceChangeListener listener) {}
            @Override
            public void unregisterOnSharedPreferenceChangeListener(OnSharedPreferenceChangeListener listener) {}
        };

        return new ContextWrapper(null) {
            @Override
            public Context getApplicationContext() {
                return this;
            }

            @Override
            public SharedPreferences getSharedPreferences(String name, int mode) {
                return mockPrefs;
            }
        };
    }
}
