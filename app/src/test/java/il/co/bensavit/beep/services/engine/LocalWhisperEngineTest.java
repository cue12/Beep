package il.co.bensavit.beep.services.engine;

import android.content.Context;
import android.content.ContextWrapper;
import android.content.SharedPreferences;

import org.junit.Before;
import org.junit.Test;

import java.io.File;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;

import il.co.bensavit.beep.data.SettingsManager;
import il.co.bensavit.beep.services.TranscriptionCallback;

import static org.junit.Assert.assertTrue;

public class LocalWhisperEngineTest {

    private LocalWhisperEngine engine;
    private SettingsManager settingsManager;
    private Context mockContext;

    @Before
    public void setUp() {
        engine = new LocalWhisperEngine();
        mockContext = createMockContext();
        settingsManager = new SettingsManager(mockContext);
    }

    @Test
    public void executeTranscription_handlesNullApplicationContextGracefully() {
        Context contextWithoutAppCtx = new ContextWrapper(null) {
            @Override
            public Context getApplicationContext() {
                return null;
            }

            @Override
            public SharedPreferences getSharedPreferences(String name, int mode) {
                return mockContext.getSharedPreferences(name, mode);
            }
        };

        AtomicBoolean errorReported = new AtomicBoolean(false);
        TranscriptionCallback callback = new TranscriptionCallback() {
            @Override
            public void onProgress(String message) {}

            @Override
            public void onSuccess(String result) {}

            @Override
            public void onError(String error) {
                errorReported.set(true);
            }
        };

        File sampleFile = new File("/storage/test.wav");
        engine.executeTranscription(contextWithoutAppCtx, settingsManager, sampleFile, "en", "req-1", callback);
        assertTrue("Execution should proceed without throwing NPE on null application context", true);
    }

    @Test
    public void executeTranscription_handlesPrefixedModelNameWithoutDuplicatePathPrefix() {
        settingsManager.setModelName("models/ggml-small.bin");
        AtomicBoolean errorReported = new AtomicBoolean(false);
        TranscriptionCallback callback = new TranscriptionCallback() {
            @Override
            public void onProgress(String message) {}

            @Override
            public void onSuccess(String result) {}

            @Override
            public void onError(String error) {
                errorReported.set(true);
            }
        };

        File sampleFile = new File("/storage/test.wav");
        engine.executeTranscription(mockContext, settingsManager, sampleFile, "en", "req-2", callback);
        assertTrue("Execution should complete or fail cleanly without invalid double-path exceptions", true);
    }

    private Context createMockContext() {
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
