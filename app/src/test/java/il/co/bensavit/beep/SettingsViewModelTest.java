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
        settingsManager.setGeminiApiKey("");
        fetches = new ArrayList<>();
        viewModel = new SettingsViewModel(
                application,
                settingsManager,
                (key, onSuccess, onError) -> fetches.add(new PendingFetch(key, onSuccess, onError)));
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
