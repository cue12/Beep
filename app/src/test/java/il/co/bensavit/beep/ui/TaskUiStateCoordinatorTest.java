package il.co.bensavit.beep.ui;

import android.app.Application;
import android.content.Context;
import android.content.ContextWrapper;
import android.content.SharedPreferences;

import androidx.annotation.NonNull;
import androidx.arch.core.executor.ArchTaskExecutor;
import androidx.arch.core.executor.TaskExecutor;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.util.HashMap;
import java.util.Map;
import java.util.Set;

import il.co.bensavit.beep.TaskExecutionCoordinator;
import il.co.bensavit.beep.data.SettingsManager;
import il.co.bensavit.beep.data.TaskRepository;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;

public class TaskUiStateCoordinatorTest {

    private static Context createTestContext() {
        SharedPreferences mockPrefs = new SharedPreferences() {
            private final Map<String, Object> map = new HashMap<>();

            @Override
            public Map<String, ?> getAll() { return map; }

            @Override
            public String getString(String key, String defValue) { return (String) map.getOrDefault(key, defValue); }

            @Override
            public Set<String> getStringSet(String key, Set<String> defValues) { return defValues; }

            @Override
            public int getInt(String key, int defValue) { return (Integer) map.getOrDefault(key, defValue); }

            @Override
            public long getLong(String key, long defValue) { return (Long) map.getOrDefault(key, defValue); }

            @Override
            public float getFloat(String key, float defValue) { return (Float) map.getOrDefault(key, defValue); }

            @Override
            public boolean getBoolean(String key, boolean defValue) { return (Boolean) map.getOrDefault(key, defValue); }

            @Override
            public boolean contains(String key) { return map.containsKey(key); }

            @Override
            public Editor edit() { return new Editor() {
                @Override public Editor putString(String key, String value) { map.put(key, value); return this; }
                @Override public Editor putStringSet(String key, Set<String> values) { return this; }
                @Override public Editor putInt(String key, int value) { map.put(key, value); return this; }
                @Override public Editor putLong(String key, long value) { map.put(key, value); return this; }
                @Override public Editor putFloat(String key, float value) { map.put(key, value); return this; }
                @Override public Editor putBoolean(String key, boolean value) { map.put(key, value); return this; }
                @Override public Editor remove(String key) { map.remove(key); return this; }
                @Override public Editor clear() { map.clear(); return this; }
                @Override public boolean commit() { return true; }
                @Override public void apply() {}
            }; }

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

    private static final class FakeSettingsManager extends SettingsManager {
        boolean autoCopyEnabled = true;
        boolean newestFirst = true;
        boolean geminiSelected = false;
        String modelName = "ggml-tiny.bin";
        String geminiModelName = "gemini-2.0-flash";

        FakeSettingsManager(Context context) {
            super(context);
        }

        @Override
        public boolean isAutoCopyEnabled() {
            return autoCopyEnabled;
        }

        @Override
        public boolean isSortTasksNewestFirst() {
            return newestFirst;
        }

        @Override
        public boolean isGeminiSelected() {
            return geminiSelected;
        }

        @Override
        public String getModelName() {
            return modelName;
        }

        @Override
        public String getGeminiModelName() {
            return geminiModelName;
        }
    }

    private static final class StubCompletionCallback implements TaskExecutionCoordinator.CompletionCallback {
        @Override
        public void onTaskSucceeded(@NonNull String resultText) {}

        @Override
        public void onTaskOutOfMemory() {}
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
    }

    @After
    public void tearDown() {
        ArchTaskExecutor.getInstance().setDelegate(null);
    }

    @Test
    public void notifyAndConsumeNewlyAddedTaskKey_updatesAndClearsLiveData() {
        Context testContext = createTestContext();
        TaskRepository repository = TaskRepository.getInstance(testContext);
        FakeSettingsManager settings = new FakeSettingsManager(testContext);
        TaskExecutionCoordinator coordinator = new TaskExecutionCoordinator(
                new Application(),
                repository,
                new StubCompletionCallback()
        );

        TaskUiStateCoordinator taskUiCoordinator = new TaskUiStateCoordinator(repository, settings, coordinator);
        assertNull(taskUiCoordinator.newlyAddedTaskKey.getValue());

        taskUiCoordinator.notifyNewlyAddedTask("task_123");
        assertEquals("task_123", taskUiCoordinator.newlyAddedTaskKey.getValue());

        taskUiCoordinator.consumeNewlyAddedTaskKey();
        assertNull(taskUiCoordinator.newlyAddedTaskKey.getValue());
    }

    @Test
    public void checkAndAutoCopy_whenEnabled_parsesAndEmitsCopyText() {
        Context testContext = createTestContext();
        TaskRepository repository = TaskRepository.getInstance(testContext);
        FakeSettingsManager settings = new FakeSettingsManager(testContext);
        settings.autoCopyEnabled = true;
        TaskExecutionCoordinator coordinator = new TaskExecutionCoordinator(
                new Application(),
                repository,
                new StubCompletionCallback()
        );

        TaskUiStateCoordinator taskUiCoordinator = new TaskUiStateCoordinator(repository, settings, coordinator);
        assertNull(taskUiCoordinator.autoCopyTextEvent.getValue());

        taskUiCoordinator.checkAndAutoCopy("Hello World");
        assertEquals("Hello World", taskUiCoordinator.autoCopyTextEvent.getValue());

        taskUiCoordinator.consumeAutoCopyTextEvent();
        assertNull(taskUiCoordinator.autoCopyTextEvent.getValue());
    }

    @Test
    public void checkAndAutoCopy_whenDisabled_doesNotEmitCopyText() {
        Context testContext = createTestContext();
        TaskRepository repository = TaskRepository.getInstance(testContext);
        FakeSettingsManager settings = new FakeSettingsManager(testContext);
        settings.autoCopyEnabled = false;
        TaskExecutionCoordinator coordinator = new TaskExecutionCoordinator(
                new Application(),
                repository,
                new StubCompletionCallback()
        );

        TaskUiStateCoordinator taskUiCoordinator = new TaskUiStateCoordinator(repository, settings, coordinator);
        assertNull(taskUiCoordinator.autoCopyTextEvent.getValue());

        taskUiCoordinator.checkAndAutoCopy("Hello World");
        assertNull(taskUiCoordinator.autoCopyTextEvent.getValue());
    }
}
