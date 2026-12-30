package il.co.bensavit.beep.data;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.Looper;
import android.util.Log;

import androidx.annotation.NonNull;
import androidx.lifecycle.LiveData;
import androidx.lifecycle.MutableLiveData;
import androidx.security.crypto.EncryptedSharedPreferences;
import androidx.security.crypto.MasterKey;

import il.co.bensavit.beep.single.LocalWhisper;
import il.co.bensavit.beep.utils.AppLocaleManager;

/**
 * Single Source of Truth (SSOT) for application preferences and secure key configuration.
 * All preference mutations and persistent user configurations (e.g., selected model,
 * Gemini API key, summary toggles, sorting preferences) MUST be managed through this class.
 * Presentation layers (ViewModels/Activities) should consume preference data via this SSOT
 * (including its reactive {@link LiveData} streams) rather than maintaining duplicate local mutable fields.
 *
 * <p><b>Architecture Metadata:</b></p>
 * <ul>
 *   <li><b>Threading Model:</b> Multiple Threads / Thread-Safe - EncryptedSharedPreferences backed by thread-safe Android storage</li>
 *   <li><b>Singleton / Scope:</b> Application-Scoped (Instantiated via {@code App.getInstance().getSettingsManager()})</li>
 *   <li><b>Architectural Role:</b> Data Layer / Reactive Encrypted User Preferences (SSOT)</li>
 *   <li><b>Statefulness:</b> Stateful (Wraps SharedPreferences, EncryptedSharedPreferences, and LiveData mirrors)</li>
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
    private static final String KEY_SHIMMER_ENABLED = "shimmer_enabled";
    private static final String KEY_AUTO_COPY_ENABLED = "auto_copy_enabled";
    private static final String KEY_CONFIDENCE_COLORING_ENABLED = "confidence_coloring_enabled";
    private static final String KEY_TRANSCRIPTION_TIMEOUT_MINUTES = "transcription_timeout_minutes";
    public static final int DEFAULT_TIMEOUT_MINUTES = 10;

    private final Context appContext;
    private final SharedPreferences prefs;
    private SharedPreferences securePrefs;

    private final MutableLiveData<Boolean> _isGeminiSelected;
    public final LiveData<Boolean> isGeminiSelectedLiveData;

    private final MutableLiveData<String> _modelName;
    public final LiveData<String> modelNameLiveData;

    private final MutableLiveData<String> _geminiModelName;
    public final LiveData<String> geminiModelNameLiveData;

    private final MutableLiveData<String> _language;
    public final LiveData<String> languageLiveData;

    private final MutableLiveData<String> _uiLanguage;
    public final LiveData<String> uiLanguageLiveData;

    private final MutableLiveData<Boolean> _isSortTasksNewestFirst;
    public final LiveData<Boolean> isSortTasksNewestFirstLiveData;

    private final MutableLiveData<Boolean> _isGeminiSummaryEnabled;
    public final LiveData<Boolean> isGeminiSummaryEnabledLiveData;

    private final MutableLiveData<Boolean> _isVibrationEnabled;
    public final LiveData<Boolean> isVibrationEnabledLiveData;

    private final MutableLiveData<Boolean> _isShimmerEnabled;
    public final LiveData<Boolean> isShimmerEnabledLiveData;

    private final MutableLiveData<Boolean> _isAutoCopyEnabled;
    public final LiveData<Boolean> isAutoCopyEnabledLiveData;

    private final MutableLiveData<Boolean> _isConfidenceColoringEnabled;
    public final LiveData<Boolean> isConfidenceColoringEnabledLiveData;

    private final MutableLiveData<Integer> _transcriptionTimeoutMinutes;
    public final LiveData<Integer> transcriptionTimeoutMinutesLiveData;

    private final MutableLiveData<Boolean> _isBareState;
    public final LiveData<Boolean> isBareStateLiveData;

    private final MutableLiveData<Boolean> _isGeminiKeyConfigured;
    public final LiveData<Boolean> isGeminiKeyConfiguredLiveData;

    public SettingsManager(Context context) {
        this.appContext = context.getApplicationContext();
        this.prefs = appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
        migrateLegacyPreferences();

        this._isGeminiSelected = new MutableLiveData<>(isGeminiSelected());
        this.isGeminiSelectedLiveData = this._isGeminiSelected;

        this._modelName = new MutableLiveData<>(getModelName());
        this.modelNameLiveData = this._modelName;

        this._geminiModelName = new MutableLiveData<>(getGeminiModelName());
        this.geminiModelNameLiveData = this._geminiModelName;

        this._language = new MutableLiveData<>(getLanguage());
        this.languageLiveData = this._language;

        this._uiLanguage = new MutableLiveData<>(getUiLanguage());
        this.uiLanguageLiveData = this._uiLanguage;

        this._isSortTasksNewestFirst = new MutableLiveData<>(isSortTasksNewestFirst());
        this.isSortTasksNewestFirstLiveData = this._isSortTasksNewestFirst;

        this._isGeminiSummaryEnabled = new MutableLiveData<>(isGeminiSummaryEnabled());
        this.isGeminiSummaryEnabledLiveData = this._isGeminiSummaryEnabled;

        this._isVibrationEnabled = new MutableLiveData<>(isVibrationEnabled());
        this.isVibrationEnabledLiveData = this._isVibrationEnabled;

        this._isShimmerEnabled = new MutableLiveData<>(isShimmerEnabled());
        this.isShimmerEnabledLiveData = this._isShimmerEnabled;

        this._isAutoCopyEnabled = new MutableLiveData<>(isAutoCopyEnabled());
        this.isAutoCopyEnabledLiveData = this._isAutoCopyEnabled;

        this._isConfidenceColoringEnabled = new MutableLiveData<>(isConfidenceColoringEnabled());
        this.isConfidenceColoringEnabledLiveData = this._isConfidenceColoringEnabled;

        this._transcriptionTimeoutMinutes = new MutableLiveData<>(getTranscriptionTimeoutMinutes());
        this.transcriptionTimeoutMinutesLiveData = this._transcriptionTimeoutMinutes;

        this._isBareState = new MutableLiveData<>(isBareState());
        this.isBareStateLiveData = this._isBareState;

        this._isGeminiKeyConfigured = new MutableLiveData<>(isGeminiKeyConfigured());
        this.isGeminiKeyConfiguredLiveData = this._isGeminiKeyConfigured;
    }

    private <T> void publish(@NonNull MutableLiveData<T> liveData, T value) {
        try {
            Looper mainLooper = Looper.getMainLooper();
            if (mainLooper != null && Looper.myLooper() == mainLooper) {
                liveData.setValue(value);
            } else {
                liveData.postValue(value);
            }
        } catch (Throwable e) {
            try {
                Log.w(TAG, "Failed to publish LiveData update", e);
            } catch (Throwable ignored) {
                // Android Log unmocked in JVM unit tests
            }
        }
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

                SharedPreferences encrypted = EncryptedSharedPreferences.create(
                        appContext,
                        SECURE_PREFS_NAME,
                        masterKey,
                        EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
                        EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM
                );
                encrypted.edit().putString("__test_crypto__", "1").commit();
                if (!"1".equals(encrypted.getString("__test_crypto__", null))) {
                    throw new IllegalStateException("EncryptedSharedPreferences test read/write failed");
                }
                encrypted.edit().remove("__test_crypto__").commit();
                securePrefs = encrypted;
            } catch (Throwable e) {
                try {
                    Log.e(TAG, "Failed to initialize EncryptedSharedPreferences, falling back to standard prefs", e);
                } catch (Throwable ignored) {
                    // Logging may fail in pure JVM unit tests without android.util.Log.
                }
                securePrefs = prefs;
            }
        }
        return securePrefs;
    }

    public boolean isBareState() {
        boolean isGemini = isGeminiSelected();
        if (isGemini) {
            String key = getGeminiApiKey();
            return key == null || key.trim().isEmpty();
        } else {
            String modelName = getModelName();
            if (modelName == null || modelName.trim().isEmpty()) {
                return true;
            }
            if (LocalWhisper.INSTANCE.isInitialized()) {
                return false;
            }
            if (appContext != null) {
                return !ModelRepository.verifyModel(appContext, modelName);
            }
            return true;
        }
    }

    public void updateBareState() {
        publish(_isBareState, isBareState());
    }

    public boolean isGeminiSelected() {
        return prefs.getBoolean(KEY_IS_GEMINI, false);
    }

    public void setGeminiSelected(boolean selected) {
        prefs.edit().putBoolean(KEY_IS_GEMINI, selected).apply();
        publish(_isGeminiSelected, selected);
        updateBareState();
    }

    public String getModelName() {
        return prefs.getString(KEY_MODEL_NAME, "ggml-base.bin");
    }

    public void setModelName(String modelName) {
        prefs.edit().putString(KEY_MODEL_NAME, modelName).apply();
        publish(_modelName, modelName);
        updateBareState();
    }

    public String getGeminiModelName() {
        return prefs.getString(KEY_GEMINI_MODEL_NAME, "auto");
    }

    public void setGeminiModelName(String modelName) {
        prefs.edit().putString(KEY_GEMINI_MODEL_NAME, modelName).apply();
        publish(_geminiModelName, modelName);
    }

    public String getGeminiApiKey() {
        SharedPreferences secure = getSecurePrefs();
        String secureKey = secure.getString(KEY_GEMINI_API_KEY, null);

        if (secureKey != null) {
            return secureKey;
        }

        // Migration from legacy unencrypted SharedPreferences if exists
        if (!secure.equals(prefs) && prefs.contains(KEY_GEMINI_API_KEY)) {
            String legacyKey = prefs.getString(KEY_GEMINI_API_KEY, "");
            if (!legacyKey.isEmpty()) {
                secure.edit().putString(KEY_GEMINI_API_KEY, legacyKey).apply();
            }
            prefs.edit().remove(KEY_GEMINI_API_KEY).apply();
            return legacyKey;
        }

        return "";
    }

    public boolean isGeminiKeyConfigured() {
        String key = getGeminiApiKey();
        return key != null && !key.trim().isEmpty();
    }

    public void setGeminiApiKey(String key) {
        String cleanKey = key != null ? key : "";
        SharedPreferences secure = getSecurePrefs();
        secure.edit().putString(KEY_GEMINI_API_KEY, cleanKey).apply();
        // Remove from legacy unencrypted prefs if present
        if (!secure.equals(prefs) && prefs.contains(KEY_GEMINI_API_KEY)) {
            prefs.edit().remove(KEY_GEMINI_API_KEY).apply();
        }
        publish(_isGeminiKeyConfigured, !cleanKey.trim().isEmpty());
        updateBareState();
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
        publish(_language, language);
    }

    public String getUiLanguage() {
        return AppLocaleManager.getCurrentLocaleTag(appContext);
    }

    public void setUiLanguage(String languageTag) {
        String normalized = AppLocaleManager.normalizeLanguageTag(languageTag);
        AppLocaleManager.applyLocale(appContext, normalized);
        publish(_uiLanguage, getUiLanguage());
    }

    public boolean isSortTasksNewestFirst() {
        return prefs.getBoolean(KEY_SORT_TASKS_NEWEST_FIRST, true);
    }

    public void setSortTasksNewestFirst(boolean newestFirst) {
        prefs.edit().putBoolean(KEY_SORT_TASKS_NEWEST_FIRST, newestFirst).apply();
        publish(_isSortTasksNewestFirst, newestFirst);
    }

    public boolean isGeminiSummaryEnabled() {
        return prefs.getBoolean(KEY_GEMINI_SUMMARY_ENABLED, true);
    }

    public void setGeminiSummaryEnabled(boolean enabled) {
        prefs.edit().putBoolean(KEY_GEMINI_SUMMARY_ENABLED, enabled).apply();
        publish(_isGeminiSummaryEnabled, enabled);
    }

    public boolean isVibrationEnabled() {
        return prefs.getBoolean(KEY_VIBRATION_ENABLED, true);
    }

    public void setVibrationEnabled(boolean enabled) {
        prefs.edit().putBoolean(KEY_VIBRATION_ENABLED, enabled).apply();
        publish(_isVibrationEnabled, enabled);
    }

    public boolean isShimmerEnabled() {
        return prefs.getBoolean(KEY_SHIMMER_ENABLED, true);
    }

    public void setShimmerEnabled(boolean enabled) {
        prefs.edit().putBoolean(KEY_SHIMMER_ENABLED, enabled).apply();
        publish(_isShimmerEnabled, enabled);
    }

    public boolean isAutoCopyEnabled() {
        return prefs.getBoolean(KEY_AUTO_COPY_ENABLED, false);
    }

    public void setAutoCopyEnabled(boolean enabled) {
        prefs.edit().putBoolean(KEY_AUTO_COPY_ENABLED, enabled).apply();
        publish(_isAutoCopyEnabled, enabled);
    }

    public boolean isConfidenceColoringEnabled() {
        return prefs.getBoolean(KEY_CONFIDENCE_COLORING_ENABLED, true);
    }

    public void setConfidenceColoringEnabled(boolean enabled) {
        prefs.edit().putBoolean(KEY_CONFIDENCE_COLORING_ENABLED, enabled).apply();
        publish(_isConfidenceColoringEnabled, enabled);
    }

    public int getTranscriptionTimeoutMinutes() {
        return prefs.getInt(KEY_TRANSCRIPTION_TIMEOUT_MINUTES, DEFAULT_TIMEOUT_MINUTES);
    }

    public void setTranscriptionTimeoutMinutes(int minutes) {
        prefs.edit().putInt(KEY_TRANSCRIPTION_TIMEOUT_MINUTES, minutes).apply();
        publish(_transcriptionTimeoutMinutes, minutes);
    }
}
