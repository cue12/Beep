package il.co.bensavit.beep;

import android.content.Context;
import android.content.ContextWrapper;
import android.content.SharedPreferences;

import androidx.annotation.NonNull;
import androidx.arch.core.executor.ArchTaskExecutor;
import androidx.arch.core.executor.TaskExecutor;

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

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

public class TaskExecutionCoordinatorTest {

    private TaskRepository repository;
    private RecordingCompletionCallback completionCallback;
    private TaskExecutionCoordinator coordinator;
    private Context testContext;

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

        testContext = createTestContext();
        repository = TaskRepository.getInstance(testContext);
        repository.clearAllTasks();
        completionCallback = new RecordingCompletionCallback();
        coordinator = new TaskExecutionCoordinator(testContext, repository, completionCallback);
    }

    @After
    public void tearDown() {
        coordinator.dispose();
        repository.clearAllTasks();
        ArchTaskExecutor.getInstance().setDelegate(null);
    }

    @Test
    public void startTask_createsTaskEntryInRepository() {
        File file = new File("/storage/test.wav");
        String taskKey = coordinator.startTask(file, "en", false, "ggml-base.bin");
        assertNotNull(taskKey);

        TaskEntry added = repository.getTask(taskKey);
        assertNotNull(added);
        assertEquals(TaskStatus.RUNNING, added.status);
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
        assertEquals(TaskStatus.SUCCEEDED, repository.getTask(taskKey).status);

        coordinator.resendTask(taskKey, file, "auto", "gemini-2.5-flash", true);
        repository.updateTaskResult(taskKey, TaskStatus.SUCCEEDED, "Second transcript", "gemini-2.5-flash", 800L);
        coordinator.reconcileRunningTasks(repository.getTasksSnapshot());
        assertEquals(2, completionCallback.succeededResults.size());
        assertEquals("Second transcript", completionCallback.succeededResults.get(1));

        coordinator.resendTask(taskKey, file, "auto", "ggml-large.bin", false);
        repository.updateTaskResult(taskKey, TaskStatus.FAILED, TranscriptionWorker.ERROR_OUT_OF_MEMORY, "ggml-large.bin", 500L);
        coordinator.reconcileRunningTasks(repository.getTasksSnapshot());
        assertEquals(1, completionCallback.oomCount.get());
        assertEquals(TaskStatus.FAILED, repository.getTask(taskKey).status);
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
    public void startPendingModelTask_transitionsStatusToRunning() {
        File file = new File("pending_audio.wav");
        String taskKey = coordinator.createPendingModelTask(file);
        assertNotNull(taskKey);

        coordinator.startPendingModelTask(taskKey, file, "auto", false, "ggml-base.bin");

        TaskEntry entry = repository.getTask(taskKey);
        assertNotNull(entry);
        assertEquals("Task status should transition to RUNNING", TaskStatus.RUNNING, entry.status);
        assertEquals("Model name should be updated", "ggml-base.bin", entry.modelName);
    }

    @Test
    public void postDispose_ignoresAllLifecycleAndCallbackInvocations() {
        File file = new File("/storage/after_dispose.wav");
        repository.addTask(file, "key_existing", "work-existing", "ggml-base.bin", 1000L);

        coordinator.dispose();

        assertNull("startTask after dispose must return null",
                coordinator.startTask(file, "auto", false, "ggml-base.bin"));
        coordinator.reconcileRunningTasks(repository.getTasksSnapshot());

        assertTrue("No completion callbacks may fire after dispose", completionCallback.succeededResults.isEmpty());
        assertEquals(0, completionCallback.oomCount.get());
    }

    @Test
    public void testTaskRepository_hasRunningTaskAndGetActiveTaskCount() {
        File file1 = new File("/storage/test1.wav");
        File file2 = new File("/storage/test2.wav");
        String key1 = coordinator.startTask(file1, "en", false, "ggml-base.bin");
        String key2 = coordinator.startTask(file2, "en", false, "ggml-base.bin");
        assertNotNull(key1);
        assertNotNull(key2);

        assertTrue(repository.hasRunningTask());
        assertEquals(2, repository.getActiveTaskCount());

        coordinator.removeTask(key1);
        assertTrue(repository.hasRunningTask());
        assertEquals(1, repository.getActiveTaskCount());

        coordinator.clearAllTasks();
        assertFalse(repository.hasRunningTask());
        assertEquals(0, repository.getActiveTaskCount());
    }

    @Test
    public void resendAndRemoveTask_preservesOtherQueuedTasks() {
        File file1 = new File("/storage/queue1.wav");
        File file2 = new File("/storage/queue2.wav");
        File file3 = new File("/storage/queue3.wav");
        String key1 = coordinator.startTask(file1, "en", false, "ggml-base.bin");
        String key2 = coordinator.startTask(file2, "en", false, "ggml-base.bin");
        String key3 = coordinator.startTask(file3, "en", false, "ggml-base.bin");

        assertNotNull(key1);
        assertNotNull(key2);
        assertNotNull(key3);
        assertEquals(3, repository.getActiveTaskCount());

        // Resending task1 (after completion) should keep task2 and task3 in RUNNING state
        repository.updateTaskResult(key1, TaskStatus.SUCCEEDED, "Done", "ggml-base.bin", 1000L);
        coordinator.resendTask(key1, file1, "en", "ggml-base.bin", false);
        assertNotNull(repository.getTask(key2));
        assertEquals(TaskStatus.RUNNING, repository.getTask(key2).status);
        assertNotNull(repository.getTask(key3));
        assertEquals(TaskStatus.RUNNING, repository.getTask(key3).status);

        // Removing task1 should keep task2 and task3 intact
        coordinator.removeTask(key1);
        assertNull(repository.getTask(key1));
        assertNotNull(repository.getTask(key2));
        assertEquals(TaskStatus.RUNNING, repository.getTask(key2).status);
        assertNotNull(repository.getTask(key3));
        assertEquals(TaskStatus.RUNNING, repository.getTask(key3).status);
        assertEquals(2, repository.getActiveTaskCount());
    }

    @Test
    public void resendTask_ignoresActiveRunningTask() {
        File file = new File("/storage/running_resend.wav");
        String taskKey = coordinator.startTask(file, "en", false, "ggml-base.bin");
        assertNotNull(taskKey);
        assertEquals(TaskStatus.RUNNING, repository.getTask(taskKey).status);

        String originalWorkId = repository.getTask(taskKey).workId;
        coordinator.resendTask(taskKey, file, "en", "ggml-base.bin", false);

        // Task workId and status should remain untouched
        assertEquals(TaskStatus.RUNNING, repository.getTask(taskKey).status);
        assertEquals(originalWorkId, repository.getTask(taskKey).workId);
    }

    @Test
    public void removeTask_handlesNonExistentTaskGracefully() {
        coordinator.removeTask("non_existent_key_123");
        assertNull(repository.getTask("non_existent_key_123"));
    }

    @Test
    public void removeTask_removesTaskEntryFromRepository() {
        File file = new File("/storage/remove_test.wav");
        String taskKey = coordinator.startTask(file, "en", false, "ggml-base.bin");
        assertNotNull(taskKey);
        TaskEntry entry = repository.getTask(taskKey);
        assertNotNull(entry);

        // Remove task should remove entry from repository safely
        coordinator.removeTask(taskKey);
        assertNull(repository.getTask(taskKey));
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
