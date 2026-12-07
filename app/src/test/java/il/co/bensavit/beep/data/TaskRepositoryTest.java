package il.co.bensavit.beep.data;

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
import java.util.HashMap;
import java.util.Map;
import java.util.Set;

import static org.junit.Assert.*;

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
}
