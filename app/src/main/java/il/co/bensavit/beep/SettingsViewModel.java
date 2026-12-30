package il.co.bensavit.beep;

import android.app.Application;
import android.os.Handler;
import android.os.Looper;

import androidx.annotation.Keep;
import androidx.annotation.MainThread;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.os.HandlerCompat;
import androidx.lifecycle.AndroidViewModel;
import androidx.lifecycle.LiveData;
import androidx.lifecycle.MutableLiveData;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;

import il.co.bensavit.beep.app.App;
import il.co.bensavit.beep.data.SettingsManager;
import il.co.bensavit.beep.data.TaskRepository;
import il.co.bensavit.beep.services.GeminiService;
import il.co.bensavit.beep.services.gemini.GeminiModelCatalog;
import il.co.bensavit.beep.utils.AppLocaleManager;
import il.co.bensavit.beep.utils.Logger;

/**
 * Activity-scoped ViewModel responsible for user preferences, onboarding tutorial state,
 * and Google Gemini API configuration / remote model discovery.
 *
 * <p>Consumes and mutates persistent settings via the reactive {@link SettingsManager} SSOT
 * so all screens and ViewModels remain automatically synchronized without duplicate state.</p>

 * <p><b>Architecture Metadata:</b></p>
 * <ul>
 *   <li><b>Threading Model:</b> Main Thread (UI Thread / State Owner) - Dispatches Gemini API requests asynchronously</li>
 *   <li><b>Singleton / Scope:</b> ViewModel-Scoped (Activity ViewModel store scope)</li>
 *   <li><b>Architectural Role:</b> Presentation ViewModel / Settings &amp; Gemini Configuration State Holder</li>
 *   <li><b>Statefulness:</b> Stateful (Holds transient Gemini model fetch state and exposes SettingsManager LiveData)</li>
 * </ul>
 */
@Keep
public class SettingsViewModel extends AndroidViewModel {

    private static final String TAG = "SettingsViewModel";

    interface ModelFetcher {
        void fetch(String apiKey, Consumer<List<String>> onSuccess, Consumer<String> onError);
    }

    private final SettingsManager settingsManager;
    private final ModelFetcher modelFetcher;
    private final BooleanSupplier baseLockSupplier;
    @Nullable
    private volatile BooleanSupplier additionalLockChecker;
    @Nullable
    private volatile BooleanSupplier offlineModelLockChecker;

    public final LiveData<Boolean> isGeminiSelected;
    public final LiveData<String> currentModelName;
    public final LiveData<String> geminiModelName;
    public final LiveData<String> language;
    public final LiveData<String> uiLanguage;
    public final LiveData<Boolean> isSortTasksNewestFirst;
    public final LiveData<Boolean> isGeminiSummaryEnabled;
    public final LiveData<Boolean> isVibrationEnabledLiveData;
    public final LiveData<Boolean> isShimmerEnabledLiveData;
    public final LiveData<Boolean> isAutoCopyEnabledLiveData;
    public final LiveData<Boolean> isConfidenceColoringEnabledLiveData;
    public final LiveData<Integer> transcriptionTimeoutMinutes;
    public final LiveData<Boolean> isBareState;
    public final LiveData<Boolean> isGeminiKeyConfigured;

    private final MutableLiveData<List<String>> _geminiModels = new MutableLiveData<>(new ArrayList<>());
    public final LiveData<List<String>> geminiModels = _geminiModels;

    private final MutableLiveData<Boolean> _isFetchingGeminiModels = new MutableLiveData<>(false);
    public final LiveData<Boolean> isFetchingGeminiModels = _isFetchingGeminiModels;

    private final AtomicLong fetchGeneration = new AtomicLong();
    private volatile Handler mainHandler;

    public SettingsViewModel(@NonNull Application application) {
        this(
                application,
                ((App) application).getSettingsManager(),
                GeminiService.INSTANCE::fetchGeminiModels,
                () -> TaskRepository.getInstance(application).hasRunningTask()
        );
    }

    SettingsViewModel(
            @NonNull Application application,
            @NonNull SettingsManager settingsManager,
            @NonNull ModelFetcher modelFetcher
    ) {
        this(application, settingsManager, modelFetcher, () -> false);
    }

    SettingsViewModel(
            @NonNull Application application,
            @NonNull SettingsManager settingsManager,
            @NonNull ModelFetcher modelFetcher,
            @NonNull BooleanSupplier baseLockSupplier
    ) {
        super(application);
        this.settingsManager = settingsManager;
        this.modelFetcher = modelFetcher;
        this.baseLockSupplier = baseLockSupplier;

        this.isGeminiSelected = settingsManager.isGeminiSelectedLiveData;
        this.currentModelName = settingsManager.modelNameLiveData;
        this.geminiModelName = settingsManager.geminiModelNameLiveData;
        this.language = settingsManager.languageLiveData;
        this.uiLanguage = settingsManager.uiLanguageLiveData;
        this.isSortTasksNewestFirst = settingsManager.isSortTasksNewestFirstLiveData;
        this.isGeminiSummaryEnabled = settingsManager.isGeminiSummaryEnabledLiveData;
        this.isVibrationEnabledLiveData = settingsManager.isVibrationEnabledLiveData;
        this.isShimmerEnabledLiveData = settingsManager.isShimmerEnabledLiveData;
        this.isAutoCopyEnabledLiveData = settingsManager.isAutoCopyEnabledLiveData;
        this.isConfidenceColoringEnabledLiveData = settingsManager.isConfidenceColoringEnabledLiveData;
        this.transcriptionTimeoutMinutes = settingsManager.transcriptionTimeoutMinutesLiveData;
        this.isBareState = settingsManager.isBareStateLiveData;
        this.isGeminiKeyConfigured = settingsManager.isGeminiKeyConfiguredLiveData;

        String apiKey = settingsManager.getGeminiApiKey();
        if (!apiKey.trim().isEmpty()) {
            fetchGeminiModels();
        }
    }

    public void setAdditionalLockChecker(@Nullable BooleanSupplier additionalLockChecker) {
        this.additionalLockChecker = additionalLockChecker;
    }

    /**
     * Lock checker dedicated to changes of the global offline model (offline transaction or share event active).
     * Kept separate from the general configuration lock so it does not leak into unrelated settings.
     */
    public void setOfflineModelLockChecker(@Nullable BooleanSupplier offlineModelLockChecker) {
        this.offlineModelLockChecker = offlineModelLockChecker;
    }

    public boolean isOfflineModelChangeLocked() {
        if (isConfigurationLocked()) {
            return true;
        }
        BooleanSupplier offlineLock = offlineModelLockChecker;
        return offlineLock != null && offlineLock.getAsBoolean();
    }

    public boolean isConfigurationLocked() {
        if (baseLockSupplier.getAsBoolean()) {
            return true;
        }
        BooleanSupplier extra = additionalLockChecker;
        return extra != null && extra.getAsBoolean();
    }

    public boolean isGeminiSelectedValue() {
        return Boolean.TRUE.equals(isGeminiSelected.getValue());
    }

    public boolean isBareState() {
        return settingsManager.isBareState();
    }

    public void setGeminiSelected(boolean selected) {
        settingsManager.setGeminiSelected(selected);
    }

    public String getCurrentModelName() {
        return settingsManager.getModelName();
    }

    /**
     * Updates the selected local Whisper model unless offline model changes are locked.
     *
     * @return {@code true} if the global model was updated, {@code false} if the change was blocked by the offline-model lock.
     */
    public boolean setCurrentModelName(String modelName) {
        if (isOfflineModelChangeLocked()) {
            return false;
        }
        settingsManager.setModelName(modelName);
        return true;
    }

    public String getGeminiApiKey() {
        return settingsManager.getGeminiApiKey();
    }

    @MainThread
    public void setGeminiApiKey(String key) {
        String cleanKey = key != null ? key.trim() : "";
        fetchGeneration.incrementAndGet();
        settingsManager.setGeminiApiKey(cleanKey);
        _geminiModels.setValue(Collections.emptyList());
        if (!cleanKey.isEmpty()) {
            fetchGeminiModels();
        } else {
            _isFetchingGeminiModels.setValue(false);
        }
    }

    @MainThread
    public void fetchGeminiModels() {
        String apiKey = getGeminiApiKey().trim();
        if (apiKey.isEmpty()) return;

        long generation = fetchGeneration.incrementAndGet();
        _isFetchingGeminiModels.setValue(true);
        modelFetcher.fetch(apiKey, models -> {
            if (fetchGeneration.get() != generation) return;
            List<String> selectable = GeminiModelCatalog.INSTANCE.getSelectableModelIds(models);
            runOnMainThread(() -> {
                if (fetchGeneration.get() != generation) return;
                _geminiModels.setValue(selectable);
                _isFetchingGeminiModels.setValue(false);
            });
        }, error -> runOnMainThread(() -> {
            if (fetchGeneration.get() != generation) return;
            Logger.e(TAG, "Failed to fetch Gemini models: " + error);
            _isFetchingGeminiModels.setValue(false);
        }));
    }

    private void runOnMainThread(Runnable action) {
        Looper mainLooper = Looper.getMainLooper();
        if (mainLooper != null && Looper.myLooper() != mainLooper) {
            Handler handler = mainHandler;
            if (handler == null || handler.getLooper() != mainLooper) {
                handler = HandlerCompat.createAsync(mainLooper);
                mainHandler = handler;
            }
            handler.post(action);
        } else {
            action.run();
        }
    }

    @Override
    protected void onCleared() {
        additionalLockChecker = null;
        offlineModelLockChecker = null;
        fetchGeneration.incrementAndGet();
        Handler handler = mainHandler;
        if (handler != null) {
            handler.removeCallbacksAndMessages(null);
        }
        super.onCleared();
    }

    public String getGeminiModelName() {
        return settingsManager.getGeminiModelName();
    }

    public void setGeminiModel(String model) {
        settingsManager.setGeminiModelName(model);
    }

    public void testGeminiApiKey(String apiKey, Consumer<String> onSuccess, Consumer<String> onError) {
        GeminiService.INSTANCE.testApiKey(getApplication(), apiKey, onSuccess, onError);
    }

    public boolean isTutorialShown() {
        return settingsManager.isTutorialShown();
    }

    public void setTutorialShown(boolean shown) {
        if (!shown && isConfigurationLocked()) {
            return;
        }
        settingsManager.setTutorialShown(shown);
    }

    public String getLanguage() {
        return settingsManager.getLanguage();
    }

    public void setLanguage(String languageCode) {
        settingsManager.setLanguage(languageCode);
    }

    public String getUiLanguage() {
        return settingsManager.getUiLanguage();
    }

    public void setUiLanguage(String languageTag) {
        if (isConfigurationLocked()) {
            return;
        }
        settingsManager.setUiLanguage(languageTag);
    }

    public List<AppLocaleManager.AppLocale> getSupportedUiLocales(@NonNull android.content.Context context) {
        return AppLocaleManager.getSupportedLocales(context);
    }

    public boolean isSortTasksNewestFirst() {
        return !Boolean.FALSE.equals(isSortTasksNewestFirst.getValue());
    }

    public void setSortTasksNewestFirst(boolean newestFirst) {
        settingsManager.setSortTasksNewestFirst(newestFirst);
    }

    public boolean isGeminiSummaryEnabled() {
        return settingsManager.isGeminiSummaryEnabled();
    }

    public void setGeminiSummaryEnabled(boolean enabled) {
        settingsManager.setGeminiSummaryEnabled(enabled);
    }

    public boolean isVibrationEnabled() {
        return settingsManager.isVibrationEnabled();
    }

    public void setVibrationEnabled(boolean enabled) {
        settingsManager.setVibrationEnabled(enabled);
    }

    public boolean isShimmerEnabled() {
        return settingsManager.isShimmerEnabled();
    }

    public void setShimmerEnabled(boolean enabled) {
        settingsManager.setShimmerEnabled(enabled);
    }

    public boolean isAutoCopyEnabled() {
        return settingsManager.isAutoCopyEnabled();
    }

    public void setAutoCopyEnabled(boolean enabled) {
        settingsManager.setAutoCopyEnabled(enabled);
    }

    public boolean isConfidenceColoringEnabled() {
        return settingsManager.isConfidenceColoringEnabled();
    }

    public void setConfidenceColoringEnabled(boolean enabled) {
        settingsManager.setConfidenceColoringEnabled(enabled);
    }

    public int getTranscriptionTimeoutMinutes() {
        return settingsManager.getTranscriptionTimeoutMinutes();
    }

    public void setTranscriptionTimeoutMinutes(int minutes) {
        settingsManager.setTranscriptionTimeoutMinutes(minutes);
    }
}
