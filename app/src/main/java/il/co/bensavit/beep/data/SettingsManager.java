package il.co.bensavit.beep.data;

import android.content.Context;
import android.content.SharedPreferences;
import android.util.Log;

import androidx.security.crypto.EncryptedSharedPreferences;
import androidx.security.crypto.MasterKey;

/**
 * Single Source of Truth (SSOT) for application preferences and secure key configuration.
 * All preference mutations and persistent user configurations (e.g., selected model,
 * Gemini API key, summary toggles, sorting preferences) MUST be managed through this class.
 * Presentation layers (ViewModels/Activities) should consume preference data via this SSOT
 * rather than maintaining duplicate local mutable fields.
 *
 * <p><b>Architecture Metadata:</b></p>
 * <ul>
 *   <li><b>Threading Model:</b> Multiple Threads / Thread-Safe - EncryptedSharedPreferences backed by thread-safe Android storage</li>
 *   <li><b>Singleton / Scope:</b> Application-Scoped (Instantiated via `App.getInstance().getSettingsManager()`)</li>
 *   <li><b>Architectural Role:</b> Data Layer / Encrypted User Preferences (SSOT)</li>
 *   <li><b>Statefulness:</b> Stateful (Wraps SharedPreferences and EncryptedSharedPreferences)</li>
 * </ul>
 */
public class SettingsManager {
    private static final String TAG = "SettingsManager";
    private static final String PREFS_NAME = "BeepPrefs";
    private static final String SECURE_PREFS_NAME = "BeepSecurePrefs";

    private static final String KEY_MODEL_NAME = "model_name";
    private static final String KEY_GEMINI_MODEL_NAME = "gemini_model_name";
    private static final String KEY_IS_GEMINI = "is_gemini";
    private static final String KEY_GEMINI_API_KEY = "gemini_api_key";
    private static final String KEY_TUTORIAL_SHOWN = "tutorial_shown";
    private static final String KEY_LANGUAGE = "language";
    private static final String KEY_SORT_TASKS_NEWEST_FIRST = "sort_tasks_newest_first";
    private static final String KEY_GEMINI_SUMMARY_ENABLED = "gemini_summary_enabled";
    private static final String KEY_VIBRATION_ENABLED = "vibration_enabled";
    private static final String KEY_AUTO_COPY_ENABLED = "auto_copy_enabled";
    private static final String KEY_TRANSCRIPTION_TIMEOUT_MINUTES = "transcription_timeout_minutes";
    public static final int DEFAULT_TIMEOUT_MINUTES = 10;

    private final Context appContext;
    private final SharedPreferences prefs;
    private SharedPreferences securePrefs;

    public SettingsManager(Context context) {
        this.appContext = context.getApplicationContext();
        this.prefs = appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
        migrateLegacyPreferences();
    }

    private void migrateLegacyPreferences() {
        if (!prefs.contains(KEY_SORT_TASKS_NEWEST_FIRST)) {
            SharedPreferences legacyUiPrefs = appContext.getSharedPreferences("beep_ui_prefs", Context.MODE_PRIVATE);
            if (legacyUiPrefs.contains(KEY_SORT_TASKS_NEWEST_FIRST)) {
                boolean val = legacyUiPrefs.getBoolean(KEY_SORT_TASKS_NEWEST_FIRST, true);
                prefs.edit().putBoolean(KEY_SORT_TASKS_NEWEST_FIRST, val).apply();
                legacyUiPrefs.edit().remove(KEY_SORT_TASKS_NEWEST_FIRST).apply();
            }
        }
    }

    private synchronized SharedPreferences getSecurePrefs() {
        if (securePrefs == null) {
            try {
                MasterKey masterKey = new MasterKey.Builder(appContext)
                        .setKeyScheme(MasterKey.KeyScheme.AES256_GCM)
                        .build();

                securePrefs = EncryptedSharedPreferences.create(
                        appContext,
                        SECURE_PREFS_NAME,
                        masterKey,
                        EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
                        EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM
                );
            } catch (Exception e) {
                Log.e(TAG, "Failed to initialize EncryptedSharedPreferences, falling back to standard prefs", e);
                return prefs;
            }
        }
        return securePrefs;
    }

    public boolean isGeminiSelected() {
        return prefs.getBoolean(KEY_IS_GEMINI, false);
    }

    public void setGeminiSelected(boolean selected) {
        prefs.edit().putBoolean(KEY_IS_GEMINI, selected).apply();
    }

    public String getModelName() {
        return prefs.getString(KEY_MODEL_NAME, "ggml-base.bin");
    }

    public void setModelName(String modelName) {
        prefs.edit().putString(KEY_MODEL_NAME, modelName).apply();
    }

    public String getGeminiModelName() {
        return prefs.getString(KEY_GEMINI_MODEL_NAME, "auto");
    }

    public void setGeminiModelName(String modelName) {
        prefs.edit().putString(KEY_GEMINI_MODEL_NAME, modelName).apply();
    }

    public String getGeminiApiKey() {
        SharedPreferences secure = getSecurePrefs();
        String secureKey = secure.getString(KEY_GEMINI_API_KEY, null);

        if (secureKey != null) {
            return secureKey;
        }

        // Migration from legacy unencrypted SharedPreferences if exists
        if (prefs.contains(KEY_GEMINI_API_KEY)) {
            String legacyKey = prefs.getString(KEY_GEMINI_API_KEY, "");
            if (!legacyKey.isEmpty()) {
                secure.edit().putString(KEY_GEMINI_API_KEY, legacyKey).apply();
            }
            prefs.edit().remove(KEY_GEMINI_API_KEY).apply();
            return legacyKey;
        }

        return "";
    }

    public void setGeminiApiKey(String key) {
        getSecurePrefs().edit().putString(KEY_GEMINI_API_KEY, key != null ? key : "").apply();
        // Remove from legacy unencrypted prefs if present
        if (prefs.contains(KEY_GEMINI_API_KEY)) {
            prefs.edit().remove(KEY_GEMINI_API_KEY).apply();
        }
    }

    public boolean isTutorialShown() {
        return prefs.getBoolean(KEY_TUTORIAL_SHOWN, false);
    }

    public void setTutorialShown(boolean shown) {
        prefs.edit().putBoolean(KEY_TUTORIAL_SHOWN, shown).apply();
    }

    public String getLanguage() {
        return prefs.getString(KEY_LANGUAGE, "auto");
    }

    public void setLanguage(String language) {
        prefs.edit().putString(KEY_LANGUAGE, language).apply();
    }

    public boolean isSortTasksNewestFirst() {
        return prefs.getBoolean(KEY_SORT_TASKS_NEWEST_FIRST, true);
    }

    public void setSortTasksNewestFirst(boolean newestFirst) {
        prefs.edit().putBoolean(KEY_SORT_TASKS_NEWEST_FIRST, newestFirst).apply();
    }

    public boolean isGeminiSummaryEnabled() {
        return prefs.getBoolean(KEY_GEMINI_SUMMARY_ENABLED, true);
    }

    public void setGeminiSummaryEnabled(boolean enabled) {
        prefs.edit().putBoolean(KEY_GEMINI_SUMMARY_ENABLED, enabled).apply();
    }

    public boolean isVibrationEnabled() {
        return prefs.getBoolean(KEY_VIBRATION_ENABLED, true);
    }

    public void setVibrationEnabled(boolean enabled) {
        prefs.edit().putBoolean(KEY_VIBRATION_ENABLED, enabled).apply();
    }

    public boolean isAutoCopyEnabled() {
        return prefs.getBoolean(KEY_AUTO_COPY_ENABLED, false);
    }

    public void setAutoCopyEnabled(boolean enabled) {
        prefs.edit().putBoolean(KEY_AUTO_COPY_ENABLED, enabled).apply();
    }

    public int getTranscriptionTimeoutMinutes() {
        return prefs.getInt(KEY_TRANSCRIPTION_TIMEOUT_MINUTES, DEFAULT_TIMEOUT_MINUTES);
    }

    public void setTranscriptionTimeoutMinutes(int minutes) {
        prefs.edit().putInt(KEY_TRANSCRIPTION_TIMEOUT_MINUTES, minutes).apply();
    }
}
