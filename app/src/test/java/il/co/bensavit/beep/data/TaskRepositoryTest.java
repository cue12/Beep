package il.co.bensavit.beep.data;

import android.app.Application;
import android.content.Context;
import android.content.ContextWrapper;
import android.content.SharedPreferences;

import androidx.annotation.NonNull;
import androidx.arch.core.executor.ArchTaskExecutor;
import androidx.arch.core.executor.TaskExecutor;
import androidx.lifecycle.Observer;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import java.io.File;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.Assert.*;

@RunWith(RobolectricTestRunner.class)
@Config(application = Application.class)
public class TaskRepositoryTest {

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

        Context testContext = createTestContext();
        repository = TaskRepository.getInstance(testContext);
        repository.clearAllTasks();
    }

    @After
    public void tearDown() {
        ArchTaskExecutor.getInstance().setDelegate(null);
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

    @Test
    public void isFileBeingTranscribed_returnsFalse_whenNullFile() {
        assertFalse("Null file should return false", repository.isFileBeingTranscribed(null));
    }

    @Test
    public void isFileBeingTranscribed_detectsRunningStatusForSameFilePath() {
        File file = new File("/storage/audio_sample.wav");
        File fileOther = new File("/storage/other_audio.wav");

        repository.addTask(file, "key_1");

        assertTrue("File with matching absolute path and status RUNNING must return true",
                repository.isFileBeingTranscribed(file));

        assertFalse("Different file path should not match running task",
                repository.isFileBeingTranscribed(fileOther));
    }

    @Test
    public void isFileBeingTranscribed_returnsFalse_whenTaskSucceeded() {
        File file = new File("/storage/finished_sample.wav");

        repository.addTask(file, "key_finished");
        repository.updateTaskResult("key_finished", TaskStatus.SUCCEEDED, "Transcription Result", "model_a", 1000);

        assertFalse("Succeeded task status is not RUNNING, so isFileBeingTranscribed must return false",
                repository.isFileBeingTranscribed(file));
    }

    @Test
    public void isFileBeingTranscribed_multipleTaskEntriesForSameFile_evaluatesToTrueIfAnyRunning() {
        File file = new File("/storage/duplicate_sample.wav");

        repository.addTask(file, "key_completed");
        repository.updateTaskResult("key_completed", TaskStatus.SUCCEEDED, "Done", "model_a", 1000);

        repository.addTask(file, "key_active");

        assertTrue("If at least one TaskEntry for the file is RUNNING, isFileBeingTranscribed must return true",
                repository.isFileBeingTranscribed(file));
    }

    @Test
    public void addTaskAtomic_emitsOnceWithWorkIdAndModelPopulated() {
        java.util.concurrent.atomic.AtomicInteger emissionCount = new java.util.concurrent.atomic.AtomicInteger(0);
        androidx.lifecycle.Observer<java.util.List<TaskEntry>> observer = list -> emissionCount.incrementAndGet();
        repository.getTasksLiveData().observeForever(observer);
        try {
            emissionCount.set(0); // ignore initial sticky emission
            File file = new File("/storage/atomic.wav");
            repository.addTask(file, "key_atomic", "work-uuid-1", "ggml-base.bin", 12345L);

            assertEquals("Atomic addTask must emit exactly once", 1, emissionCount.get());
            TaskEntry saved = repository.getTask("key_atomic");
            assertNotNull(saved);
            assertEquals("work-uuid-1", saved.workId);
            assertEquals("ggml-base.bin", saved.modelName);
            assertEquals(12345L, saved.timestamp);
            assertEquals(TaskStatus.RUNNING, saved.status);
        } finally {
            repository.getTasksLiveData().removeObserver(observer);
        }
    }

    @Test
    public void resetTaskForResend_clearsStaleResultAndElapsedTimeInSingleEmission() {
        File file = new File("/storage/resend.wav");
        repository.addTask(file, "key_resend", "work-old", "ggml-tiny.bin", 1000L);
        repository.updateTaskResult("key_resend", TaskStatus.SUCCEEDED, "Old result", "ggml-tiny.bin", 4200L);

        java.util.concurrent.atomic.AtomicInteger emissionCount = new java.util.concurrent.atomic.AtomicInteger(0);
        androidx.lifecycle.Observer<java.util.List<TaskEntry>> observer = list -> emissionCount.incrementAndGet();
        repository.getTasksLiveData().observeForever(observer);
        try {
            emissionCount.set(0);
            repository.resetTaskForResend("key_resend", "work-new", "gemini-2.5-flash");

            assertEquals("resetTaskForResend must emit exactly once", 1, emissionCount.get());
            TaskEntry reset = repository.getTask("key_resend");
            assertNotNull(reset);
            assertEquals(TaskStatus.RUNNING, reset.status);
            assertNull(reset.resultText);
            assertEquals(0L, reset.elapsedTimeMs);
            assertEquals("work-new", reset.workId);
            assertEquals("gemini-2.5-flash", reset.modelName);
            assertEquals(1000L, reset.timestamp);
        } finally {
            repository.getTasksLiveData().removeObserver(observer);
        }
    }

    @Test
    public void updateTaskProgress_ignoresNonRunningTasks() {
        File file = new File("/storage/finished.wav");
        repository.addTask(file, "key_completed", "work-1", "ggml-base.bin", 1000L);
        repository.updateTaskResult("key_completed", TaskStatus.SUCCEEDED, "Done text", "ggml-base.bin", 2000L);

        repository.updateTaskProgress("key_completed", "Processing 99%", "ggml-base.bin");

        TaskEntry entry = repository.getTask("key_completed");
        assertNotNull(entry);
        assertNull("Progress message on completed task must remain null", entry.progressMsg);
        assertEquals(TaskStatus.SUCCEEDED, entry.status);
    }

    @Test
    public void reconcileTerminalStateIfRunning_updatesOnlyWhenRunningAndPreventsDuplicateEmissions() {
        File file = new File("/storage/reconcile.wav");
        repository.addTask(file, "key_rec", "work-1", (String) null, 1000L);

        AtomicInteger emissionCount = new AtomicInteger(0);
        Observer<List<TaskEntry>> observer = list -> emissionCount.incrementAndGet();
        repository.getTasksLiveData().observeForever(observer);
        try {
            emissionCount.set(0);
            repository.updateTaskResult("key_rec", TaskStatus.SUCCEEDED, "Worker result", "gemini-2.5-flash", 3100L);
            assertEquals(1, emissionCount.get());

            // Fallback reconciliation with a different elapsed time must be a no-op
            boolean reconciled = repository.reconcileTerminalStateIfRunning(
                    "key_rec", TaskStatus.SUCCEEDED, "Worker result", "gemini-2.5-flash", 3500L
            );
            assertFalse("Already terminal task must not be overwritten", reconciled);
            assertEquals("No duplicate emission allowed", 1, emissionCount.get());
            assertEquals(3100L, repository.getTask("key_rec").elapsedTimeMs);

            // Running task that terminated externally is reconciled once
            repository.addTask(file, "key_ext_cancel", "work-2", (String) null, 2000L);
            emissionCount.set(0);
            boolean cancelled = repository.reconcileTerminalStateIfRunning(
                    "key_ext_cancel", TaskStatus.CANCELLED, null, null, 500L
            );
            assertTrue(cancelled);
            assertEquals(1, emissionCount.get());
            assertEquals(TaskStatus.CANCELLED, repository.getTask("key_ext_cancel").status);
        } finally {
            repository.getTasksLiveData().removeObserver(observer);
        }
    }

    @Test
    public void toggleExpansionMethods_flipStateAtomically() {
        repository.addTask(new File("/storage/exp.wav"), "key_exp");
        assertTrue(repository.getTask("key_exp").isSummaryExpanded);
        assertTrue(repository.getTask("key_exp").isTranscriptionExpanded);

        repository.toggleSummaryExpanded("key_exp");
        assertFalse(repository.getTask("key_exp").isSummaryExpanded);
        assertTrue(repository.getTask("key_exp").isTranscriptionExpanded);

        repository.toggleCardExpanded("key_exp");
        assertFalse(repository.getTask("key_exp").isSummaryExpanded);
        assertFalse(repository.getTask("key_exp").isTranscriptionExpanded);

        repository.toggleCardExpanded("key_exp");
        assertTrue(repository.getTask("key_exp").isSummaryExpanded);
        assertTrue(repository.getTask("key_exp").isTranscriptionExpanded);
    }

    @Test
    public void resetTaskForResend_returnsFalseForUnknownTask_andTrueForExistingTask() {
        AtomicInteger emissionCount = new AtomicInteger(0);
        Observer<List<TaskEntry>> observer = list -> emissionCount.incrementAndGet();
        repository.getTasksLiveData().observeForever(observer);
        try {
            emissionCount.set(0);
            assertFalse("Unknown task key must return false",
                    repository.resetTaskForResend("missing_key", "work-1", "ggml-base.bin"));
            assertEquals("No LiveData emission expected for missing task", 0, emissionCount.get());

            repository.addTask(new File("/storage/exists.wav"), "key_exists", "work-1", "ggml-tiny.bin", 1000L);
            emissionCount.set(0);
            assertTrue("Existing task key must return true",
                    repository.resetTaskForResend("key_exists", "work-2", "gemini-2.5-flash"));
            assertEquals(1, emissionCount.get());
        } finally {
            repository.getTasksLiveData().removeObserver(observer);
        }
    }

    @Test
    public void updateTaskResult_ignoresStaleWorkIdAfterResend_andAcceptsCurrentWorkId() {
        File file = new File("/storage/race.wav");
        repository.addTask(file, "key_race", "work-old", "ggml-tiny.bin", 1000L);
        assertTrue(repository.resetTaskForResend("key_race", "work-new", "gemini-2.5-flash"));

        AtomicInteger emissionCount = new AtomicInteger(0);
        Observer<List<TaskEntry>> observer = list -> emissionCount.incrementAndGet();
        repository.getTasksLiveData().observeForever(observer);
        try {
            emissionCount.set(0);
            repository.updateTaskResult("key_race", "work-old", TaskStatus.CANCELLED, null, "ggml-tiny.bin", 300L);

            assertEquals("Stale cancelled worker must emit zero LiveData updates", 0, emissionCount.get());
            TaskEntry current = repository.getTask("key_race");
            assertNotNull(current);
            assertEquals("Resent task must remain RUNNING", TaskStatus.RUNNING, current.status);
            assertEquals("work-new", current.workId);
            assertEquals("gemini-2.5-flash", current.modelName);

            repository.updateTaskResult("key_race", "work-new", TaskStatus.SUCCEEDED, "Fresh output", "gemini-2.5-flash", 1500L);
            assertEquals(1, emissionCount.get());
            TaskEntry completed = repository.getTask("key_race");
            assertNotNull(completed);
            assertEquals(TaskStatus.SUCCEEDED, completed.status);
            assertEquals("Fresh output", completed.resultText);
            assertEquals(1500L, completed.elapsedTimeMs);
        } finally {
            repository.getTasksLiveData().removeObserver(observer);
        }
    }

    @Test
    public void liveDataObserver_doesNotHoldRepositoryLock_allowingConcurrentAccess() {
        CountDownLatch backgroundReadCompleted = new CountDownLatch(1);
        AtomicReference<TaskEntry> readResult = new AtomicReference<>();

        Observer<List<TaskEntry>> observer = tasks -> {
            if (tasks != null && !tasks.isEmpty()) {
                Thread worker = new Thread(() -> {
                    readResult.set(repository.getTask("key_lock_check"));
                    backgroundReadCompleted.countDown();
                });
                worker.start();
                try {
                    assertTrue(
                            "Background thread must acquire TaskRepository lock while LiveData observer runs",
                            backgroundReadCompleted.await(2, TimeUnit.SECONDS)
                    );
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    fail("Interrupted while waiting for background TaskRepository read");
                }
            }
        };

        repository.getTasksLiveData().observeForever(observer);
        try {
            repository.addTask(new File("/storage/lock.wav"), "key_lock_check", "work-lock", "ggml-base.bin", 1000L);
            assertNotNull("Background read should see the newly added task", readResult.get());
            assertEquals("key_lock_check", readResult.get().taskKey);
        } finally {
            repository.getTasksLiveData().removeObserver(observer);
        }
    }

    @Test
    public void workerThreadUpdates_areDispatchedInOrderWithoutValueDropping() throws InterruptedException {
        int updateCount = 5;
        CountDownLatch latch = new CountDownLatch(updateCount);
        AtomicInteger receivedEmissions = new AtomicInteger(0);

        Observer<List<TaskEntry>> observer = tasks -> {
            if (tasks != null && !tasks.isEmpty()) {
                receivedEmissions.incrementAndGet();
                latch.countDown();
            }
        };

        repository.getTasksLiveData().observeForever(observer);
        try {
            File file = new File("/storage/worker_queue.wav");
            repository.addTask(file, "key_queue", "work-q", "ggml-base.bin", 1000L);

            Thread workerThread = new Thread(() -> {
                for (int i = 1; i <= updateCount; i++) {
                    repository.updateTaskResult(
                            "key_queue",
                            TaskStatus.RUNNING,
                            "Partial progress " + i,
                            "ggml-base.bin",
                            i * 100L
                    );
                }
            });
            workerThread.start();
            workerThread.join();

            assertTrue("All worker updates must be processed without value dropping", latch.await(3, TimeUnit.SECONDS));
        } finally {
            repository.getTasksLiveData().removeObserver(observer);
        }
    }

    @Test
    public void updateTaskResult_onUnchangedTerminalTask_producesZeroRedundantEmissions() {
        File file = new File("/storage/redundant.wav");
        repository.addTask(file, "key_redundant", "work-1", "ggml-base.bin", 1000L);
        repository.updateTaskResult("key_redundant", TaskStatus.SUCCEEDED, "Done", "ggml-base.bin", 2000L);

        AtomicInteger emissionCount = new AtomicInteger(0);
        Observer<List<TaskEntry>> observer = list -> emissionCount.incrementAndGet();
        repository.getTasksLiveData().observeForever(observer);
        try {
            emissionCount.set(0);

            // Re-invoking updateTaskResult with exact same parameters on terminal task must emit 0 updates
            repository.updateTaskResult("key_redundant", TaskStatus.SUCCEEDED, "Done", "ggml-base.bin", 2000L);
            assertEquals("Calling updateTaskResult with unchanged terminal state must emit zero LiveData updates", 0, emissionCount.get());
        } finally {
            repository.getTasksLiveData().removeObserver(observer);
        }
    }

    @Test
    public void updateTaskResult_persistsInMemoryLogsOnTerminalStatus_andZeroEmissionsIfUnchanged() {
        File file = new File("/storage/logs_persist.wav");
        repository.addTask(file, "key_logs_persist", "work-logs", "ggml-base.bin", 1000L);
        repository.appendTaskLog("key_logs_persist", "Log line 1\n");
        repository.appendTaskLog("key_logs_persist", "Log line 2\n");

        AtomicInteger emissionCount = new AtomicInteger(0);
        Observer<List<TaskEntry>> observer = list -> emissionCount.incrementAndGet();
        repository.getTasksLiveData().observeForever(observer);
        try {
            emissionCount.set(0);

            // Reaching terminal status must emit and persist the accumulated in-memory logs
            repository.updateTaskResult("key_logs_persist", TaskStatus.SUCCEEDED, "Done", "ggml-base.bin", 2000L);
            assertEquals("Terminal update with unpersisted logs must emit exactly 1 LiveData update", 1, emissionCount.get());

            TaskEntry saved = repository.getTask("key_logs_persist");
            assertNotNull(saved);
            assertEquals("Log line 1\nLog line 2\n", saved.taskLogs);

            emissionCount.set(0);
            // Re-invoking updateTaskResult with no new logs must produce 0 redundant emissions
            repository.updateTaskResult("key_logs_persist", TaskStatus.SUCCEEDED, "Done", "ggml-base.bin", 2000L);
            assertEquals("Calling updateTaskResult again without new logs must produce zero LiveData emissions", 0, emissionCount.get());

            // Appending new logs while in terminal state must cause the next updateTaskResult to persist & emit
            repository.appendTaskLog("key_logs_persist", "Log line 3\n");
            repository.updateTaskResult("key_logs_persist", TaskStatus.SUCCEEDED, "Done", "ggml-base.bin", 2000L);
            assertEquals("Terminal update after late logs must emit 1 LiveData update", 1, emissionCount.get());
            assertEquals("Log line 1\nLog line 2\nLog line 3\n", repository.getTask("key_logs_persist").taskLogs);
        } finally {
            repository.getTasksLiveData().removeObserver(observer);
        }
    }

    @Test
    public void addPendingModelTask_addsTaskWithModelMissingStatus() {
        File file = new File("/storage/pending_sample.wav");
        repository.addPendingModelTask(file, "key_pending_1", "ggml-base.bin", 12345L);

        TaskEntry entry = repository.getTask("key_pending_1");
        assertNotNull("Pending model task entry should exist", entry);
        assertEquals("Task status should be MODEL_MISSING", TaskStatus.MODEL_MISSING, entry.status);
    }

    @Test
    public void updateTaskStatusAndWorkId_returnsTrueAndUpdatesEntry_whenTaskExists() {
        File file = new File("/storage/pending_sample2.wav");
        repository.addPendingModelTask(file, "key_pending_2", null, 12345L);

        boolean updated = repository.updateTaskStatusAndWorkId("key_pending_2", TaskStatus.RUNNING, "work_123", "ggml-base.bin");

        assertTrue("updateTaskStatusAndWorkId should return true when task exists", updated);
        TaskEntry entry = repository.getTask("key_pending_2");
        assertNotNull(entry);
        assertEquals("Task status should be updated to RUNNING", TaskStatus.RUNNING, entry.status);
        assertEquals("WorkId should be updated", "work_123", entry.workId);
        assertEquals("Model name should be updated", "ggml-base.bin", entry.modelName);
    }

    @Test
    public void updateTaskStatusAndWorkId_returnsFalse_whenTaskDoesNotExist() {
        boolean updated = repository.updateTaskStatusAndWorkId("non_existent_key", TaskStatus.RUNNING, "work_123", "ggml-base.bin");

        assertFalse("updateTaskStatusAndWorkId should return false when task key does not exist", updated);
    }

    @Test
    public void executionConfig_roundTripsThroughJson_andRedactsSecretInToString() throws Exception {
        TaskExecutionConfig config = new TaskExecutionConfig(
                true,
                "gemini-2.5-flash",
                "he",
                "AIzaSySuperSecretKey",
                false,
                25,
                false,
                true
        );

        assertFalse("toString must never leak API key", config.toString().contains("AIzaSySuperSecretKey"));
        assertTrue("toString must show redacted placeholder", config.toString().contains("[REDACTED]"));

        org.json.JSONObject jsonWithKey = config.toJson(true);
        TaskExecutionConfig restoredWithKey = TaskExecutionConfig.fromJson(jsonWithKey, "fallback");
        assertNotNull(restoredWithKey);
        assertEquals(config, restoredWithKey);
        assertEquals("AIzaSySuperSecretKey", restoredWithKey.geminiApiKey);

        org.json.JSONObject jsonWithoutKey = config.toJson(false);
        assertFalse(jsonWithoutKey.has("geminiApiKey"));
        TaskExecutionConfig restoredWithoutKey = TaskExecutionConfig.fromJson(jsonWithoutKey, "fallback");
        assertNotNull(restoredWithoutKey);
        assertEquals(config.withoutApiKey(), restoredWithoutKey);
        assertNull(restoredWithoutKey.geminiApiKey);
    }

    @Test
    public void legacyEntriesWithoutExecutionConfig_loadSafelyFromDisk() {
        Context testContext = createTestContext();
        SharedPreferences prefs = testContext.getSharedPreferences("beep_tasks_secure", Context.MODE_PRIVATE);
        String legacyJson = "[{\"filePath\":\"/storage/legacy.wav\",\"taskKey\":\"legacy_1\",\"status\":\"SUCCEEDED\",\"timestamp\":1000,\"resultText\":\"Hello\",\"modelName\":\"ggml-base.bin\",\"isSummaryExpanded\":true,\"isTranscriptionExpanded\":true}]";
        prefs.edit().putString("saved_transcription_tasks", legacyJson).apply();

        TaskRepository repo = new TaskRepository(testContext, prefs, true, false);
        TaskEntry loaded = repo.getTask("legacy_1");
        assertNotNull(loaded);
        assertEquals(TaskStatus.SUCCEEDED, loaded.status);
        assertEquals("ggml-base.bin", loaded.modelName);
        assertNull("Legacy entries without executionConfig should load safely with null config", loaded.executionConfig);
    }

    @Test
    public void apiKey_isPersistedOnlyWhenEncryptedAndRunning_andScrubbedOnTerminalStates() {
        // 1. Encrypted prefs: key persisted while RUNNING, scrubbed on SUCCEEDED/FAILED/CANCELLED
        Context encryptedCtx = createTestContext();
        SharedPreferences encryptedPrefs = encryptedCtx.getSharedPreferences("beep_tasks_secure", Context.MODE_PRIVATE);
        TaskRepository encryptedRepo = new TaskRepository(encryptedCtx, encryptedPrefs, true, false);

        TaskExecutionConfig onlineCfg = new TaskExecutionConfig(
                true, "gemini-2.5-flash", "auto", "AIzaSyLiveSecret", true, 10, true, true
        );
        encryptedRepo.addTask(new File("/storage/s1.wav"), "k_succ", "w1", onlineCfg, 1000L);
        encryptedRepo.addTask(new File("/storage/s2.wav"), "k_fail", "w2", onlineCfg, 2000L);
        encryptedRepo.addTask(new File("/storage/s3.wav"), "k_canc", "w3", onlineCfg, 3000L);
        encryptedRepo.awaitPersistenceForTesting();

        String runningJson = encryptedPrefs.getString("saved_transcription_tasks", "");
        assertTrue("Encrypted prefs should persist API key for active RUNNING task", runningJson.contains("AIzaSyLiveSecret"));

        encryptedRepo.updateTaskResult("k_succ", TaskStatus.SUCCEEDED, "Done", "gemini-2.5-flash", 500L);
        encryptedRepo.updateTaskResult("k_fail", TaskStatus.FAILED, "Error", "gemini-2.5-flash", 600L);
        encryptedRepo.reconcileTerminalStateIfRunning("k_canc", TaskStatus.CANCELLED, null, "gemini-2.5-flash", 700L);
        encryptedRepo.awaitPersistenceForTesting();

        TaskEntry succEntry = encryptedRepo.getTask("k_succ");
        TaskEntry failEntry = encryptedRepo.getTask("k_fail");
        TaskEntry cancEntry = encryptedRepo.getTask("k_canc");
        assertNotNull(succEntry);
        assertNotNull(succEntry.executionConfig);
        assertNotNull(failEntry);
        assertNotNull(failEntry.executionConfig);
        assertNotNull(cancEntry);
        assertNotNull(cancEntry.executionConfig);
        assertNull("SUCCEEDED task must scrub API key in memory", succEntry.executionConfig.geminiApiKey);
        assertNull("FAILED task must scrub API key in memory", failEntry.executionConfig.geminiApiKey);
        assertNull("CANCELLED task must scrub API key in memory", cancEntry.executionConfig.geminiApiKey);

        String terminalJson = encryptedPrefs.getString("saved_transcription_tasks", "");
        assertFalse("Persisted JSON must not retain API key after terminal states", terminalJson.contains("AIzaSyLiveSecret"));

        // 2. Unencrypted fallback prefs: API key is NEVER written to disk even while RUNNING
        Context fallbackCtx = createTestContext();
        SharedPreferences fallbackPrefs = fallbackCtx.getSharedPreferences("beep_tasks", Context.MODE_PRIVATE);
        TaskRepository fallbackRepo = new TaskRepository(fallbackCtx, fallbackPrefs, false, false);

        fallbackRepo.addTask(new File("/storage/f1.wav"), "k_fallback", "wf1", onlineCfg, 1000L);
        fallbackRepo.awaitPersistenceForTesting();

        String fallbackJson = fallbackPrefs.getString("saved_transcription_tasks", "");
        assertFalse("Unencrypted fallback prefs must NEVER persist API key to disk", fallbackJson.contains("AIzaSyLiveSecret"));
        TaskEntry fallbackEntry = fallbackRepo.getTask("k_fallback");
        assertNotNull(fallbackEntry);
        assertNotNull(fallbackEntry.executionConfig);
        assertEquals("In-memory executionConfig still retains API key for current session", "AIzaSyLiveSecret", fallbackEntry.executionConfig.geminiApiKey);
    }

    @Test
    public void isOfflineModelInUse_tracksOnlyRunningOfflineTasks() {
        TaskExecutionConfig offlineBase = new TaskExecutionConfig(
                false, "models/ggml-base.bin", "en", null, false, 10, true, false
        );
        TaskExecutionConfig onlineGemini = new TaskExecutionConfig(
                true, "gemini-2.5-flash", "auto", "AIzaKey", true, 10, true, false
        );

        repository.addTask(new File("/storage/a.wav"), "k_off", "w1", offlineBase, 1000L);
        repository.addTask(new File("/storage/b.wav"), "k_on", "w2", onlineGemini, 2000L);

        assertTrue("Active offline model must be detected by basename", repository.isOfflineModelInUse("ggml-base.bin"));
        assertTrue("Active offline model must be detected by path", repository.isOfflineModelInUse("models/ggml-base.bin"));
        assertFalse("Unused offline model must not be reported in use", repository.isOfflineModelInUse("ggml-small.bin"));
        assertFalse("Online Gemini model must not be reported as offline model in use", repository.isOfflineModelInUse("gemini-2.5-flash"));

        repository.updateTaskResult("k_off", TaskStatus.SUCCEEDED, "Done", "ggml-base.bin", 500L);
        assertFalse("Completed offline task must no longer mark model as in use", repository.isOfflineModelInUse("ggml-base.bin"));
    }

    @Test
    public void backgroundThreadConstructionAndUpdates_safelyUpdateIsAnyTaskRunningLiveData() throws Exception {
        Context bgCtx = createTestContext();
        SharedPreferences bgPrefs = bgCtx.getSharedPreferences("beep_tasks_bg", Context.MODE_PRIVATE);
        AtomicReference<TaskRepository> repoRef = new AtomicReference<>();
        AtomicReference<Throwable> errorRef = new AtomicReference<>();
        CountDownLatch initLatch = new CountDownLatch(1);
        CountDownLatch addLatch = new CountDownLatch(1);
        CountDownLatch completeLatch = new CountDownLatch(1);

        Thread worker = new Thread(() -> {
            try {
                TaskRepository bgRepo = new TaskRepository(bgCtx, bgPrefs, false, false);
                repoRef.set(bgRepo);
                initLatch.countDown();

                bgRepo.addTask(new File("/storage/bg.wav"), "k_bg", "w_bg", "base", 1000L);
                addLatch.countDown();

                bgRepo.updateTaskResult("k_bg", TaskStatus.SUCCEEDED, "Done", "base", 250L);
                completeLatch.countDown();
            } catch (Throwable t) {
                errorRef.set(t);
                initLatch.countDown();
                addLatch.countDown();
                completeLatch.countDown();
            }
        }, "test-bg-worker");

        worker.start();
        assertTrue("Background initialization timed out", initLatch.await(5, TimeUnit.SECONDS));
        assertTrue("Background addTask timed out", addLatch.await(5, TimeUnit.SECONDS));
        assertTrue("Background updateTaskResult timed out", completeLatch.await(5, TimeUnit.SECONDS));
        worker.join(5000);

        assertNull("Background thread operations must not throw", errorRef.get());
        TaskRepository bgRepo = repoRef.get();
        assertNotNull(bgRepo);
        assertEquals(Boolean.FALSE, bgRepo.isAnyTaskRunningLiveData.getValue());

        // Verify live transitions to true and back to false from a background thread
        CountDownLatch runningLatch = new CountDownLatch(1);
        Thread worker2 = new Thread(() -> {
            try {
                bgRepo.addTask(new File("/storage/bg2.wav"), "k_bg2", "w_bg2", "base", 2000L);
            } catch (Throwable t) {
                errorRef.set(t);
            } finally {
                runningLatch.countDown();
            }
        }, "test-bg-worker-2");
        worker2.start();
        assertTrue("Second background addTask timed out", runningLatch.await(5, TimeUnit.SECONDS));
        worker2.join(5000);

        assertNull("Second background addTask must not throw", errorRef.get());
        assertEquals(Boolean.TRUE, bgRepo.isAnyTaskRunningLiveData.getValue());

        bgRepo.updateTaskResult("k_bg2", TaskStatus.CANCELLED, null, "base", 300L);
        assertEquals(Boolean.FALSE, bgRepo.isAnyTaskRunningLiveData.getValue());
    }

    @Test
    public void markTaskExecutionStarted_tracksRunStartTimeWithoutMutatingSortTimestampAndResetsOnResendOrCompletion() {
        repository.addTask(new File("/storage/live.wav"), "k_live", "w_1", "auto", 1_000L);
        TaskEntry initial = repository.getTask("k_live");
        assertNotNull(initial);
        assertEquals(0L, initial.runStartTimeMs);
        assertEquals(1_000L, initial.timestamp);

        repository.markTaskExecutionStarted("k_live", 50_000L);
        TaskEntry started = repository.getTask("k_live");
        assertNotNull(started);
        assertEquals(50_000L, started.runStartTimeMs);
        assertEquals(1_000L, started.timestamp);

        // Resend resets runStartTimeMs back to 0 while keeping sort timestamp intact
        assertTrue(repository.resetTaskForResend("k_live", "w_2", "auto"));
        TaskEntry resent = repository.getTask("k_live");
        assertNotNull(resent);
        assertEquals(0L, resent.runStartTimeMs);
        assertEquals(1_000L, resent.timestamp);

        // Stale worker ID from prior attempt cannot overwrite resent task's runStartTimeMs
        repository.markTaskExecutionStarted("k_live", "w_1", 70_000L);
        TaskEntry stillWaiting = repository.getTask("k_live");
        assertNotNull(stillWaiting);
        assertEquals(0L, stillWaiting.runStartTimeMs);

        // Matching worker ID records start time; terminal update clears it and ignores later calls
        repository.markTaskExecutionStarted("k_live", "w_2", 80_000L);
        TaskEntry startedResend = repository.getTask("k_live");
        assertNotNull(startedResend);
        assertEquals(80_000L, startedResend.runStartTimeMs);
        repository.updateTaskResult("k_live", TaskStatus.SUCCEEDED, "Done", "gemini-2.5-flash", 4_200L);
        repository.markTaskExecutionStarted("k_live", "w_2", 90_000L);
        TaskEntry finished = repository.getTask("k_live");
        assertNotNull(finished);
        assertEquals(0L, finished.runStartTimeMs);
    }

    @Test
    public void updateTaskProgress_ignoresStaleWorkIdAfterResend_andAcceptsCurrentWorkId() {
        File file = new File("/storage/progress_race.wav");
        repository.addTask(file, "k_prog", "w_1", "gemini-2.5-flash", 1_000L);
        assertTrue(repository.resetTaskForResend("k_prog", "w_2", "auto"));

        AtomicInteger emissionCount = new AtomicInteger(0);
        Observer<List<TaskEntry>> observer = list -> emissionCount.incrementAndGet();
        repository.getTasksLiveData().observeForever(observer);
        try {
            emissionCount.set(0);
            repository.updateTaskProgress("k_prog", "w_1", "Stale stage", "gemini-2.0-flash");

            assertEquals("Stale worker progress must emit zero LiveData updates", 0, emissionCount.get());
            TaskEntry afterStale = repository.getTask("k_prog");
            assertNotNull(afterStale);
            assertNull(afterStale.progressMsg);
            assertEquals("auto", afterStale.modelName);

            repository.updateTaskProgress("k_prog", "w_2", "Active stage", "gemini-2.5-flash");
            assertEquals(1, emissionCount.get());
            TaskEntry afterCurrent = repository.getTask("k_prog");
            assertNotNull(afterCurrent);
            assertEquals("Active stage", afterCurrent.progressMsg);
            assertEquals("gemini-2.5-flash", afterCurrent.modelName);
        } finally {
            repository.getTasksLiveData().removeObserver(observer);
        }
    }
}
