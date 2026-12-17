package il.co.bensavit.beep.data;

import android.app.Application;
import android.os.Handler;
import android.os.Looper;

import androidx.annotation.NonNull;
import androidx.core.os.HandlerCompat;

import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;
import org.robolectric.shadows.ShadowLooper;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;

import il.co.bensavit.beep.R;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

@RunWith(RobolectricTestRunner.class)
@Config(application = Application.class)
public class ModelDownloadManagerTest {

    private static final class TestDownloadEventListener implements ModelDownloadManager.DownloadEventListener {
        final List<String> messages = new ArrayList<>();
        int incrementCount = 0;
        int decrementCount = 0;

        @Override
        public void showUserMessage(@NonNull String message) {
            messages.add(message);
        }

        @Override
        public void incrementProgress() {
            incrementCount++;
        }

        @Override
        public void decrementProgress() {
            decrementCount++;
        }
    }

    private static final class FakeModelRepository extends ModelRepository {
        boolean cancelDownloadCalled = false;
        String resolvedModelName = null;
        String resolvedDirectUrl = null;
        String resolvedCookies = null;
        String deletedModelName = null;
        String loadedModelName = null;
        Boolean lastInitializeNativeContext = null;

        FakeModelRepository() {
            super(null);
        }

        @Override
        public void loadLocalModel(String modelName, boolean initializeNativeContext, ModelLoadCallback callback) {
            this.loadedModelName = modelName;
            this.lastInitializeNativeContext = initializeNativeContext;
            if (callback != null) {
                callback.onSuccess(modelName);
                callback.onComplete();
            }
        }

        @Override
        public void cancelDownload() {
            cancelDownloadCalled = true;
        }

        @Override
        public void onDriveUrlResolved(String modelName, String directUrl, String cookies) {
            this.resolvedModelName = modelName;
            this.resolvedDirectUrl = directUrl;
            this.resolvedCookies = cookies;
        }

        @Override
        public void deleteDownloadedModel(String modelName) {
            this.deletedModelName = modelName;
        }
    }

    private Application app;

    @Before
    public void setUp() {
        app = RuntimeEnvironment.getApplication();
    }

    @Test
    public void loadLocalModel_whenTranscriptionRunning_defersNativeInitAndUpdatesGlobalDefaultOnlyWhenRequested() {
        SettingsManager settingsManager = new SettingsManager(app);
        settingsManager.setModelName("ggml-base.bin");
        TestDownloadEventListener listener = new TestDownloadEventListener();
        FakeModelRepository repository = new FakeModelRepository();
        Handler mainHandler = HandlerCompat.createAsync(Looper.getMainLooper());

        ModelDownloadManager manager = new ModelDownloadManager(
                app,
                repository,
                settingsManager,
                listener,
                () -> true,
                "ggml-base.bin"::equals,
                mainHandler
        );

        // 1. Card-only load (persistAsGlobalDefault = false): deferred native init, global model unchanged
        AtomicBoolean cardCompleted = new AtomicBoolean(false);
        manager.loadLocalModel("ggml-small.bin", false, () -> cardCompleted.set(true));
        ShadowLooper.idleMainLooper();

        assertEquals("ggml-small.bin", repository.loadedModelName);
        assertEquals(Boolean.FALSE, repository.lastInitializeNativeContext);
        assertEquals("Global default must not change for card-only load", "ggml-base.bin", settingsManager.getModelName());
        assertTrue(cardCompleted.get());

        // 2. Global load while busy (persistAsGlobalDefault = true): deferred native init, global model updated
        AtomicBoolean globalCompleted = new AtomicBoolean(false);
        manager.loadLocalModel("ggml-small.bin", true, () -> globalCompleted.set(true));
        ShadowLooper.idleMainLooper();

        assertEquals("ggml-small.bin", repository.loadedModelName);
        assertEquals(Boolean.FALSE, repository.lastInitializeNativeContext);
        assertEquals("Global default must update when persistAsGlobalDefault=true", "ggml-small.bin", settingsManager.getModelName());
        assertTrue(globalCompleted.get());
        assertEquals(
                app.getString(R.string.model_queued_for_next_task, "ggml-small.bin"),
                listener.messages.get(listener.messages.size() - 1)
        );
    }

    @Test
    public void loadLocalModel_whenIdle_initializesNativeOnlyForGlobalDefault() {
        SettingsManager settingsManager = new SettingsManager(app);
        settingsManager.setModelName("ggml-base.bin");
        TestDownloadEventListener listener = new TestDownloadEventListener();
        FakeModelRepository repository = new FakeModelRepository();
        Handler mainHandler = HandlerCompat.createAsync(Looper.getMainLooper());

        ModelDownloadManager manager = new ModelDownloadManager(
                app,
                repository,
                settingsManager,
                listener,
                () -> false,
                model -> false,
                mainHandler
        );

        manager.loadLocalModel("ggml-small.bin", false, null);
        ShadowLooper.idleMainLooper();
        assertEquals(Boolean.FALSE, repository.lastInitializeNativeContext);
        assertEquals("ggml-base.bin", settingsManager.getModelName());

        manager.loadLocalModel("ggml-small.bin", true, null);
        ShadowLooper.idleMainLooper();
        assertEquals(Boolean.TRUE, repository.lastInitializeNativeContext);
        assertEquals("ggml-small.bin", settingsManager.getModelName());
    }

    @Test
    public void cancelDownload_resetsLiveDataStateAndCallsRepository() {
        TestDownloadEventListener listener = new TestDownloadEventListener();
        FakeModelRepository repository = new FakeModelRepository();
        Handler mainHandler = HandlerCompat.createAsync(Looper.getMainLooper());

        ModelDownloadManager manager = new ModelDownloadManager(
                app,
                repository,
                null,
                listener,
                () -> false,
                mainHandler
        );

        manager.cancelDownload();
        ShadowLooper.idleMainLooper();

        assertEquals(Integer.valueOf(-1), manager.downloadProgress.getValue());
        assertNull(manager.downloadingModelName.getValue());
        assertNull(manager.driveConfirmationRequest.getValue());
        assertTrue(repository.cancelDownloadCalled);
    }

    @Test
    public void onDriveUrlResolved_updatesDownloadingModelNameEvenWhenBusy() {
        TestDownloadEventListener listener = new TestDownloadEventListener();
        FakeModelRepository repository = new FakeModelRepository();
        Handler mainHandler = HandlerCompat.createAsync(Looper.getMainLooper());

        ModelDownloadManager manager = new ModelDownloadManager(
                app,
                repository,
                null,
                listener,
                () -> true,
                "ggml-base.bin"::equals,
                mainHandler
        );

        manager.onDriveUrlResolved("ggml-small.bin", "https://example.com/file", "cookies");
        ShadowLooper.idleMainLooper();

        assertEquals("ggml-small.bin", manager.downloadingModelName.getValue());
        assertNull(manager.driveConfirmationRequest.getValue());
        assertEquals("ggml-small.bin", repository.resolvedModelName);
        assertEquals("https://example.com/file", repository.resolvedDirectUrl);
        assertEquals("cookies", repository.resolvedCookies);
    }

    @Test
    public void deleteDownloadedModel_blocksInUseModel_andAllowsUnusedModelMidRun() {
        TestDownloadEventListener listener = new TestDownloadEventListener();
        FakeModelRepository repository = new FakeModelRepository();
        Handler mainHandler = HandlerCompat.createAsync(Looper.getMainLooper());

        ModelDownloadManager manager = new ModelDownloadManager(
                app,
                repository,
                null,
                listener,
                () -> true,
                "ggml-base.bin"::equals,
                mainHandler
        );

        // In-use model is blocked
        manager.deleteDownloadedModel("ggml-base.bin");
        assertNull("In-use model must not be deleted", repository.deletedModelName);
        assertEquals(1, listener.messages.size());
        assertEquals(app.getString(R.string.cannot_delete_model_in_use, "ggml-base.bin"), listener.messages.get(0));

        // Unused model can be deleted freely mid-run
        manager.deleteDownloadedModel("ggml-small.bin");
        assertEquals("Unused model must be deleted mid-run", "ggml-small.bin", repository.deletedModelName);
        assertEquals(1, listener.messages.size());
    }

    @Test
    public void loadLocalModel_whenCancelledBeforeSuccess_invokesOnCompleteAndBalancesProgress() {
        TestDownloadEventListener listener = new TestDownloadEventListener();
        ModelRepository earlyCancelRepo = new ModelRepository(null) {
            @Override
            public void loadLocalModel(String modelName, boolean initializeNativeContext, ModelLoadCallback callback) {
                if (callback != null) {
                    callback.onDownloadStarted(modelName);
                    callback.onDownloadFinished();
                    callback.onComplete();
                }
            }
        };
        Handler mainHandler = HandlerCompat.createAsync(Looper.getMainLooper());
        ModelDownloadManager manager = new ModelDownloadManager(
                app,
                earlyCancelRepo,
                null,
                listener,
                () -> false,
                mainHandler
        );

        AtomicBoolean completed = new AtomicBoolean(false);
        manager.loadLocalModel("ggml-small.bin", false, () -> completed.set(true));
        ShadowLooper.idleMainLooper();

        assertTrue("onComplete callback must run on early download cancellation", completed.get());
        assertEquals(1, listener.incrementCount);
        assertEquals(1, listener.decrementCount);
        assertNull(manager.loadingModelName.getValue());
        assertNull(manager.downloadingModelName.getValue());
    }
}
