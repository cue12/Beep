package il.co.bensavit.beep;

import android.app.Application;

import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;
import org.robolectric.shadows.ShadowLooper;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;

import il.co.bensavit.beep.data.SettingsManager;
import il.co.bensavit.beep.ui.anim.ShimmerDrawable;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

@RunWith(RobolectricTestRunner.class)
@Config(application = Application.class)
public class SettingsViewModelTest {

    private static final class PendingFetch {
        final String apiKey;
        final Consumer<List<String>> onSuccess;
        final Consumer<String> onError;

        PendingFetch(String apiKey, Consumer<List<String>> onSuccess, Consumer<String> onError) {
            this.apiKey = apiKey;
            this.onSuccess = onSuccess;
            this.onError = onError;
        }
    }

    private Application application;
    private SettingsManager settingsManager;
    private List<PendingFetch> fetches;
    private SettingsViewModel viewModel;

    @Before
    public void setUp() {
        application = RuntimeEnvironment.getApplication();
        settingsManager = new SettingsManager(application);
        ShimmerDrawable.setGlobalEnabled(true);
        ShimmerDrawable.setGlobalProgress(0f);
        settingsManager.setGeminiApiKey("");
        fetches = new ArrayList<>();
        viewModel = new SettingsViewModel(
                application,
                settingsManager,
                (key, onSuccess, onError) -> fetches.add(new PendingFetch(key, onSuccess, onError)));
        viewModel.isShimmerEnabledLiveData.observeForever(enabled ->
                ShimmerDrawable.setGlobalEnabled(Boolean.TRUE.equals(enabled)));
    }

    @Test
    public void setGeminiApiKey_whitespaceOnly_storesEmptyAndDoesNotFetch() {
        viewModel.setGeminiApiKey("   ");
        ShadowLooper.idleMainLooper();

        assertEquals("", settingsManager.getGeminiApiKey());
        assertTrue(fetches.isEmpty());
        assertEquals(Collections.emptyList(), viewModel.geminiModels.getValue());
        assertFalse(Boolean.TRUE.equals(viewModel.isFetchingGeminiModels.getValue()));

        viewModel.fetchGeminiModels();
        assertTrue(fetches.isEmpty());
    }

    @Test
    public void setGeminiApiKey_clearedDuringInFlightFetch_ignoresStaleCallbackAndResetsFetching() {
        viewModel.setGeminiApiKey("  key-a  ");
        ShadowLooper.idleMainLooper();

        assertEquals("key-a", settingsManager.getGeminiApiKey());
        assertEquals(1, fetches.size());
        assertTrue(Boolean.TRUE.equals(viewModel.isFetchingGeminiModels.getValue()));

        viewModel.setGeminiApiKey("");
        ShadowLooper.idleMainLooper();

        assertFalse(Boolean.TRUE.equals(viewModel.isFetchingGeminiModels.getValue()));
        assertEquals(Collections.emptyList(), viewModel.geminiModels.getValue());

        // Late callback from cleared key must be ignored
        fetches.get(0).onSuccess.accept(Collections.singletonList("gemini-2.5-flash"));
        ShadowLooper.idleMainLooper();

        assertEquals(Collections.emptyList(), viewModel.geminiModels.getValue());
    }

    @Test
    public void setGeminiApiKey_replacedDuringInFlightFetch_ignoresOldKeyAndClearsOnFailure() {
        viewModel.setGeminiApiKey("key-a");
        ShadowLooper.idleMainLooper();
        fetches.get(0).onSuccess.accept(Collections.singletonList("gemini-2.0-flash"));
        ShadowLooper.idleMainLooper();
        assertEquals(Collections.singletonList("gemini-2.0-flash"), viewModel.geminiModels.getValue());

        viewModel.setGeminiApiKey("key-b");
        ShadowLooper.idleMainLooper();
        assertEquals(Collections.emptyList(), viewModel.geminiModels.getValue());
        assertEquals(2, fetches.size());

        // Late callback for key-a is ignored
        fetches.get(0).onSuccess.accept(Collections.singletonList("gemini-1.5-flash"));
        ShadowLooper.idleMainLooper();
        assertEquals(Collections.emptyList(), viewModel.geminiModels.getValue());

        // Failure for key-b keeps models empty and clears fetching flag
        fetches.get(1).onError.accept("Invalid key");
        ShadowLooper.idleMainLooper();
        assertEquals(Collections.emptyList(), viewModel.geminiModels.getValue());
        assertFalse(Boolean.TRUE.equals(viewModel.isFetchingGeminiModels.getValue()));
    }

    @Test
    public void setGeminiApiKey_clearedThenSetBeforeIdle_keepsFetchingTrue() {
        viewModel.setGeminiApiKey("");
        viewModel.setGeminiApiKey("key-b");
        ShadowLooper.idleMainLooper();

        assertEquals(1, fetches.size());
        assertEquals("key-b", fetches.get(0).apiKey);
        assertTrue(Boolean.TRUE.equals(viewModel.isFetchingGeminiModels.getValue()));
    }

    @Test
    public void setGeminiApiKey_replacedDuringInFlightFetch_ignoresStaleError() {
        viewModel.setGeminiApiKey("key-a");
        viewModel.setGeminiApiKey("key-b");
        ShadowLooper.idleMainLooper();

        assertEquals(2, fetches.size());
        assertTrue(Boolean.TRUE.equals(viewModel.isFetchingGeminiModels.getValue()));

        fetches.get(0).onError.accept("Stale failure");
        ShadowLooper.idleMainLooper();

        assertTrue(Boolean.TRUE.equals(viewModel.isFetchingGeminiModels.getValue()));
        assertEquals(Collections.emptyList(), viewModel.geminiModels.getValue());
    }

    @Test
    public void fetchGeminiModels_offMainThreadSuccess_updatesLiveDataAfterIdle() throws Throwable {
        viewModel.setGeminiApiKey("key-a");
        assertEquals(1, fetches.size());

        runOffMainThread(() -> fetches.get(0).onSuccess.accept(Collections.singletonList("gemini-2.5-flash")));

        assertTrue(Boolean.TRUE.equals(viewModel.isFetchingGeminiModels.getValue()));
        assertEquals(Collections.emptyList(), viewModel.geminiModels.getValue());

        ShadowLooper.idleMainLooper();

        assertEquals(Collections.singletonList("gemini-2.5-flash"), viewModel.geminiModels.getValue());
        assertFalse(Boolean.TRUE.equals(viewModel.isFetchingGeminiModels.getValue()));
    }

    @Test
    public void fetchGeminiModels_offMainThreadSuccessQueuedBeforeKeyChange_isIgnored() throws Throwable {
        viewModel.setGeminiApiKey("key-a");
        assertEquals(1, fetches.size());

        runOffMainThread(() -> fetches.get(0).onSuccess.accept(Collections.singletonList("gemini-2.0-flash")));

        viewModel.setGeminiApiKey("key-b");
        ShadowLooper.idleMainLooper();

        assertEquals(Collections.emptyList(), viewModel.geminiModels.getValue());
        assertTrue(Boolean.TRUE.equals(viewModel.isFetchingGeminiModels.getValue()));
    }

    @Test
    public void fetchGeminiModels_offMainThreadErrorQueuedBeforeKeyChange_isIgnored() throws Throwable {
        viewModel.setGeminiApiKey("key-a");
        assertEquals(1, fetches.size());

        runOffMainThread(() -> fetches.get(0).onError.accept("Stale failure"));

        viewModel.setGeminiApiKey("key-b");
        ShadowLooper.idleMainLooper();

        assertEquals(Collections.emptyList(), viewModel.geminiModels.getValue());
        assertTrue(Boolean.TRUE.equals(viewModel.isFetchingGeminiModels.getValue()));
    }

    @Test
    public void fetchGeminiModels_offMainThreadSuccessQueuedBeforeOnCleared_isIgnored() throws Throwable {
        viewModel.setGeminiApiKey("key-a");
        assertEquals(1, fetches.size());

        runOffMainThread(() -> fetches.get(0).onSuccess.accept(Collections.singletonList("gemini-2.5-flash")));

        viewModel.onCleared();
        ShadowLooper.idleMainLooper();

        assertEquals(Collections.emptyList(), viewModel.geminiModels.getValue());
        assertTrue(Boolean.TRUE.equals(viewModel.isFetchingGeminiModels.getValue()));
    }

    @Test
    public void whenConfigurationLocked_blocksAllSystemParameterMutations_allowsTaskSort_andRestoresWhenUnlocked() {
        java.util.concurrent.atomic.AtomicBoolean baseLocked = new java.util.concurrent.atomic.AtomicBoolean(false);
        java.util.concurrent.atomic.AtomicBoolean extraLocked = new java.util.concurrent.atomic.AtomicBoolean(false);

        settingsManager.setGeminiSelected(false);
        settingsManager.setModelName("ggml-base.bin");
        settingsManager.setGeminiApiKey("initial-key");
        settingsManager.setGeminiModelName("gemini-2.0-flash");
        settingsManager.setLanguage("en");
        settingsManager.setGeminiSummaryEnabled(true);
        settingsManager.setVibrationEnabled(true);
        settingsManager.setAutoCopyEnabled(false);
        settingsManager.setTranscriptionTimeoutMinutes(10);
        settingsManager.setSortTasksNewestFirst(true);
        settingsManager.setTutorialShown(true);
        fetches.clear();

        SettingsViewModel lockedVm = new SettingsViewModel(
                application,
                settingsManager,
                (key, onSuccess, onError) -> fetches.add(new PendingFetch(key, onSuccess, onError)),
                baseLocked::get
        );
        lockedVm.setAdditionalLockChecker(extraLocked::get);
        fetches.clear();

        // Lock via baseLockSupplier (active running task)
        baseLocked.set(true);
        assertTrue(lockedVm.isConfigurationLocked());

        // Task-execution settings are UNLOCKED mid-run (self-contained TaskExecutionConfig)
        lockedVm.setGeminiSelected(true);
        lockedVm.setCurrentModelName("ggml-large.bin");
        lockedVm.setGeminiApiKey("mid-run-key");
        lockedVm.setGeminiModel("gemini-2.5-pro");
        lockedVm.setLanguage("he");
        lockedVm.setGeminiSummaryEnabled(false);
        lockedVm.setVibrationEnabled(false);
        lockedVm.setAutoCopyEnabled(true);
        lockedVm.setTranscriptionTimeoutMinutes(30);

        // Activity-lifecycle settings remain LOCKED mid-run
        String uiLangBefore = settingsManager.getUiLanguage();
        lockedVm.setUiLanguage("de");
        lockedVm.setTutorialShown(false);
        ShadowLooper.idleMainLooper();

        assertTrue(settingsManager.isGeminiSelected());
        assertEquals("ggml-base.bin", settingsManager.getModelName());
        assertEquals("mid-run-key", settingsManager.getGeminiApiKey());
        assertEquals("gemini-2.5-pro", settingsManager.getGeminiModelName());
        assertEquals("he", settingsManager.getLanguage());
        assertFalse(settingsManager.isGeminiSummaryEnabled());
        assertFalse(settingsManager.isVibrationEnabled());
        assertTrue(settingsManager.isAutoCopyEnabled());
        assertEquals(30, settingsManager.getTranscriptionTimeoutMinutes());
        assertEquals(1, fetches.size());

        // UI language and tutorial reset MUST remain locked
        assertEquals(uiLangBefore, settingsManager.getUiLanguage());
        assertTrue("Tutorial reset must remain locked while busy", settingsManager.isTutorialShown());

        // Task sorting remains mutable while locked
        lockedVm.setSortTasksNewestFirst(false);
        assertFalse(settingsManager.isSortTasksNewestFirst());

        // Lock via additionalLockChecker (e.g. AppExecutionState.TRANSCRIBING during URI preparation)
        baseLocked.set(false);
        extraLocked.set(true);
        assertTrue(lockedVm.isConfigurationLocked());
        lockedVm.setTutorialShown(false);
        assertTrue("Tutorial reset must remain locked under additionalLockChecker", settingsManager.isTutorialShown());

        // Unlock both -> lifecycle mutations apply immediately
        extraLocked.set(false);
        assertFalse(lockedVm.isConfigurationLocked());

        lockedVm.setTutorialShown(false);
        ShadowLooper.idleMainLooper();
        assertFalse(settingsManager.isTutorialShown());
    }

    @Test
    public void setShimmerEnabled_persistsSettingAndPublishesLiveData() {
        assertTrue(ShimmerDrawable.isGlobalEnabled());
        assertTrue(viewModel.isShimmerEnabled());
        assertTrue(Boolean.TRUE.equals(viewModel.isShimmerEnabledLiveData.getValue()));

        viewModel.setShimmerEnabled(false);
        ShadowLooper.idleMainLooper();

        assertFalse(viewModel.isShimmerEnabled());
        assertFalse(settingsManager.isShimmerEnabled());
        assertFalse(ShimmerDrawable.isGlobalEnabled());
        assertFalse(Boolean.TRUE.equals(viewModel.isShimmerEnabledLiveData.getValue()));

        viewModel.setShimmerEnabled(true);
        ShadowLooper.idleMainLooper();

        assertTrue(viewModel.isShimmerEnabled());
        assertTrue(settingsManager.isShimmerEnabled());
        assertTrue(ShimmerDrawable.isGlobalEnabled());
        assertTrue(Boolean.TRUE.equals(viewModel.isShimmerEnabledLiveData.getValue()));
    }

    private static void runOffMainThread(Runnable action) throws Throwable {
        AtomicReference<Throwable> failure = new AtomicReference<>();
        Thread worker = new Thread(() -> {
            try {
                action.run();
            } catch (Throwable t) {
                failure.set(t);
            }
        });
        worker.start();
        worker.join(5_000L);
        assertFalse("Background callback thread did not finish", worker.isAlive());
        if (failure.get() != null) {
            throw failure.get();
        }
    }
}
