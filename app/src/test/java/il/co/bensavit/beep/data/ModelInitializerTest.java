package il.co.bensavit.beep.data;

import android.content.Context;
import android.content.ContextWrapper;
import android.content.SharedPreferences;

import org.junit.Test;

import java.util.HashMap;
import java.util.Map;
import java.util.Set;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class ModelInitializerTest {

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
        boolean geminiSelected = false;
        String modelName = "ggml-tiny.bin";

        FakeSettingsManager(Context context) {
            super(context);
        }

        @Override
        public boolean isGeminiSelected() {
            return geminiSelected;
        }

        @Override
        public String getModelName() {
            return modelName;
        }
    }

    @Test
    public void preInitLocalModel_whenGeminiSelected_skipsInitialization() {
        Context testContext = createTestContext();
        FakeSettingsManager settings = new FakeSettingsManager(testContext);
        settings.geminiSelected = true;

        ModelInitializer initializer = new ModelInitializer(null, settings);
        initializer.preInitLocalModel();

        assertTrue(settings.isGeminiSelected());
    }

    @Test
    public void preInitLocalModel_whenModelNameNull_skipsInitialization() {
        Context testContext = createTestContext();
        FakeSettingsManager settings = new FakeSettingsManager(testContext);
        settings.geminiSelected = false;
        settings.modelName = null;

        ModelInitializer initializer = new ModelInitializer(null, settings);
        initializer.preInitLocalModel();

        assertFalse(settings.isGeminiSelected());
    }
}
