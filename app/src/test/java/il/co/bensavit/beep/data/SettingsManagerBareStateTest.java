package il.co.bensavit.beep.data;

import android.content.Context;
import android.content.ContextWrapper;
import android.content.SharedPreferences;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class SettingsManagerBareStateTest {

    @Rule
    public TemporaryFolder tempFolder = new TemporaryFolder();

    private Context createTestContext() {
        File filesDir = tempFolder.getRoot();
        Map<String, SharedPreferences> prefsMap = new HashMap<>();

        return new ContextWrapper(null) {
            @Override
            public Context getApplicationContext() {
                return this;
            }

            @Override
            public String getPackageName() {
                return "il.co.bensavit.beep";
            }

            @Override
            public File getFilesDir() {
                return filesDir;
            }

            @Override
            public SharedPreferences getSharedPreferences(String name, int mode) {
                return prefsMap.computeIfAbsent(name, k -> new SharedPreferences() {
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
                    public Editor edit() {
                        return new Editor() {
                            @Override public Editor putString(String key, String value) { map.put(key, value); return this; }
                            @Override public Editor putStringSet(String key, Set<String> values) { map.put(key, values); return this; }
                            @Override public Editor putInt(String key, int value) { map.put(key, value); return this; }
                            @Override public Editor putLong(String key, long value) { map.put(key, value); return this; }
                            @Override public Editor putFloat(String key, float value) { map.put(key, value); return this; }
                            @Override public Editor putBoolean(String key, boolean value) { map.put(key, value); return this; }
                            @Override public Editor remove(String key) { map.remove(key); return this; }
                            @Override public Editor clear() { map.clear(); return this; }
                            @Override public boolean commit() { return true; }
                            @Override public void apply() {}
                        };
                    }

                    @Override
                    public void registerOnSharedPreferenceChangeListener(OnSharedPreferenceChangeListener listener) {}

                    @Override
                    public void unregisterOnSharedPreferenceChangeListener(OnSharedPreferenceChangeListener listener) {}
                });
            }
        };
    }

    @Test
    public void isBareState_onlineMode_noApiKey_returnsTrue() {
        Context context = createTestContext();
        SettingsManager settings = new SettingsManager(context);
        settings.setGeminiSelected(true);
        settings.setGeminiApiKey("");

        assertTrue(settings.isBareState());
    }

    @Test
    public void isBareState_onlineMode_withApiKey_returnsFalse() {
        Context context = createTestContext();
        SettingsManager settings = new SettingsManager(context);
        settings.setGeminiSelected(true);
        settings.setGeminiApiKey("AIzaSyTestKey123");

        assertFalse(settings.isBareState());
    }

    @Test
    public void isBareState_offlineMode_noModelOnDisk_returnsTrue() {
        Context context = createTestContext();
        SettingsManager settings = new SettingsManager(context);
        settings.setGeminiSelected(false);

        assertTrue(settings.isBareState());
    }

    @Test
    public void isBareState_offlineMode_emptyModelName_returnsTrue() {
        Context context = createTestContext();
        SettingsManager settings = new SettingsManager(context);
        settings.setGeminiSelected(false);
        settings.setModelName("");

        assertTrue(settings.isBareState());
    }

    @Test
    public void isBareState_offlineMode_withModelOnDisk_returnsFalse() throws IOException {
        Context context = createTestContext();
        SettingsManager settings = new SettingsManager(context);
        settings.setGeminiSelected(false);
        String modelName = settings.getModelName();

        File modelsDir = new File(context.getFilesDir(), "models");
        assertTrue(modelsDir.mkdirs() || modelsDir.exists());
        File modelFile = new File(modelsDir, modelName);
        try (FileOutputStream os = new FileOutputStream(modelFile)) {
            os.write("dummy model content".getBytes(StandardCharsets.UTF_8));
        }

        assertFalse(settings.isBareState());
    }
}
