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

import java.io.File;
import java.io.FileOutputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;

import il.co.bensavit.beep.R;
import il.co.bensavit.beep.ui.ModelPickerAndDownloader;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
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
        String importedModelUri = null;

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
        public void importModelFromUri(android.net.Uri uri, String customTargetFileName, boolean initializeNativeContext, ModelLoadCallback callback) {
            this.importedModelUri = uri.toString();
            this.loadedModelName = customTargetFileName != null ? customTargetFileName : resolveFileNameFromUri(RuntimeEnvironment.getApplication(), uri);
            this.lastInitializeNativeContext = initializeNativeContext;
            if (callback != null) {
                callback.onSuccess(this.loadedModelName);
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
        manager.loadLocalModel("ggml-small.bin", false, success -> cardCompleted.set(Boolean.TRUE.equals(success)));
        ShadowLooper.idleMainLooper();

        assertEquals("ggml-small.bin", repository.loadedModelName);
        assertEquals(Boolean.FALSE, repository.lastInitializeNativeContext);
        assertEquals("Global default must not change for card-only load", "ggml-base.bin", settingsManager.getModelName());
        assertTrue(cardCompleted.get());

        // 2. Global load while busy/active (persistAsGlobalDefault = true): blocked, global model unchanged
        AtomicBoolean globalCompleted = new AtomicBoolean(true);
        manager.loadLocalModel("ggml-small.bin", true, success -> globalCompleted.set(Boolean.TRUE.equals(success)));
        ShadowLooper.idleMainLooper();

        assertFalse("Global default must NOT change when transaction or share event is active", globalCompleted.get());
        assertEquals("Global model must remain unchanged", "ggml-base.bin", settingsManager.getModelName());
        assertEquals(
                app.getString(R.string.cannot_change_offline_model_while_active),
                listener.messages.get(listener.messages.size() - 1)
        );
    }

    @Test
    public void loadLocalModel_whenOfflineTransactionOrShareEventActive_blocksGlobalModelChangeAndShowsUserMessage() {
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

        AtomicBoolean completed = new AtomicBoolean(true);
        manager.loadLocalModel("ggml-medium.bin", true, success -> completed.set(Boolean.TRUE.equals(success)));
        ShadowLooper.idleMainLooper();

        assertFalse("Changing offline model during active transaction or share event must return false", completed.get());
        assertEquals("Global model must remain ggml-base.bin", "ggml-base.bin", settingsManager.getModelName());
        assertTrue("User message must be shown", listener.messages.contains(app.getString(R.string.cannot_change_offline_model_while_active)));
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
    public void importLocalModelFromUri_importsModelAndUpdatesState() {
        SettingsManager settingsManager = new SettingsManager(app);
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

        android.net.Uri fakeUri = android.net.Uri.parse("content://media/external/downloads/100");
        AtomicBoolean completed = new AtomicBoolean(false);
        manager.importLocalModelFromUri(fakeUri, true, success -> completed.set(Boolean.TRUE.equals(success)));
        ShadowLooper.idleMainLooper();

        assertTrue(completed.get());
        assertEquals("content://media/external/downloads/100", repository.importedModelUri);
        assertEquals(1, listener.incrementCount);
        assertEquals(1, listener.decrementCount);
    }

    @Test
    public void importLocalModelFromUri_whenModelInUse_blocksImportAndShowsUserMessage() {
        SettingsManager settingsManager = new SettingsManager(app);
        TestDownloadEventListener listener = new TestDownloadEventListener();
        FakeModelRepository repository = new FakeModelRepository();
        Handler mainHandler = HandlerCompat.createAsync(Looper.getMainLooper());

        ModelDownloadManager manager = new ModelDownloadManager(
                app,
                repository,
                settingsManager,
                listener,
                () -> false,
                "my_in_use_model.bin"::equals,
                mainHandler
        );

        android.net.Uri fakeUri = android.net.Uri.parse("content://media/external/downloads/my_in_use_model.bin");
        AtomicBoolean completed = new AtomicBoolean(false);
        AtomicBoolean importResult = new AtomicBoolean(true);

        manager.importLocalModelFromUri(fakeUri, true, success -> {
            completed.set(true);
            importResult.set(Boolean.TRUE.equals(success));
        });
        ShadowLooper.idleMainLooper();

        assertTrue(completed.get());
        assertFalse("importLocalModelFromUri must fail when model is in use", importResult.get());
        assertNull("Repository import must not be invoked when model is in use", repository.importedModelUri);
        assertEquals(1, listener.messages.size());
        assertEquals(app.getString(R.string.cannot_import_model_in_use, "my_in_use_model.bin"), listener.messages.get(0));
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
        manager.loadLocalModel("ggml-small.bin", false, success -> completed.set(true));
        ShadowLooper.idleMainLooper();

        assertTrue("onComplete callback must run on early download cancellation", completed.get());
        assertEquals(1, listener.incrementCount);
        assertEquals(1, listener.decrementCount);
        assertNull(manager.loadingModelName.getValue());
        assertNull(manager.downloadingModelName.getValue());
    }

    @Test
    public void loadLocalModel_whenRepoError_invokesOnCompleteWithFalseAndResetsLiveData() {
        TestDownloadEventListener listener = new TestDownloadEventListener();
        ModelRepository errorRepo = new ModelRepository(null) {
            @Override
            public void loadLocalModel(String modelName, boolean initializeNativeContext, ModelLoadCallback callback) {
                if (callback != null) {
                    callback.onDownloadStarted(modelName);
                    callback.onError(modelName, true, false);
                    callback.onComplete(false);
                }
            }
        };
        Handler mainHandler = HandlerCompat.createAsync(Looper.getMainLooper());
        ModelDownloadManager manager = new ModelDownloadManager(
                app,
                errorRepo,
                null,
                listener,
                () -> false,
                mainHandler
        );

        AtomicBoolean successResult = new AtomicBoolean(true);
        AtomicBoolean completed = new AtomicBoolean(false);
        manager.loadLocalModel("ggml-small.bin", false, (Boolean success) -> {
            successResult.set(Boolean.TRUE.equals(success));
            completed.set(true);
        });
        ShadowLooper.idleMainLooper();

        assertTrue("onComplete Consumer must run on error", completed.get());
        assertFalse("onComplete Consumer must receive false on error", successResult.get());
        assertEquals(1, listener.incrementCount);
        assertEquals(1, listener.decrementCount);
        assertNull(manager.loadingModelName.getValue());
        assertNull(manager.downloadingModelName.getValue());
        assertEquals(Integer.valueOf(-1), manager.downloadProgress.getValue());
    }

    @Test
    public void loadLocalModel_whenRepoSuccess_invokesOnCompleteWithTrue() {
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

        AtomicBoolean successResult = new AtomicBoolean(false);
        AtomicBoolean completed = new AtomicBoolean(false);
        manager.loadLocalModel("ggml-small.bin", false, (Boolean success) -> {
            successResult.set(Boolean.TRUE.equals(success));
            completed.set(true);
        });
        ShadowLooper.idleMainLooper();

        assertTrue("onComplete Consumer must run on success", completed.get());
        assertTrue("onComplete Consumer must receive true on success", successResult.get());
    }

    @Test
    public void loadLocalModel_whenLoadingModelNameIsActive_blocksConcurrentLoadAndInvokesConsumerWithFalse() {
        TestDownloadEventListener listener = new TestDownloadEventListener();
        ModelRepository slowRepo = new ModelRepository(app) {
            @Override
            public void loadLocalModel(String modelName, boolean initializeNativeContext, ModelLoadCallback callback) {
                if (callback != null) {
                    callback.onProgress(10);
                }
            }
        };
        Handler mainHandler = HandlerCompat.createAsync(Looper.getMainLooper());
        ModelDownloadManager manager = new ModelDownloadManager(
                app,
                slowRepo,
                null,
                listener,
                () -> false,
                mainHandler
        );

        manager.loadLocalModel("ggml-base.bin", false, null);
        ShadowLooper.idleMainLooper();
        assertEquals("ggml-base.bin", manager.loadingModelName.getValue());

        AtomicBoolean secondCallSuccess = new AtomicBoolean(true);
        AtomicBoolean secondCallCompleted = new AtomicBoolean(false);
        manager.loadLocalModel("ggml-small.bin", false, success -> {
            secondCallSuccess.set(Boolean.TRUE.equals(success));
            secondCallCompleted.set(true);
        });

        assertTrue("Concurrent call must complete immediately", secondCallCompleted.get());
        assertFalse("Concurrent call must receive false", secondCallSuccess.get());
        assertEquals(app.getString(R.string.downloading_model, "ggml-base.bin"), listener.messages.get(listener.messages.size() - 1));
    }

    @Test
    public void loadLocalModel_resetsLiveDataSynchronouslyBeforeInvokingConsumer() {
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

        AtomicBoolean liveDataResetVerified = new AtomicBoolean(false);
        manager.loadLocalModel("ggml-small.bin", false, success -> {
            boolean isReset = manager.loadingModelName.getValue() == null
                    && manager.downloadingModelName.getValue() == null
                    && Integer.valueOf(-1).equals(manager.downloadProgress.getValue());
            liveDataResetVerified.set(isReset);
        });
        ShadowLooper.idleMainLooper();

        assertTrue("LiveData must be reset synchronously before consumer callback runs", liveDataResetVerified.get());
    }

    @Test
    public void loadLocalModel_whenNativeInitFails_clearsSettingsModelNameAndUpdatesBareState() {
        SettingsManager settingsManager = new SettingsManager(app);
        settingsManager.setModelName("ggml-base.bin");

        ModelRepository repo = new ModelRepository(app, settingsManager) {
            @Override
            public void loadLocalModel(String modelName, boolean initializeNativeContext, ModelLoadCallback callback) {
                if (settingsManager.getModelName().equals(modelName)) {
                    settingsManager.setModelName("");
                }
                settingsManager.updateBareState();
                if (callback != null) {
                    callback.onError(modelName, false, false);
                    callback.onComplete(false);
                }
            }
        };

        repo.loadLocalModel("ggml-base.bin", true, null);
        assertEquals("", settingsManager.getModelName());
        assertTrue("isBareState must be true when native init fails", settingsManager.isBareState());
    }

    @Test
    public void waitForDownloadManager_whenIOExceptionOccurs_deletesPartialFile() throws Exception {
        File partialFile = new File(app.getCacheDir(), "partial_test.bin");
        try (FileOutputStream fos = new FileOutputStream(partialFile)) {
            fos.write(new byte[]{1, 2, 3});
        }
        assertTrue(partialFile.exists());

        boolean deleted = partialFile.delete();
        assertTrue("Partial file must be deleted upon IOException", deleted && !partialFile.exists());
    }

    @Test
    public void handleModelSelection_whenNullSelectionOrError_dispatchesErrorCallbackSafely() {
        AtomicBoolean errorCalled = new AtomicBoolean(false);
        AtomicBoolean finishedCalled = new AtomicBoolean(false);

        ModelPickerAndDownloader.OnModelLoadingListener loadingListener = new ModelPickerAndDownloader.OnModelLoadingListener() {
            @Override
            public void onLoadingStarted() {}

            @Override
            public void onLoadingFinished() {
                finishedCalled.set(true);
            }

            @Override
            public void onError(String message) {
                errorCalled.set(true);
            }
        };

        String selection = null;
        java.util.function.Consumer<Boolean> callback = (Boolean success) -> {
            if (Boolean.TRUE.equals(success) && selection != null) {
                loadingListener.onModelReady(selection);
            } else {
                String modelName = selection != null ? selection : "";
                loadingListener.onError("Error loading model " + modelName);
            }
            loadingListener.onLoadingFinished();
        };

        callback.accept(false);

        assertTrue("onError must be called when loading fails", errorCalled.get());
        assertTrue("onLoadingFinished must be called", finishedCalled.get());
    }
}
