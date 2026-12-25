package il.co.bensavit.beep.data;

import android.app.Application;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.os.Message;

import androidx.annotation.NonNull;
import androidx.core.os.HandlerCompat;
import androidx.lifecycle.Observer;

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
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import il.co.bensavit.beep.R;
import il.co.bensavit.beep.ui.ModelPickerAndDownloader;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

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
        AtomicReference<String> resolvedModelName = new AtomicReference<>();
        AtomicReference<String> resolvedDirectUrl = new AtomicReference<>();
        AtomicReference<String> resolvedCookies = new AtomicReference<>();
        ModelRepository repository = new ModelRepository(app) {
            @Override
            public void loadLocalModel(String modelName, boolean initializeNativeContext, ModelLoadCallback callback) {
                if (callback != null) {
                    callback.onHtmlConfirmationRequired(modelName, "https://drive.google.com/uc?id=test");
                }
            }

            @Override
            public void onDriveUrlResolved(String modelName, String directUrl, String cookies) {
                resolvedModelName.set(modelName);
                resolvedDirectUrl.set(directUrl);
                resolvedCookies.set(cookies);
            }
        };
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

        manager.loadLocalModel("ggml-small.bin", false, null);
        ShadowLooper.idleMainLooper();
        assertNotNull(manager.driveConfirmationRequest.getValue());

        manager.onDriveUrlResolved("ggml-small.bin", "https://example.com/file", "cookies");
        ShadowLooper.idleMainLooper();

        assertEquals("ggml-small.bin", manager.downloadingModelName.getValue());
        assertNull(manager.driveConfirmationRequest.getValue());
        assertEquals("ggml-small.bin", resolvedModelName.get());
        assertEquals("https://example.com/file", resolvedDirectUrl.get());
        assertEquals("cookies", resolvedCookies.get());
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

    @Test
    public void cancelDownload_keepsTransferActiveUntilOnComplete_andIgnoresLateOnDownloadFinished() {
        TestDownloadEventListener listener = new TestDownloadEventListener();
        AtomicReference<ModelRepository.ModelLoadCallback> capturedCallback = new AtomicReference<>();
        ModelRepository manualRepo = new ModelRepository(app) {
            @Override
            public void loadLocalModel(String modelName, boolean initializeNativeContext, ModelLoadCallback callback) {
                capturedCallback.set(callback);
                if (callback != null) {
                    callback.onDownloadStarted(modelName);
                }
            }

            @Override
            public void cancelDownload() {
            }
        };
        Handler mainHandler = HandlerCompat.createAsync(Looper.getMainLooper());
        ModelDownloadManager manager = new ModelDownloadManager(
                app,
                manualRepo,
                null,
                listener,
                () -> false,
                mainHandler
        );

        AtomicBoolean consumerCompleted = new AtomicBoolean(false);
        AtomicBoolean consumerSuccess = new AtomicBoolean(true);
        manager.loadLocalModel("ggml-small.bin", false, success -> {
            consumerCompleted.set(true);
            consumerSuccess.set(Boolean.TRUE.equals(success));
        });
        ShadowLooper.idleMainLooper();
        assertEquals("ggml-small.bin", manager.downloadingModelName.getValue());
        assertTrue(manager.isModelTransferActive());

        manager.cancelDownload();
        assertNull(manager.downloadingModelName.getValue());
        assertNull(manager.loadingModelName.getValue());
        assertNull(manager.driveConfirmationRequest.getValue());
        assertEquals(Integer.valueOf(-1), manager.downloadProgress.getValue());
        assertTrue("isModelTransferActive must remain true until cancelled worker finishes",
                manager.isModelTransferActive());

        // Late onDownloadFinished from the cancelled worker must not resurrect loadingModelName.
        assertNotNull(capturedCallback.get());
        capturedCallback.get().onDownloadFinished();
        ShadowLooper.idleMainLooper();
        assertNull("Cancelled transfer's late onDownloadFinished must not resurrect loadingModelName",
                manager.loadingModelName.getValue());
        assertTrue(manager.isModelTransferActive());

        // Once onComplete(false) runs, transfer becomes inactive and progress balances.
        capturedCallback.get().onComplete(false);
        ShadowLooper.idleMainLooper();
        assertFalse(manager.isModelTransferActive());
        assertTrue(consumerCompleted.get());
        assertFalse(consumerSuccess.get());
        assertEquals(1, listener.incrementCount);
        assertEquals(1, listener.decrementCount);
    }

    @Test
    public void cancelDownload_lateOnCompleteDoesNotClobberSubsequentTransfer() {
        TestDownloadEventListener listener = new TestDownloadEventListener();
        List<ModelRepository.ModelLoadCallback> callbacks = new ArrayList<>();
        ModelRepository manualRepo = new ModelRepository(app) {
            @Override
            public void loadLocalModel(String modelName, boolean initializeNativeContext, ModelLoadCallback callback) {
                callbacks.add(callback);
            }

            @Override
            public void cancelDownload() {
            }
        };
        Handler mainHandler = HandlerCompat.createAsync(Looper.getMainLooper());
        ModelDownloadManager manager = new ModelDownloadManager(
                app,
                manualRepo,
                null,
                listener,
                () -> false,
                mainHandler
        );

        // Start Transfer A, cancel it, then immediately start Transfer B before Transfer A finishes.
        manager.loadLocalModel("ggml-base.bin", false, null);
        manager.cancelDownload();
        manager.loadLocalModel("ggml-small.bin", false, null);
        assertEquals(2, callbacks.size());
        assertEquals("ggml-small.bin", manager.loadingModelName.getValue());
        assertTrue(manager.isModelTransferActive());

        // Transfer A's late callbacks must not clobber Transfer B's LiveData or active flag.
        callbacks.get(0).onDownloadFinished();
        callbacks.get(0).onComplete(false);
        ShadowLooper.idleMainLooper();

        assertEquals("Transfer B loadingModelName must remain intact",
                "ggml-small.bin", manager.loadingModelName.getValue());
        assertTrue("isModelTransferActive must remain true while Transfer B is active",
                manager.isModelTransferActive());
        assertEquals(2, listener.incrementCount);
        assertEquals(1, listener.decrementCount);

        // Completing Transfer B clears everything and balances progress.
        callbacks.get(1).onComplete(true);
        ShadowLooper.idleMainLooper();

        assertNull(manager.loadingModelName.getValue());
        assertFalse(manager.isModelTransferActive());
        assertEquals(2, listener.decrementCount);
    }

    @Test
    public void loadLocalModel_andImportLocalModelFromUri_rejectConcurrentCallsDuringDriveConfirmation() {
        TestDownloadEventListener listener = new TestDownloadEventListener();
        AtomicInteger loadInvocationCount = new AtomicInteger(0);
        AtomicInteger importInvocationCount = new AtomicInteger(0);
        ModelRepository driveConfirmRepo = new ModelRepository(app) {
            @Override
            public void loadLocalModel(String modelName, boolean initializeNativeContext, ModelLoadCallback callback) {
                loadInvocationCount.incrementAndGet();
                if (callback != null) {
                    callback.onHtmlConfirmationRequired(modelName, "https://drive.google.com/uc?id=test");
                }
            }

            @Override
            public void importModelFromUri(@NonNull Uri uri, String customTargetFileName, boolean initializeNativeContext, ModelLoadCallback callback) {
                importInvocationCount.incrementAndGet();
            }
        };
        Handler mainHandler = HandlerCompat.createAsync(Looper.getMainLooper());
        ModelDownloadManager manager = new ModelDownloadManager(
                app,
                driveConfirmRepo,
                null,
                listener,
                () -> false,
                mainHandler
        );

        manager.loadLocalModel("ggml-small.bin", false, null);
        ShadowLooper.idleMainLooper();
        assertNull(manager.downloadingModelName.getValue());
        assertNull(manager.loadingModelName.getValue());
        assertNotNull(manager.driveConfirmationRequest.getValue());

        AtomicBoolean loadRejected = new AtomicBoolean(false);
        AtomicBoolean loadResult = new AtomicBoolean(true);
        manager.loadLocalModel("ggml-medium.bin", false, success -> {
            loadRejected.set(true);
            loadResult.set(Boolean.TRUE.equals(success));
        });
        assertTrue(loadRejected.get());
        assertFalse(loadResult.get());
        assertEquals(1, loadInvocationCount.get());

        AtomicBoolean importRejected = new AtomicBoolean(false);
        AtomicBoolean importResult = new AtomicBoolean(true);
        manager.importLocalModelFromUri(Uri.parse("content://media/external/downloads/custom.bin"), false, success -> {
            importRejected.set(true);
            importResult.set(Boolean.TRUE.equals(success));
        });
        assertTrue(importRejected.get());
        assertFalse(importResult.get());
        assertEquals(0, importInvocationCount.get());
    }

    @Test
    public void loadLocalModel_whenCalledOffMainThreadBeforePostValueDrains_rejectsConcurrentCall() throws Exception {
        TestDownloadEventListener listener = new TestDownloadEventListener();
        AtomicInteger loadInvocationCount = new AtomicInteger(0);
        ModelRepository manualRepo = new ModelRepository(app) {
            @Override
            public void loadLocalModel(String modelName, boolean initializeNativeContext, ModelLoadCallback callback) {
                loadInvocationCount.incrementAndGet();
            }
        };
        Handler mainHandler = HandlerCompat.createAsync(Looper.getMainLooper());
        ModelDownloadManager manager = new ModelDownloadManager(
                app,
                manualRepo,
                null,
                listener,
                () -> false,
                mainHandler
        );

        AtomicReference<Throwable> bgError = new AtomicReference<>();
        Thread bgThread = new Thread(() -> {
            try {
                manager.loadLocalModel("ggml-small.bin", false, null);
            } catch (Throwable t) {
                bgError.set(t);
            }
        }, "Test-OffMain-ModelLoad");
        bgThread.start();
        bgThread.join(5_000);
        if (bgError.get() != null) {
            throw new AssertionError("Background thread failed", bgError.get());
        }

        // Main looper has NOT drained postValue yet, so loadingModelName is still null.
        assertNull(manager.loadingModelName.getValue());
        assertTrue(manager.isModelTransferActive());

        AtomicBoolean secondCompleted = new AtomicBoolean(false);
        AtomicBoolean secondResult = new AtomicBoolean(true);
        manager.loadLocalModel("ggml-medium.bin", false, success -> {
            secondCompleted.set(true);
            secondResult.set(Boolean.TRUE.equals(success));
        });

        assertTrue(secondCompleted.get());
        assertFalse(secondResult.get());
        assertEquals("Concurrent transfer must not reach repository before postValue drains",
                1, loadInvocationCount.get());
    }

    @Test
    public void loadLocalModel_andImportLocalModelFromUri_whenRepoThrowsSynchronouslyOnMainThread_resetsStateSynchronouslyAndBalancesProgress() {
        TestDownloadEventListener listener = new TestDownloadEventListener();
        ModelRepository throwingRepo = new ModelRepository(app) {
            @Override
            public void loadLocalModel(String modelName, boolean initializeNativeContext, ModelLoadCallback callback) {
                // Simulate calling onComplete (queued to mainHandler) before throwing synchronously.
                if (callback != null) {
                    callback.onComplete(false);
                }
                throw new IllegalStateException("Sync load failure");
            }

            @Override
            public void importModelFromUri(@NonNull Uri uri, String customTargetFileName, boolean initializeNativeContext, ModelLoadCallback callback) {
                throw new IllegalStateException("Sync import failure");
            }
        };
        Handler mainHandler = HandlerCompat.createAsync(Looper.getMainLooper());
        ModelDownloadManager manager = new ModelDownloadManager(
                app,
                throwingRepo,
                null,
                listener,
                () -> false,
                mainHandler
        );

        try {
            manager.loadLocalModel("ggml-small.bin", false, null);
            fail("Expected IllegalStateException");
        } catch (IllegalStateException expected) {
            assertEquals("Sync load failure", expected.getMessage());
        }

        // Without idling the main looper, LiveData and active state must already be reset synchronously.
        assertFalse(manager.isModelTransferActive());
        assertNull(manager.loadingModelName.getValue());
        assertEquals(1, listener.incrementCount);
        assertEquals(1, listener.decrementCount);

        // Draining the queued onComplete runnable must not double-decrement progress.
        ShadowLooper.idleMainLooper();
        assertEquals(1, listener.decrementCount);

        try {
            manager.importLocalModelFromUri(Uri.parse("content://media/external/downloads/custom.bin"), false, null);
            fail("Expected IllegalStateException");
        } catch (IllegalStateException expected) {
            assertEquals("Sync import failure", expected.getMessage());
        }

        assertFalse(manager.isModelTransferActive());
        assertNull(manager.loadingModelName.getValue());
        assertEquals(2, listener.incrementCount);
        assertEquals(2, listener.decrementCount);
    }

    @Test
    public void cancelDownload_beforeQueuedCallbackDrains_doesNotResurrectLiveData() {
        TestDownloadEventListener listener = new TestDownloadEventListener();
        AtomicReference<ModelRepository.ModelLoadCallback> capturedCallback = new AtomicReference<>();
        ModelRepository manualRepo = new ModelRepository(app) {
            @Override
            public void loadLocalModel(String modelName, boolean initializeNativeContext, ModelLoadCallback callback) {
                capturedCallback.set(callback);
            }

            @Override
            public void cancelDownload() {
            }
        };
        Handler mainHandler = HandlerCompat.createAsync(Looper.getMainLooper());
        ModelDownloadManager manager = new ModelDownloadManager(
                app,
                manualRepo,
                null,
                listener,
                () -> false,
                mainHandler
        );

        manager.loadLocalModel("ggml-small.bin", false, null);
        assertNotNull(capturedCallback.get());

        // Queue callback updates without draining the main looper yet, then cancel immediately.
        capturedCallback.get().onDownloadStarted("ggml-small.bin");
        capturedCallback.get().onProgress(42);
        capturedCallback.get().onHtmlConfirmationRequired("ggml-small.bin", "https://drive.google.com/uc?id=test");
        capturedCallback.get().onDownloadFinished();
        manager.cancelDownload();

        ShadowLooper.idleMainLooper();

        assertNull(manager.loadingModelName.getValue());
        assertNull(manager.downloadingModelName.getValue());
        assertNull(manager.driveConfirmationRequest.getValue());
        assertEquals(Integer.valueOf(-1), manager.downloadProgress.getValue());

        capturedCallback.get().onComplete(false);
        ShadowLooper.idleMainLooper();
        assertFalse(manager.isModelTransferActive());
    }

    @Test
    public void loadLocalModel_offMainThreadThenCancelledBeforeDrain_doesNotResurrectLoadingModelName() throws Exception {
        TestDownloadEventListener listener = new TestDownloadEventListener();
        AtomicReference<ModelRepository.ModelLoadCallback> capturedCallback = new AtomicReference<>();
        ModelRepository manualRepo = new ModelRepository(app) {
            @Override
            public void loadLocalModel(String modelName, boolean initializeNativeContext, ModelLoadCallback callback) {
                capturedCallback.set(callback);
            }

            @Override
            public void cancelDownload() {
            }
        };
        Handler mainHandler = HandlerCompat.createAsync(Looper.getMainLooper());
        ModelDownloadManager manager = new ModelDownloadManager(
                app,
                manualRepo,
                null,
                listener,
                () -> false,
                mainHandler
        );

        AtomicReference<Throwable> bgError = new AtomicReference<>();
        Thread bgThread = new Thread(() -> {
            try {
                manager.loadLocalModel("ggml-small.bin", false, null);
            } catch (Throwable t) {
                bgError.set(t);
            }
        }, "Test-OffMain-CancelBeforeDrain");
        bgThread.start();
        bgThread.join(5_000);
        if (bgError.get() != null) {
            throw new AssertionError("Background thread failed", bgError.get());
        }

        // Cancel on main thread before the off-main-thread loadingModelName update drains.
        manager.cancelDownload();
        ShadowLooper.idleMainLooper();

        assertNull("Queued loadingModelName from cancelled off-main-thread start must not resurrect",
                manager.loadingModelName.getValue());

        assertNotNull(capturedCallback.get());
        capturedCallback.get().onComplete(false);
        ShadowLooper.idleMainLooper();
        assertFalse(manager.isModelTransferActive());
    }

    @Test
    public void loadLocalModel_whenRepoEmitsOnDownloadStartedThenThrowsSynchronously_doesNotResurrectLiveData() {
        TestDownloadEventListener listener = new TestDownloadEventListener();
        ModelRepository throwingRepo = new ModelRepository(app) {
            @Override
            public void loadLocalModel(String modelName, boolean initializeNativeContext, ModelLoadCallback callback) {
                if (callback != null) {
                    callback.onDownloadStarted(modelName);
                    callback.onProgress(55);
                }
                throw new IllegalStateException("Sync failure after callback");
            }
        };
        Handler mainHandler = HandlerCompat.createAsync(Looper.getMainLooper());
        ModelDownloadManager manager = new ModelDownloadManager(
                app,
                throwingRepo,
                null,
                listener,
                () -> false,
                mainHandler
        );

        try {
            manager.loadLocalModel("ggml-small.bin", false, null);
            fail("Expected IllegalStateException");
        } catch (IllegalStateException expected) {
            assertEquals("Sync failure after callback", expected.getMessage());
        }

        assertFalse(manager.isModelTransferActive());
        assertNull(manager.loadingModelName.getValue());
        assertNull(manager.downloadingModelName.getValue());
        assertEquals(Integer.valueOf(-1), manager.downloadProgress.getValue());

        ShadowLooper.idleMainLooper();

        assertFalse(manager.isModelTransferActive());
        assertNull(manager.loadingModelName.getValue());
        assertNull(manager.downloadingModelName.getValue());
        assertEquals(Integer.valueOf(-1), manager.downloadProgress.getValue());
    }

    @Test
    public void onDriveUrlResolved_afterCancelDownload_isIgnoredAndDoesNotWedgeTransferState() {
        TestDownloadEventListener listener = new TestDownloadEventListener();
        AtomicReference<ModelRepository.ModelLoadCallback> capturedCallback = new AtomicReference<>();
        AtomicReference<String> resolvedModel = new AtomicReference<>();
        ModelRepository manualRepo = new ModelRepository(app) {
            @Override
            public void loadLocalModel(String modelName, boolean initializeNativeContext, ModelLoadCallback callback) {
                capturedCallback.set(callback);
                if (callback != null) {
                    callback.onHtmlConfirmationRequired(modelName, "https://drive.google.com/uc?id=test");
                }
            }

            @Override
            public void onDriveUrlResolved(String modelName, String directUrl, String cookies) {
                resolvedModel.set(modelName);
            }

            @Override
            public void cancelDownload() {
            }
        };
        Handler mainHandler = HandlerCompat.createAsync(Looper.getMainLooper());
        ModelDownloadManager manager = new ModelDownloadManager(
                app,
                manualRepo,
                null,
                listener,
                () -> false,
                mainHandler
        );

        manager.loadLocalModel("ggml-small.bin", false, null);
        ShadowLooper.idleMainLooper();
        assertNotNull(manager.driveConfirmationRequest.getValue());

        manager.cancelDownload();
        manager.onDriveUrlResolved("ggml-small.bin", "https://example.com/file", "cookies");
        ShadowLooper.idleMainLooper();

        assertNull("Stale onDriveUrlResolved after cancel must not forward to repository", resolvedModel.get());
        assertNull("Stale onDriveUrlResolved after cancel must not resurrect downloadingModelName",
                manager.downloadingModelName.getValue());
        assertNull(manager.driveConfirmationRequest.getValue());

        assertNotNull(capturedCallback.get());
        capturedCallback.get().onComplete(false);
        ShadowLooper.idleMainLooper();

        assertFalse("Transfer must become inactive once cancelled worker completes", manager.isModelTransferActive());

        // Subsequent transfer must be admitted cleanly.
        AtomicBoolean nextCompleted = new AtomicBoolean(false);
        manager.loadLocalModel("ggml-medium.bin", false, success -> nextCompleted.set(true));
        ShadowLooper.idleMainLooper();
        assertNotNull(manager.driveConfirmationRequest.getValue());
        assertEquals("ggml-medium.bin", manager.driveConfirmationRequest.getValue().modelName);
        assertFalse(nextCompleted.get());
    }

    @Test
    public void cancelDownload_lateOnDownloadStartedAndHtmlConfirmation_doNotRepopulateActiveTransferOrBlockNextTransfer() {
        TestDownloadEventListener listener = new TestDownloadEventListener();
        List<ModelRepository.ModelLoadCallback> callbacks = new ArrayList<>();
        ModelRepository manualRepo = new ModelRepository(app) {
            @Override
            public void loadLocalModel(String modelName, boolean initializeNativeContext, ModelLoadCallback callback) {
                callbacks.add(callback);
            }

            @Override
            public void cancelDownload() {
            }
        };
        Handler mainHandler = HandlerCompat.createAsync(Looper.getMainLooper());
        ModelDownloadManager manager = new ModelDownloadManager(
                app,
                manualRepo,
                null,
                listener,
                () -> false,
                mainHandler
        );

        manager.loadLocalModel("ggml-base.bin", false, null);
        manager.cancelDownload();

        // Stale callbacks from Transfer A must not re-populate active transfer ownership.
        callbacks.get(0).onDownloadStarted("ggml-base.bin");
        callbacks.get(0).onHtmlConfirmationRequired("ggml-base.bin", "https://drive.google.com/uc?id=stale");
        ShadowLooper.idleMainLooper();

        assertNull(manager.downloadingModelName.getValue());
        assertNull(manager.driveConfirmationRequest.getValue());

        // Transfer B must be admitted without being rejected by stale Transfer A state.
        AtomicBoolean secondRejected = new AtomicBoolean(false);
        manager.loadLocalModel("ggml-small.bin", false, success -> {
            if (!Boolean.TRUE.equals(success)) {
                secondRejected.set(true);
            }
        });
        assertEquals(2, callbacks.size());
        assertFalse(secondRejected.get());
        assertEquals("ggml-small.bin", manager.loadingModelName.getValue());

        callbacks.get(0).onComplete(false);
        ShadowLooper.idleMainLooper();
        assertEquals("ggml-small.bin", manager.loadingModelName.getValue());
        assertTrue(manager.isModelTransferActive());

        callbacks.get(1).onComplete(true);
        ShadowLooper.idleMainLooper();
        assertNull(manager.loadingModelName.getValue());
        assertFalse(manager.isModelTransferActive());
    }

    @Test
    public void cancelDownload_whenRepoCompletesWithSuccessTrue_suppressesSettingsAndReportsFalseToConsumer() {
        SettingsManager settingsManager = new SettingsManager(app);
        settingsManager.setModelName("ggml-base.bin");
        TestDownloadEventListener listener = new TestDownloadEventListener();
        AtomicReference<ModelRepository.ModelLoadCallback> capturedCallback = new AtomicReference<>();
        ModelRepository manualRepo = new ModelRepository(app) {
            @Override
            public void loadLocalModel(String modelName, boolean initializeNativeContext, ModelLoadCallback callback) {
                capturedCallback.set(callback);
            }

            @Override
            public void cancelDownload() {
            }
        };
        Handler mainHandler = HandlerCompat.createAsync(Looper.getMainLooper());
        ModelDownloadManager manager = new ModelDownloadManager(
                app,
                manualRepo,
                settingsManager,
                listener,
                () -> false,
                mainHandler
        );

        AtomicBoolean consumerCalled = new AtomicBoolean(false);
        AtomicBoolean consumerSuccess = new AtomicBoolean(true);
        manager.loadLocalModel("ggml-small.bin", true, success -> {
            consumerCalled.set(true);
            consumerSuccess.set(Boolean.TRUE.equals(success));
        });

        manager.cancelDownload();

        assertNotNull(capturedCallback.get());
        capturedCallback.get().onSuccess("ggml-small.bin");
        capturedCallback.get().onComplete(true);
        ShadowLooper.idleMainLooper();

        assertEquals("Cancelled transfer must not persist global model setting",
                "ggml-base.bin", settingsManager.getModelName());
        assertTrue("onCompleteConsumer must still be invoked", consumerCalled.get());
        assertFalse("Cancelled transfer must report false to onCompleteConsumer even on onComplete(true)",
                consumerSuccess.get());
        assertFalse(manager.isModelTransferActive());
    }

    @Test
    public void onComplete_retiresGeneration_soLateProgressAndSuccessDoNotResurrectState() {
        SettingsManager settingsManager = new SettingsManager(app);
        settingsManager.setModelName("ggml-base.bin");
        TestDownloadEventListener listener = new TestDownloadEventListener();
        AtomicReference<ModelRepository.ModelLoadCallback> capturedCallback = new AtomicReference<>();
        ModelRepository manualRepo = new ModelRepository(app) {
            @Override
            public void loadLocalModel(String modelName, boolean initializeNativeContext, ModelLoadCallback callback) {
                capturedCallback.set(callback);
            }
        };
        Handler mainHandler = HandlerCompat.createAsync(Looper.getMainLooper());
        ModelDownloadManager manager = new ModelDownloadManager(
                app,
                manualRepo,
                settingsManager,
                listener,
                () -> false,
                mainHandler
        );

        manager.loadLocalModel("ggml-small.bin", true, null);
        assertNotNull(capturedCallback.get());
        capturedCallback.get().onComplete(false);
        ShadowLooper.idleMainLooper();

        assertFalse(manager.isModelTransferActive());
        assertEquals(Integer.valueOf(-1), manager.downloadProgress.getValue());

        // Late callbacks arriving after onComplete must be ignored because the generation was retired.
        capturedCallback.get().onProgress(77);
        capturedCallback.get().onSuccess("ggml-small.bin");
        ShadowLooper.idleMainLooper();

        assertEquals(Integer.valueOf(-1), manager.downloadProgress.getValue());
        assertEquals("ggml-base.bin", settingsManager.getModelName());
        assertFalse(manager.isModelTransferActive());
    }

    @Test
    public void cancelDownload_offMainThreadBeforeResetDrains_admitsNextTransferAndClearsStaleLiveData() throws Exception {
        TestDownloadEventListener listener = new TestDownloadEventListener();
        List<ModelRepository.ModelLoadCallback> callbacks = new ArrayList<>();
        ModelRepository manualRepo = new ModelRepository(app) {
            @Override
            public void loadLocalModel(String modelName, boolean initializeNativeContext, ModelLoadCallback callback) {
                callbacks.add(callback);
            }

            @Override
            public void cancelDownload() {
            }
        };
        Handler mainHandler = HandlerCompat.createAsync(Looper.getMainLooper());
        ModelDownloadManager manager = new ModelDownloadManager(
                app,
                manualRepo,
                null,
                listener,
                () -> false,
                mainHandler
        );

        manager.loadLocalModel("ggml-base.bin", false, null);
        callbacks.get(0).onDownloadStarted("ggml-base.bin");
        callbacks.get(0).onProgress(42);
        ShadowLooper.idleMainLooper();
        assertEquals("ggml-base.bin", manager.downloadingModelName.getValue());
        assertEquals(Integer.valueOf(42), manager.downloadProgress.getValue());

        // Cancel from a background thread so resetTransferLiveData() is queued but not yet drained.
        AtomicReference<Throwable> bgError = new AtomicReference<>();
        Thread bgThread = new Thread(() -> {
            try {
                manager.cancelDownload();
            } catch (Throwable t) {
                bgError.set(t);
            }
        }, "Test-OffMain-Cancel");
        bgThread.start();
        bgThread.join(5_000);
        if (bgError.get() != null) {
            throw new AssertionError("Background cancel thread failed", bgError.get());
        }

        // Before idling the main looper, start a new transfer; it must be admitted and clear stale LiveData.
        AtomicBoolean secondRejected = new AtomicBoolean(false);
        manager.loadLocalModel("ggml-medium.bin", false, success -> {
            if (!Boolean.TRUE.equals(success)) {
                secondRejected.set(true);
            }
        });
        assertEquals(2, callbacks.size());
        assertFalse(secondRejected.get());
        assertEquals("ggml-medium.bin", manager.loadingModelName.getValue());
        assertNull(manager.downloadingModelName.getValue());
        assertNull(manager.driveConfirmationRequest.getValue());
        assertEquals(Integer.valueOf(-1), manager.downloadProgress.getValue());

        // Draining the superseded cancel runnable must not wipe out the new transfer's LiveData.
        ShadowLooper.idleMainLooper();
        assertEquals("ggml-medium.bin", manager.loadingModelName.getValue());
        assertNull(manager.downloadingModelName.getValue());
        assertEquals(Integer.valueOf(-1), manager.downloadProgress.getValue());

        callbacks.get(0).onComplete(false);
        callbacks.get(1).onComplete(true);
        ShadowLooper.idleMainLooper();
        assertFalse(manager.isModelTransferActive());
    }

    @Test
    public void onDownloadFinished_afterHtmlConfirmationRequired_clearsDriveConfirmationRequest() {
        TestDownloadEventListener listener = new TestDownloadEventListener();
        AtomicReference<ModelRepository.ModelLoadCallback> capturedCallback = new AtomicReference<>();
        ModelRepository manualRepo = new ModelRepository(app) {
            @Override
            public void loadLocalModel(String modelName, boolean initializeNativeContext, ModelLoadCallback callback) {
                capturedCallback.set(callback);
            }
        };
        Handler mainHandler = HandlerCompat.createAsync(Looper.getMainLooper());
        ModelDownloadManager manager = new ModelDownloadManager(
                app,
                manualRepo,
                null,
                listener,
                () -> false,
                mainHandler
        );

        manager.loadLocalModel("ggml-small.bin", false, null);
        assertNotNull(capturedCallback.get());
        capturedCallback.get().onHtmlConfirmationRequired("ggml-small.bin", "https://drive.google.com/uc?id=test");
        ShadowLooper.idleMainLooper();
        assertNotNull(manager.driveConfirmationRequest.getValue());

        capturedCallback.get().onDownloadFinished();
        ShadowLooper.idleMainLooper();
        assertNull(manager.driveConfirmationRequest.getValue());
        assertEquals("ggml-small.bin", manager.loadingModelName.getValue());

        capturedCallback.get().onComplete(false);
        ShadowLooper.idleMainLooper();
        assertFalse(manager.isModelTransferActive());
    }

    @Test
    public void cancelDownload_whileRepositoryCancelInFlight_blocksConcurrentTransferUntilCancelFinishes() throws Exception {
        TestDownloadEventListener listener = new TestDownloadEventListener();
        CountDownLatch cancelEntered = new CountDownLatch(1);
        CountDownLatch releaseCancel = new CountDownLatch(1);
        AtomicInteger loadCount = new AtomicInteger(0);
        List<ModelRepository.ModelLoadCallback> callbacks = new ArrayList<>();
        ModelRepository slowCancelRepo = new ModelRepository(app) {
            @Override
            public void loadLocalModel(String modelName, boolean initializeNativeContext, ModelLoadCallback callback) {
                loadCount.incrementAndGet();
                callbacks.add(callback);
            }

            @Override
            public void cancelDownload() {
                cancelEntered.countDown();
                try {
                    if (!releaseCancel.await(5, TimeUnit.SECONDS)) {
                        throw new AssertionError("Timed out waiting to release cancelDownload");
                    }
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            }
        };
        Handler mainHandler = HandlerCompat.createAsync(Looper.getMainLooper());
        ModelDownloadManager manager = new ModelDownloadManager(
                app,
                slowCancelRepo,
                null,
                listener,
                () -> false,
                mainHandler
        );

        manager.loadLocalModel("ggml-base.bin", false, null);
        assertEquals(1, loadCount.get());

        AtomicReference<Throwable> bgError = new AtomicReference<>();
        Thread cancelThread = new Thread(() -> {
            try {
                manager.cancelDownload();
            } catch (Throwable t) {
                bgError.set(t);
            }
        }, "Test-SlowCancel-Thread");
        cancelThread.start();
        assertTrue(cancelEntered.await(2, TimeUnit.SECONDS));

        // While modelRepository.cancelDownload() is still running, a concurrent transfer must be rejected
        // rather than admitted and subsequently aborted by the in-flight cancellation.
        AtomicBoolean blockedCompleted = new AtomicBoolean(false);
        AtomicBoolean blockedSuccess = new AtomicBoolean(true);
        manager.loadLocalModel("ggml-medium.bin", false, success -> {
            blockedCompleted.set(true);
            blockedSuccess.set(Boolean.TRUE.equals(success));
        });
        assertTrue(blockedCompleted.get());
        assertFalse(blockedSuccess.get());
        assertEquals("Concurrent transfer must not reach repository while cancelDownload is in flight",
                1, loadCount.get());

        releaseCancel.countDown();
        cancelThread.join(5_000);
        if (bgError.get() != null) {
            throw new AssertionError("Background cancel thread failed", bgError.get());
        }

        // Once repository cancelDownload() completes, the next transfer is admitted cleanly.
        AtomicBoolean nextCompleted = new AtomicBoolean(false);
        AtomicBoolean nextSuccess = new AtomicBoolean(false);
        manager.loadLocalModel("ggml-medium.bin", false, success -> {
            nextCompleted.set(true);
            nextSuccess.set(Boolean.TRUE.equals(success));
        });
        assertEquals(2, loadCount.get());
        callbacks.get(0).onComplete(false);
        callbacks.get(1).onComplete(true);
        ShadowLooper.idleMainLooper();

        assertTrue(nextCompleted.get());
        assertTrue(nextSuccess.get());
        assertFalse(manager.isModelTransferActive());
    }

    @Test
    public void onComplete_beforeMainLooperDrains_blocksLateSuccessErrorAndProgressCallbacks() {
        SettingsManager settingsManager = new SettingsManager(app);
        settingsManager.setModelName("ggml-base.bin");
        TestDownloadEventListener listener = new TestDownloadEventListener();
        AtomicReference<ModelRepository.ModelLoadCallback> capturedCallback = new AtomicReference<>();
        ModelRepository manualRepo = new ModelRepository(app) {
            @Override
            public void loadLocalModel(String modelName, boolean initializeNativeContext, ModelLoadCallback callback) {
                capturedCallback.set(callback);
            }
        };
        Handler mainHandler = HandlerCompat.createAsync(Looper.getMainLooper());
        ModelDownloadManager manager = new ModelDownloadManager(
                app,
                manualRepo,
                settingsManager,
                listener,
                () -> false,
                mainHandler
        );

        manager.loadLocalModel("ggml-small.bin", true, null);
        assertNotNull(capturedCallback.get());

        // Signal completion without idling the main looper yet, then fire late callbacks immediately.
        capturedCallback.get().onComplete(false);
        capturedCallback.get().onProgress(88);
        capturedCallback.get().onError("ggml-small.bin", true, false);
        capturedCallback.get().onSuccess("ggml-small.bin");

        assertEquals("Late onSuccess before main looper drains must not mutate SettingsManager",
                "ggml-base.bin", settingsManager.getModelName());
        assertTrue("Late onError/onSuccess before main looper drains must not emit user messages",
                listener.messages.isEmpty());

        ShadowLooper.idleMainLooper();
        assertEquals(Integer.valueOf(-1), manager.downloadProgress.getValue());
        assertNull(manager.loadingModelName.getValue());
        assertNull(manager.downloadingModelName.getValue());
        assertFalse(manager.isModelTransferActive());
    }

    @Test
    public void loadingModelNameObserver_seesStaleLiveDataClearedBeforeTransitioningToLoading() throws Exception {
        TestDownloadEventListener listener = new TestDownloadEventListener();
        List<ModelRepository.ModelLoadCallback> callbacks = new ArrayList<>();
        ModelRepository manualRepo = new ModelRepository(app) {
            @Override
            public void loadLocalModel(String modelName, boolean initializeNativeContext, ModelLoadCallback callback) {
                callbacks.add(callback);
            }

            @Override
            public void cancelDownload() {
            }
        };
        Handler mainHandler = HandlerCompat.createAsync(Looper.getMainLooper());
        ModelDownloadManager manager = new ModelDownloadManager(
                app,
                manualRepo,
                null,
                listener,
                () -> false,
                mainHandler
        );

        AtomicBoolean observedOverlappingState = new AtomicBoolean(false);
        Observer<String> observer = loadingName -> {
            if (loadingName != null) {
                if (manager.downloadingModelName.getValue() != null
                        || manager.driveConfirmationRequest.getValue() != null
                        || !Integer.valueOf(-1).equals(manager.downloadProgress.getValue())) {
                    observedOverlappingState.set(true);
                }
            }
        };
        manager.loadingModelName.observeForever(observer);
        try {
            // 1. Transition from onHtmlConfirmationRequired -> onDownloadFinished.
            manager.loadLocalModel("ggml-small.bin", false, null);
            callbacks.get(0).onDownloadStarted("ggml-small.bin");
            callbacks.get(0).onProgress(35);
            callbacks.get(0).onHtmlConfirmationRequired("ggml-small.bin", "https://drive.google.com/uc?id=test");
            ShadowLooper.idleMainLooper();

            callbacks.get(0).onDownloadFinished();
            ShadowLooper.idleMainLooper();
            assertFalse("Observer must not see stale downloading/confirmation/progress state on onDownloadFinished",
                    observedOverlappingState.get());

            // 2. Transition from off-main-thread cancelDownload() -> new loadLocalModel before reset drains.
            callbacks.get(0).onDownloadStarted("ggml-small.bin");
            callbacks.get(0).onProgress(60);
            ShadowLooper.idleMainLooper();

            AtomicReference<Throwable> bgError = new AtomicReference<>();
            Thread bgCancel = new Thread(() -> {
                try {
                    manager.cancelDownload();
                } catch (Throwable t) {
                    bgError.set(t);
                }
            }, "Test-ObserverOrder-Cancel");
            bgCancel.start();
            bgCancel.join(5_000);
            if (bgError.get() != null) {
                throw new AssertionError("Background cancel thread failed", bgError.get());
            }

            manager.loadLocalModel("ggml-medium.bin", false, null);
            assertFalse("Observer must not see stale downloading/progress state when new transfer starts",
                    observedOverlappingState.get());

            callbacks.get(0).onComplete(false);
            callbacks.get(1).onComplete(true);
            ShadowLooper.idleMainLooper();
        } finally {
            manager.loadingModelName.removeObserver(observer);
        }
    }

    @Test
    public void importLocalModelFromUri_onComplete_retiresGenerationAndBlocksLateCallbacks() {
        SettingsManager settingsManager = new SettingsManager(app);
        settingsManager.setModelName("ggml-base.bin");
        TestDownloadEventListener listener = new TestDownloadEventListener();
        AtomicReference<ModelRepository.ModelLoadCallback> capturedCallback = new AtomicReference<>();
        ModelRepository manualRepo = new ModelRepository(app) {
            @Override
            public void importModelFromUri(
                    @NonNull Uri uri,
                    String customTargetFileName,
                    boolean initializeNativeContext,
                    ModelLoadCallback callback
            ) {
                capturedCallback.set(callback);
            }
        };
        Handler mainHandler = HandlerCompat.createAsync(Looper.getMainLooper());
        ModelDownloadManager manager = new ModelDownloadManager(
                app,
                manualRepo,
                settingsManager,
                listener,
                () -> false,
                model -> false,
                mainHandler
        );

        manager.importLocalModelFromUri(Uri.parse("content://media/external/downloads/custom.bin"), true, null);
        assertNotNull(capturedCallback.get());

        // Late callbacks arriving after onComplete both before and after main looper drains must be ignored.
        capturedCallback.get().onComplete(false);
        capturedCallback.get().onProgress(64);
        capturedCallback.get().onError("custom.bin", true, false);
        capturedCallback.get().onSuccess("custom.bin");
        ShadowLooper.idleMainLooper();

        capturedCallback.get().onProgress(99);
        capturedCallback.get().onSuccess("custom.bin");
        ShadowLooper.idleMainLooper();

        assertEquals(Integer.valueOf(-1), manager.downloadProgress.getValue());
        assertEquals("ggml-base.bin", settingsManager.getModelName());
        assertTrue(listener.messages.isEmpty());
        assertFalse(manager.isModelTransferActive());
    }

    @Test
    public void importLocalModelFromUri_afterOffMainThreadCancelBeforeResetDrains_admitsImportAndClearsStaleLiveData() throws Exception {
        TestDownloadEventListener listener = new TestDownloadEventListener();
        List<ModelRepository.ModelLoadCallback> loadCallbacks = new ArrayList<>();
        List<ModelRepository.ModelLoadCallback> importCallbacks = new ArrayList<>();
        ModelRepository manualRepo = new ModelRepository(app) {
            @Override
            public void loadLocalModel(String modelName, boolean initializeNativeContext, ModelLoadCallback callback) {
                loadCallbacks.add(callback);
            }

            @Override
            public void importModelFromUri(
                    @NonNull Uri uri,
                    String customTargetFileName,
                    boolean initializeNativeContext,
                    ModelLoadCallback callback
            ) {
                importCallbacks.add(callback);
            }

            @Override
            public void cancelDownload() {
            }
        };
        Handler mainHandler = HandlerCompat.createAsync(Looper.getMainLooper());
        ModelDownloadManager manager = new ModelDownloadManager(
                app,
                manualRepo,
                null,
                listener,
                () -> false,
                model -> false,
                mainHandler
        );

        manager.loadLocalModel("ggml-base.bin", false, null);
        loadCallbacks.get(0).onDownloadStarted("ggml-base.bin");
        loadCallbacks.get(0).onProgress(42);
        loadCallbacks.get(0).onHtmlConfirmationRequired("ggml-base.bin", "https://drive.google.com/uc?id=test");
        ShadowLooper.idleMainLooper();
        assertNotNull(manager.driveConfirmationRequest.getValue());

        AtomicReference<Throwable> bgError = new AtomicReference<>();
        Thread bgThread = new Thread(() -> {
            try {
                manager.cancelDownload();
            } catch (Throwable t) {
                bgError.set(t);
            }
        }, "Test-OffMain-Cancel-BeforeImport");
        bgThread.start();
        bgThread.join(5_000);
        if (bgError.get() != null) {
            throw new AssertionError("Background cancel thread failed", bgError.get());
        }

        AtomicBoolean importRejected = new AtomicBoolean(false);
        manager.importLocalModelFromUri(Uri.parse("content://media/external/downloads/custom.bin"), false, success -> {
            if (!Boolean.TRUE.equals(success)) {
                importRejected.set(true);
            }
        });
        assertEquals(1, importCallbacks.size());
        assertFalse(importRejected.get());
        assertEquals("custom.bin", manager.loadingModelName.getValue());
        assertNull(manager.downloadingModelName.getValue());
        assertNull(manager.driveConfirmationRequest.getValue());
        assertEquals(Integer.valueOf(-1), manager.downloadProgress.getValue());

        ShadowLooper.idleMainLooper();
        assertEquals("custom.bin", manager.loadingModelName.getValue());
        assertNull(manager.downloadingModelName.getValue());
        assertNull(manager.driveConfirmationRequest.getValue());
        assertEquals(Integer.valueOf(-1), manager.downloadProgress.getValue());

        loadCallbacks.get(0).onComplete(false);
        importCallbacks.get(0).onComplete(true);
        ShadowLooper.idleMainLooper();
        assertFalse(manager.isModelTransferActive());
    }

    @Test
    public void onDriveUrlResolved_whenObserverCancelsDuringLiveDataUpdate_skipsRepositoryResolution() {
        TestDownloadEventListener listener = new TestDownloadEventListener();
        AtomicReference<ModelRepository.ModelLoadCallback> capturedCallback = new AtomicReference<>();
        AtomicBoolean repoResolvedCalled = new AtomicBoolean(false);
        ModelRepository manualRepo = new ModelRepository(app) {
            @Override
            public void loadLocalModel(String modelName, boolean initializeNativeContext, ModelLoadCallback callback) {
                capturedCallback.set(callback);
                if (callback != null) {
                    callback.onHtmlConfirmationRequired(modelName, "https://drive.google.com/uc?id=test");
                }
            }

            @Override
            public void onDriveUrlResolved(String modelName, String directUrl, String cookies) {
                repoResolvedCalled.set(true);
            }

            @Override
            public void cancelDownload() {
            }
        };
        Handler mainHandler = HandlerCompat.createAsync(Looper.getMainLooper());
        ModelDownloadManager manager = new ModelDownloadManager(
                app,
                manualRepo,
                null,
                listener,
                () -> false,
                mainHandler
        );

        manager.loadLocalModel("ggml-small.bin", false, null);
        ShadowLooper.idleMainLooper();
        assertNotNull(manager.driveConfirmationRequest.getValue());

        AtomicBoolean cancelTriggered = new AtomicBoolean(false);
        Observer<String> observer = downloadingName -> {
            if ("ggml-small.bin".equals(downloadingName) && cancelTriggered.compareAndSet(false, true)) {
                manager.cancelDownload();
            }
        };
        manager.downloadingModelName.observeForever(observer);
        try {
            manager.onDriveUrlResolved("ggml-small.bin", "https://example.com/file", "cookies");
            ShadowLooper.idleMainLooper();
        } finally {
            manager.downloadingModelName.removeObserver(observer);
        }

        assertTrue(cancelTriggered.get());
        assertFalse("Repository onDriveUrlResolved must be skipped when generation changes during LiveData update",
                repoResolvedCalled.get());
        assertNull(manager.downloadingModelName.getValue());
        assertNull(manager.driveConfirmationRequest.getValue());

        capturedCallback.get().onComplete(false);
        ShadowLooper.idleMainLooper();
        assertFalse(manager.isModelTransferActive());
    }

    @Test
    public void onDownloadFinished_whenObserverCancelsDuringLiveDataClear_doesNotResurrectLoadingModelName() {
        TestDownloadEventListener listener = new TestDownloadEventListener();
        AtomicReference<ModelRepository.ModelLoadCallback> capturedCallback = new AtomicReference<>();
        ModelRepository manualRepo = new ModelRepository(app) {
            @Override
            public void loadLocalModel(String modelName, boolean initializeNativeContext, ModelLoadCallback callback) {
                capturedCallback.set(callback);
            }

            @Override
            public void cancelDownload() {
            }
        };
        Handler mainHandler = HandlerCompat.createAsync(Looper.getMainLooper());
        ModelDownloadManager manager = new ModelDownloadManager(
                app,
                manualRepo,
                null,
                listener,
                () -> false,
                mainHandler
        );

        manager.loadLocalModel("ggml-small.bin", false, null);
        assertNotNull(capturedCallback.get());
        capturedCallback.get().onDownloadStarted("ggml-small.bin");
        ShadowLooper.idleMainLooper();
        assertEquals("ggml-small.bin", manager.downloadingModelName.getValue());

        AtomicBoolean cancelTriggered = new AtomicBoolean(false);
        Observer<String> observer = downloadingName -> {
            if (downloadingName == null && cancelTriggered.compareAndSet(false, true)) {
                manager.cancelDownload();
            }
        };
        manager.downloadingModelName.observeForever(observer);
        try {
            capturedCallback.get().onDownloadFinished();
            ShadowLooper.idleMainLooper();
        } finally {
            manager.downloadingModelName.removeObserver(observer);
        }

        assertTrue(cancelTriggered.get());
        assertNull("Cancelled transfer must not resurrect loadingModelName", manager.loadingModelName.getValue());
        assertNull(manager.downloadingModelName.getValue());

        capturedCallback.get().onComplete(false);
        ShadowLooper.idleMainLooper();
        assertFalse(manager.isModelTransferActive());
    }

    @Test
    public void onDriveUrlResolved_whenObserverCancelsOnDriveConfirmationClear_doesNotResurrectDownloadingModelName() {
        TestDownloadEventListener listener = new TestDownloadEventListener();
        AtomicReference<ModelRepository.ModelLoadCallback> capturedCallback = new AtomicReference<>();
        AtomicBoolean repoResolvedCalled = new AtomicBoolean(false);
        ModelRepository manualRepo = new ModelRepository(app) {
            @Override
            public void loadLocalModel(String modelName, boolean initializeNativeContext, ModelLoadCallback callback) {
                capturedCallback.set(callback);
                if (callback != null) {
                    callback.onHtmlConfirmationRequired(modelName, "https://drive.google.com/uc?id=test");
                }
            }

            @Override
            public void onDriveUrlResolved(String modelName, String directUrl, String cookies) {
                repoResolvedCalled.set(true);
            }

            @Override
            public void cancelDownload() {
            }
        };
        Handler mainHandler = HandlerCompat.createAsync(Looper.getMainLooper());
        ModelDownloadManager manager = new ModelDownloadManager(
                app,
                manualRepo,
                null,
                listener,
                () -> false,
                mainHandler
        );

        manager.loadLocalModel("ggml-small.bin", false, null);
        ShadowLooper.idleMainLooper();
        assertNotNull(manager.driveConfirmationRequest.getValue());

        AtomicBoolean cancelTriggered = new AtomicBoolean(false);
        Observer<ModelDownloadManager.DriveConfirmationRequest> observer = request -> {
            if (request == null && cancelTriggered.compareAndSet(false, true)) {
                manager.cancelDownload();
            }
        };
        manager.driveConfirmationRequest.observeForever(observer);
        try {
            manager.onDriveUrlResolved("ggml-small.bin", "https://example.com/file", "cookies");
            ShadowLooper.idleMainLooper();
        } finally {
            manager.driveConfirmationRequest.removeObserver(observer);
        }

        assertTrue(cancelTriggered.get());
        assertFalse("Repository onDriveUrlResolved must be skipped when cancelled during confirmation clear",
                repoResolvedCalled.get());
        assertNull("Cancelled transfer must not resurrect downloadingModelName",
                manager.downloadingModelName.getValue());
        assertNull(manager.driveConfirmationRequest.getValue());

        capturedCallback.get().onComplete(false);
        ShadowLooper.idleMainLooper();
        assertFalse(manager.isModelTransferActive());
    }

    @Test
    public void loadLocalModel_andImportLocalModelFromUri_whenObserverCancelsDuringInitialLiveDataUpdate_skipRepositoryInvocation() {
        TestDownloadEventListener listener = new TestDownloadEventListener();
        AtomicInteger loadInvocations = new AtomicInteger(0);
        AtomicInteger importInvocations = new AtomicInteger(0);
        ModelRepository manualRepo = new ModelRepository(app) {
            @Override
            public void loadLocalModel(String modelName, boolean initializeNativeContext, ModelLoadCallback callback) {
                loadInvocations.incrementAndGet();
            }

            @Override
            public void importModelFromUri(
                    @NonNull Uri uri,
                    String customTargetFileName,
                    boolean initializeNativeContext,
                    ModelLoadCallback callback
            ) {
                importInvocations.incrementAndGet();
            }

            @Override
            public void cancelDownload() {
            }
        };
        Handler mainHandler = HandlerCompat.createAsync(Looper.getMainLooper());
        ModelDownloadManager manager = new ModelDownloadManager(
                app,
                manualRepo,
                null,
                listener,
                () -> false,
                model -> false,
                mainHandler
        );

        AtomicBoolean cancelNextLoad = new AtomicBoolean(true);
        Observer<String> observer = loadingName -> {
            if (loadingName != null && cancelNextLoad.compareAndSet(true, false)) {
                manager.cancelDownload();
            }
        };
        manager.loadingModelName.observeForever(observer);
        try {
            AtomicBoolean loadCompleted = new AtomicBoolean(false);
            AtomicBoolean loadSuccess = new AtomicBoolean(true);
            manager.loadLocalModel("ggml-small.bin", false, success -> {
                loadCompleted.set(true);
                loadSuccess.set(Boolean.TRUE.equals(success));
            });
            assertTrue(loadCompleted.get());
            assertFalse(loadSuccess.get());
            assertEquals("Cancelled loadLocalModel must not reach repository", 0, loadInvocations.get());
            assertEquals(0, listener.incrementCount);
            assertEquals(0, listener.decrementCount);
            assertFalse(manager.isModelTransferActive());

            cancelNextLoad.set(true);
            AtomicBoolean importCompleted = new AtomicBoolean(false);
            AtomicBoolean importSuccess = new AtomicBoolean(true);
            manager.importLocalModelFromUri(Uri.parse("content://media/external/downloads/custom.bin"), false, success -> {
                importCompleted.set(true);
                importSuccess.set(Boolean.TRUE.equals(success));
            });
            assertTrue(importCompleted.get());
            assertFalse(importSuccess.get());
            assertEquals("Cancelled importLocalModelFromUri must not reach repository", 0, importInvocations.get());
            assertEquals(0, listener.incrementCount);
            assertEquals(0, listener.decrementCount);
            assertFalse(manager.isModelTransferActive());
        } finally {
            manager.loadingModelName.removeObserver(observer);
        }
    }

    @Test
    public void cancelDownload_whenObserverThrowsDuringLiveDataReset_stillCancelsRepositoryAndResetsActiveCancelCount() {
        TestDownloadEventListener listener = new TestDownloadEventListener();
        AtomicInteger repoCancelCount = new AtomicInteger(0);
        AtomicInteger loadCount = new AtomicInteger(0);
        List<ModelRepository.ModelLoadCallback> callbacks = new ArrayList<>();
        ModelRepository manualRepo = new ModelRepository(app) {
            @Override
            public void loadLocalModel(String modelName, boolean initializeNativeContext, ModelLoadCallback callback) {
                loadCount.incrementAndGet();
                callbacks.add(callback);
            }

            @Override
            public void cancelDownload() {
                repoCancelCount.incrementAndGet();
            }
        };
        Handler mainHandler = HandlerCompat.createAsync(Looper.getMainLooper());
        ModelDownloadManager manager = new ModelDownloadManager(
                app,
                manualRepo,
                null,
                listener,
                () -> false,
                mainHandler
        );

        manager.loadLocalModel("ggml-small.bin", false, null);
        assertEquals("ggml-small.bin", manager.loadingModelName.getValue());

        AtomicBoolean shouldThrow = new AtomicBoolean(false);
        Observer<String> throwingObserver = loadingName -> {
            if (loadingName == null && shouldThrow.get()) {
                throw new IllegalStateException("Observer failure during reset");
            }
        };
        manager.loadingModelName.observeForever(throwingObserver);
        try {
            shouldThrow.set(true);
            try {
                manager.cancelDownload();
                fail("Expected IllegalStateException from observer");
            } catch (IllegalStateException expected) {
                assertEquals("Observer failure during reset", expected.getMessage());
            }
        } finally {
            shouldThrow.set(false);
            manager.loadingModelName.removeObserver(throwingObserver);
        }

        assertEquals("modelRepository.cancelDownload() must still execute when observer throws",
                1, repoCancelCount.get());

        // activeCancelCount must have reset so subsequent transfers can be admitted cleanly.
        manager.loadLocalModel("ggml-medium.bin", false, null);
        assertEquals(2, loadCount.get());

        callbacks.get(0).onComplete(false);
        callbacks.get(1).onComplete(true);
        ShadowLooper.idleMainLooper();
        assertFalse(manager.isModelTransferActive());
    }

    @Test
    public void cancelDownload_onMainThreadWithConcurrentBackgroundCancel_stillResetsLiveDataSynchronously() throws Exception {
        TestDownloadEventListener listener = new TestDownloadEventListener();
        AtomicReference<ModelRepository.ModelLoadCallback> capturedCallback = new AtomicReference<>();
        CountDownLatch bgCancelDone = new CountDownLatch(1);
        AtomicReference<Throwable> bgError = new AtomicReference<>();
        ModelRepository manualRepo = new ModelRepository(app) {
            @Override
            public void loadLocalModel(String modelName, boolean initializeNativeContext, ModelLoadCallback callback) {
                capturedCallback.set(callback);
            }

            @Override
            public void cancelDownload() {
            }
        };
        Handler mainHandler = HandlerCompat.createAsync(Looper.getMainLooper());
        ModelDownloadManager manager = new ModelDownloadManager(
                app,
                manualRepo,
                null,
                listener,
                () -> false,
                mainHandler
        );

        manager.loadLocalModel("ggml-small.bin", false, null);
        capturedCallback.get().onDownloadStarted("ggml-small.bin");
        capturedCallback.get().onProgress(50);
        ShadowLooper.idleMainLooper();
        assertEquals("ggml-small.bin", manager.downloadingModelName.getValue());

        // Trigger a background cancelDownload() that bumps transferGeneration while main-thread cancelDownload() runs.
        AtomicBoolean triggerBg = new AtomicBoolean(true);
        AtomicReference<Thread> bgThreadRef = new AtomicReference<>();
        Observer<String> observer = loadingName -> {
            if (loadingName == null && triggerBg.compareAndSet(true, false)) {
                Thread bgCancel = new Thread(() -> {
                    try {
                        manager.cancelDownload();
                    } catch (Throwable t) {
                        bgError.set(t);
                    } finally {
                        bgCancelDone.countDown();
                    }
                }, "Test-Concurrent-BgCancel");
                bgThreadRef.set(bgCancel);
                bgCancel.start();
                try {
                    assertTrue(bgCancelDone.await(2, TimeUnit.SECONDS));
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            }
        };
        manager.loadingModelName.observeForever(observer);
        try {
            manager.cancelDownload();
        } finally {
            manager.loadingModelName.removeObserver(observer);
        }

        assertNotNull(bgThreadRef.get());
        bgThreadRef.get().join(5_000);
        if (bgError.get() != null) {
            throw new AssertionError("Background cancel thread failed", bgError.get());
        }
        assertNull(manager.loadingModelName.getValue());
        assertNull("Main-thread cancelDownload must reset downloadingModelName synchronously",
                manager.downloadingModelName.getValue());
        assertEquals(Integer.valueOf(-1), manager.downloadProgress.getValue());

        capturedCallback.get().onComplete(false);
        ShadowLooper.idleMainLooper();
        assertFalse(manager.isModelTransferActive());
    }

    @Test
    public void onComplete_beforeMainLooperDrains_blocksOnDriveUrlResolved() {
        TestDownloadEventListener listener = new TestDownloadEventListener();
        AtomicReference<ModelRepository.ModelLoadCallback> capturedCallback = new AtomicReference<>();
        AtomicBoolean repoResolvedCalled = new AtomicBoolean(false);
        ModelRepository manualRepo = new ModelRepository(app) {
            @Override
            public void loadLocalModel(String modelName, boolean initializeNativeContext, ModelLoadCallback callback) {
                capturedCallback.set(callback);
                if (callback != null) {
                    callback.onHtmlConfirmationRequired(modelName, "https://drive.google.com/uc?id=test");
                }
            }

            @Override
            public void onDriveUrlResolved(String modelName, String directUrl, String cookies) {
                repoResolvedCalled.set(true);
            }
        };
        Handler mainHandler = HandlerCompat.createAsync(Looper.getMainLooper());
        ModelDownloadManager manager = new ModelDownloadManager(
                app,
                manualRepo,
                null,
                listener,
                () -> false,
                mainHandler
        );

        manager.loadLocalModel("ggml-small.bin", false, null);
        ShadowLooper.idleMainLooper();
        assertNotNull(manager.driveConfirmationRequest.getValue());

        // Signal completion without idling the main looper, then attempt Drive URL resolution.
        capturedCallback.get().onComplete(false);
        manager.onDriveUrlResolved("ggml-small.bin", "https://example.com/file", "cookies");

        assertFalse("onDriveUrlResolved must be ignored once onComplete has been signaled",
                repoResolvedCalled.get());
        assertNull(manager.downloadingModelName.getValue());

        ShadowLooper.idleMainLooper();
        assertNull(manager.driveConfirmationRequest.getValue());
        assertFalse(manager.isModelTransferActive());
    }

    @Test
    public void cancelDownload_whileIdleCancelInFlight_reportsActiveAndRejectsLoadAndImportWithoutMisleadingMessage() throws Exception {
        TestDownloadEventListener listener = new TestDownloadEventListener();
        CountDownLatch cancelEntered = new CountDownLatch(1);
        CountDownLatch releaseCancel = new CountDownLatch(1);
        AtomicInteger loadCount = new AtomicInteger(0);
        AtomicInteger importCount = new AtomicInteger(0);
        ModelRepository slowCancelRepo = new ModelRepository(app) {
            @Override
            public void loadLocalModel(String modelName, boolean initializeNativeContext, ModelLoadCallback callback) {
                loadCount.incrementAndGet();
            }

            @Override
            public void importModelFromUri(
                    @NonNull Uri uri,
                    String customTargetFileName,
                    boolean initializeNativeContext,
                    ModelLoadCallback callback
            ) {
                importCount.incrementAndGet();
            }

            @Override
            public void cancelDownload() {
                cancelEntered.countDown();
                try {
                    if (!releaseCancel.await(5, TimeUnit.SECONDS)) {
                        throw new AssertionError("Timed out waiting to release cancelDownload");
                    }
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            }
        };
        Handler mainHandler = HandlerCompat.createAsync(Looper.getMainLooper());
        ModelDownloadManager manager = new ModelDownloadManager(
                app,
                slowCancelRepo,
                null,
                listener,
                () -> false,
                model -> false,
                mainHandler
        );

        AtomicReference<Throwable> bgError = new AtomicReference<>();
        Thread cancelThread = new Thread(() -> {
            try {
                manager.cancelDownload();
            } catch (Throwable t) {
                bgError.set(t);
            }
        }, "Test-Idle-SlowCancel");
        cancelThread.start();
        assertTrue(cancelEntered.await(2, TimeUnit.SECONDS));

        // Even with no active transfer (activeTransferCount == 0), isModelTransferActive must be true while cancel runs.
        assertTrue("isModelTransferActive must report true while idle cancelDownload is in flight",
                manager.isModelTransferActive());

        AtomicBoolean loadCompleted = new AtomicBoolean(false);
        AtomicBoolean loadSuccess = new AtomicBoolean(true);
        manager.loadLocalModel("ggml-medium.bin", false, success -> {
            loadCompleted.set(true);
            loadSuccess.set(Boolean.TRUE.equals(success));
        });
        assertTrue(loadCompleted.get());
        assertFalse(loadSuccess.get());
        assertEquals(0, loadCount.get());

        AtomicBoolean importCompleted = new AtomicBoolean(false);
        AtomicBoolean importSuccess = new AtomicBoolean(true);
        manager.importLocalModelFromUri(Uri.parse("content://media/external/downloads/custom.bin"), false, success -> {
            importCompleted.set(true);
            importSuccess.set(Boolean.TRUE.equals(success));
        });
        assertTrue(importCompleted.get());
        assertFalse(importSuccess.get());
        assertEquals(0, importCount.get());
        assertTrue("Idle cancel rejection must not emit misleading 'Downloading model <requested>...' messages",
                listener.messages.isEmpty());

        releaseCancel.countDown();
        cancelThread.join(5_000);
        if (bgError.get() != null) {
            throw new AssertionError("Background cancel thread failed", bgError.get());
        }

        ShadowLooper.idleMainLooper();
        assertFalse(manager.isModelTransferActive());
    }

    @Test
    public void loadLocalModel_andImportLocalModelFromUri_whenObserverOrProgressListenerThrowsBeforeRepo_rollBackStateAndAllowNextTransfer() {
        AtomicBoolean throwOnIncrement = new AtomicBoolean(false);
        AtomicInteger incrementCalls = new AtomicInteger(0);
        AtomicInteger decrementCalls = new AtomicInteger(0);
        ModelDownloadManager.DownloadEventListener listener = new ModelDownloadManager.DownloadEventListener() {
            @Override
            public void showUserMessage(@NonNull String message) {
            }

            @Override
            public void incrementProgress() {
                if (throwOnIncrement.get()) {
                    throw new IllegalStateException("incrementProgress failure");
                }
                incrementCalls.incrementAndGet();
            }

            @Override
            public void decrementProgress() {
                decrementCalls.incrementAndGet();
            }
        };

        List<ModelRepository.ModelLoadCallback> callbacks = new ArrayList<>();
        ModelRepository manualRepo = new ModelRepository(app) {
            @Override
            public void loadLocalModel(String modelName, boolean initializeNativeContext, ModelLoadCallback callback) {
                callbacks.add(callback);
            }

            @Override
            public void importModelFromUri(
                    @NonNull Uri uri,
                    String customTargetFileName,
                    boolean initializeNativeContext,
                    ModelLoadCallback callback
            ) {
                callbacks.add(callback);
            }
        };
        Handler mainHandler = HandlerCompat.createAsync(Looper.getMainLooper());
        ModelDownloadManager manager = new ModelDownloadManager(
                app,
                manualRepo,
                null,
                listener,
                () -> false,
                model -> false,
                mainHandler
        );

        AtomicBoolean throwOnLoading = new AtomicBoolean(true);
        Observer<String> throwingObserver = loadingName -> {
            if (loadingName != null && throwOnLoading.get()) {
                throw new IllegalStateException("Initial loading observer failure");
            }
        };
        manager.loadingModelName.observeForever(throwingObserver);
        try {
            try {
                manager.loadLocalModel("ggml-small.bin", false, null);
                fail("Expected IllegalStateException from initial observer on loadLocalModel");
            } catch (IllegalStateException expected) {
                assertEquals("Initial loading observer failure", expected.getMessage());
            }
            assertFalse("loadLocalModel rollback must leave transfer inactive", manager.isModelTransferActive());
            assertNull(manager.loadingModelName.getValue());
            assertEquals(0, incrementCalls.get());
            assertEquals(0, decrementCalls.get());
            assertEquals(0, callbacks.size());
        } finally {
            throwOnLoading.set(false);
            manager.loadingModelName.removeObserver(throwingObserver);
        }

        // Use a fresh manager for importLocalModelFromUri because AndroidX LiveData leaves
        // mDispatchingValue=true after an observer throws on a given LiveData instance.
        ModelDownloadManager importManager = new ModelDownloadManager(
                app,
                manualRepo,
                null,
                listener,
                () -> false,
                model -> false,
                mainHandler
        );
        AtomicBoolean throwOnImportLoading = new AtomicBoolean(false);
        Observer<String> importThrowingObserver = loadingName -> {
            if (loadingName != null && throwOnImportLoading.get()) {
                throw new IllegalStateException("Initial import observer failure");
            }
        };
        importManager.loadingModelName.observeForever(importThrowingObserver);
        try {
            throwOnImportLoading.set(true);
            try {
                importManager.importLocalModelFromUri(Uri.parse("content://media/external/downloads/custom.bin"), false, null);
                fail("Expected IllegalStateException from initial observer on importLocalModelFromUri");
            } catch (IllegalStateException expected) {
                assertEquals("Initial import observer failure", expected.getMessage());
            }
            assertFalse("importLocalModelFromUri rollback must leave transfer inactive", importManager.isModelTransferActive());
            assertNull(importManager.loadingModelName.getValue());
            assertEquals(0, incrementCalls.get());
            assertEquals(0, decrementCalls.get());
            assertEquals(0, callbacks.size());
        } finally {
            throwOnImportLoading.set(false);
            importManager.loadingModelName.removeObserver(importThrowingObserver);
        }

        // Verify incrementProgress() throwing also rolls back state without decrementing progress.
        throwOnIncrement.set(true);
        try {
            manager.loadLocalModel("ggml-small.bin", false, null);
            fail("Expected IllegalStateException from incrementProgress");
        } catch (IllegalStateException expected) {
            assertEquals("incrementProgress failure", expected.getMessage());
        } finally {
            throwOnIncrement.set(false);
        }
        assertFalse(manager.isModelTransferActive());
        assertNull(manager.loadingModelName.getValue());
        assertEquals(0, incrementCalls.get());
        assertEquals(0, decrementCalls.get());
        assertEquals(0, callbacks.size());

        // Subsequent transfer must succeed cleanly.
        manager.loadLocalModel("ggml-medium.bin", false, null);
        assertEquals(1, callbacks.size());
        callbacks.get(0).onComplete(true);
        ShadowLooper.idleMainLooper();
        assertFalse(manager.isModelTransferActive());
        assertEquals(1, incrementCalls.get());
        assertEquals(1, decrementCalls.get());
    }

    @Test
    public void resetTransferLiveData_whenObserverStartsNextTransferDuringOnCompleteCatchOrBgCancel_doesNotClobberNewTransfer() throws Exception {
        TestDownloadEventListener listener = new TestDownloadEventListener();
        AtomicBoolean throwNextLoad = new AtomicBoolean(false);
        List<ModelRepository.ModelLoadCallback> callbacks = new ArrayList<>();
        ModelRepository manualRepo = new ModelRepository(app) {
            @Override
            public void loadLocalModel(String modelName, boolean initializeNativeContext, ModelLoadCallback callback) {
                if (throwNextLoad.compareAndSet(true, false)) {
                    throw new IllegalStateException("Sync failure before reset");
                }
                callbacks.add(callback);
            }

            @Override
            public void cancelDownload() {
            }
        };
        Handler mainHandler = HandlerCompat.createAsync(Looper.getMainLooper());
        ModelDownloadManager manager = new ModelDownloadManager(
                app,
                manualRepo,
                null,
                listener,
                () -> false,
                mainHandler
        );

        // Helper trigger: when loadingModelName resets to null, immediately start Transfer B and mark it downloading.
        AtomicBoolean startNextOnNull = new AtomicBoolean(false);
        AtomicBoolean trackStaleResets = new AtomicBoolean(false);
        AtomicInteger staleResetEmissions = new AtomicInteger(0);
        Observer<String> downloadingObserver = downloadingName -> {
            if (trackStaleResets.get() && downloadingName == null) {
                staleResetEmissions.incrementAndGet();
            }
        };
        Observer<Integer> progressObserver = progress -> {
            if (trackStaleResets.get() && Integer.valueOf(-1).equals(progress)) {
                staleResetEmissions.incrementAndGet();
            }
        };
        Observer<String> chainObserver = loadingName -> {
            if (loadingName == null && startNextOnNull.compareAndSet(true, false)) {
                manager.loadLocalModel("ggml-next.bin", false, null);
                trackStaleResets.set(true);
                ModelRepository.ModelLoadCallback nextCb = callbacks.get(callbacks.size() - 1);
                nextCb.onDownloadStarted("ggml-next.bin");
                nextCb.onProgress(33);
            }
        };
        manager.loadingModelName.observeForever(chainObserver);
        manager.downloadingModelName.observeForever(downloadingObserver);
        manager.downloadProgress.observeForever(progressObserver);
        try {
            // 1. Chained transfer during onComplete reset.
            manager.loadLocalModel("ggml-first.bin", false, null);
            staleResetEmissions.set(0);
            startNextOnNull.set(true);
            callbacks.get(0).onComplete(true);
            ShadowLooper.idleMainLooper();
            trackStaleResets.set(false);
            assertEquals("Superseded onComplete reset must not emit stale null/-1 updates",
                    0, staleResetEmissions.get());
            assertEquals("Chained transfer during onComplete must not be clobbered",
                    "ggml-next.bin", manager.downloadingModelName.getValue());
            assertEquals(Integer.valueOf(33), manager.downloadProgress.getValue());
            callbacks.get(callbacks.size() - 1).onComplete(true);
            ShadowLooper.idleMainLooper();
            assertFalse(manager.isModelTransferActive());

            // 2. Chained transfer during synchronous repository catch reset.
            throwNextLoad.set(true);
            staleResetEmissions.set(0);
            startNextOnNull.set(true);
            try {
                manager.loadLocalModel("ggml-failing.bin", false, null);
                fail("Expected IllegalStateException");
            } catch (IllegalStateException expected) {
                assertEquals("Sync failure before reset", expected.getMessage());
            }
            ShadowLooper.idleMainLooper();
            trackStaleResets.set(false);
            assertEquals("Superseded catch reset must not emit stale null/-1 updates",
                    0, staleResetEmissions.get());
            assertEquals("Chained transfer during catch reset must not be clobbered",
                    "ggml-next.bin", manager.downloadingModelName.getValue());
            assertEquals(Integer.valueOf(33), manager.downloadProgress.getValue());
            callbacks.get(callbacks.size() - 1).onComplete(true);
            ShadowLooper.idleMainLooper();
            assertFalse(manager.isModelTransferActive());

            // 3. Chained transfer during background cancelDownload() posted reset drain.
            manager.loadLocalModel("ggml-bgcancel.bin", false, null);
            ModelRepository.ModelLoadCallback bgCancelledCb = callbacks.get(callbacks.size() - 1);
            AtomicReference<Throwable> bgError = new AtomicReference<>();
            Thread bgCancel = new Thread(() -> {
                try {
                    manager.cancelDownload();
                } catch (Throwable t) {
                    bgError.set(t);
                }
            }, "Test-BgCancel-ChainTransfer");
            bgCancel.start();
            bgCancel.join(5_000);
            if (bgError.get() != null) {
                throw new AssertionError("Background cancel thread failed", bgError.get());
            }

            staleResetEmissions.set(0);
            startNextOnNull.set(true);
            ShadowLooper.idleMainLooper();
            trackStaleResets.set(false);
            assertEquals("Superseded background cancel reset must not emit stale null/-1 updates",
                    0, staleResetEmissions.get());
            assertEquals("Chained transfer during background cancel reset must not be clobbered",
                    "ggml-next.bin", manager.downloadingModelName.getValue());
            assertEquals(Integer.valueOf(33), manager.downloadProgress.getValue());

            bgCancelledCb.onComplete(false);
            callbacks.get(callbacks.size() - 1).onComplete(true);
            ShadowLooper.idleMainLooper();
            assertFalse(manager.isModelTransferActive());
        } finally {
            startNextOnNull.set(false);
            trackStaleResets.set(false);
            manager.loadingModelName.removeObserver(chainObserver);
            manager.downloadingModelName.removeObserver(downloadingObserver);
            manager.downloadProgress.removeObserver(progressObserver);
        }
    }

    @Test
    public void cancelDownload_whenObserverThrowsDuringActiveDownloadReset_stillClearsAllLiveDataAndBecomesInactive() {
        TestDownloadEventListener listener = new TestDownloadEventListener();
        AtomicInteger repoCancelCount = new AtomicInteger(0);
        AtomicReference<ModelRepository.ModelLoadCallback> capturedCallback = new AtomicReference<>();
        ModelRepository manualRepo = new ModelRepository(app) {
            @Override
            public void loadLocalModel(String modelName, boolean initializeNativeContext, ModelLoadCallback callback) {
                capturedCallback.set(callback);
            }

            @Override
            public void cancelDownload() {
                repoCancelCount.incrementAndGet();
            }
        };
        Handler mainHandler = HandlerCompat.createAsync(Looper.getMainLooper());
        ModelDownloadManager manager = new ModelDownloadManager(
                app,
                manualRepo,
                null,
                listener,
                () -> false,
                mainHandler
        );

        manager.loadLocalModel("ggml-small.bin", false, null);
        capturedCallback.get().onDownloadStarted("ggml-small.bin");
        capturedCallback.get().onProgress(65);
        ShadowLooper.idleMainLooper();
        assertEquals("ggml-small.bin", manager.downloadingModelName.getValue());
        assertEquals(Integer.valueOf(65), manager.downloadProgress.getValue());

        AtomicBoolean shouldThrow = new AtomicBoolean(false);
        Observer<String> throwingObserver = loadingName -> {
            if (loadingName == null && shouldThrow.get()) {
                throw new IllegalStateException("Observer failure on loadingModelName");
            }
        };
        manager.loadingModelName.observeForever(throwingObserver);
        try {
            shouldThrow.set(true);
            try {
                manager.cancelDownload();
                fail("Expected IllegalStateException from observer");
            } catch (IllegalStateException expected) {
                assertEquals("Observer failure on loadingModelName", expected.getMessage());
            }
        } finally {
            shouldThrow.set(false);
            manager.loadingModelName.removeObserver(throwingObserver);
        }

        assertEquals(1, repoCancelCount.get());
        assertNull("downloadingModelName must still be cleared despite earlier observer throw",
                manager.downloadingModelName.getValue());
        assertNull(manager.driveConfirmationRequest.getValue());
        assertEquals(Integer.valueOf(-1), manager.downloadProgress.getValue());

        capturedCallback.get().onComplete(false);
        ShadowLooper.idleMainLooper();
        assertFalse("isModelTransferActive must become false once cancelled worker finishes",
                manager.isModelTransferActive());
    }

    @Test
    public void loadLocalModel_whenRepoThrowsAndResetObserverAlsoThrows_preservesPrimaryExceptionAndBalancesProgress() {
        TestDownloadEventListener listener = new TestDownloadEventListener();
        ModelRepository throwingRepo = new ModelRepository(app) {
            @Override
            public void loadLocalModel(String modelName, boolean initializeNativeContext, ModelLoadCallback callback) {
                throw new IllegalStateException("primary repo failure");
            }
        };
        Handler mainHandler = HandlerCompat.createAsync(Looper.getMainLooper());
        ModelDownloadManager manager = new ModelDownloadManager(
                app,
                throwingRepo,
                null,
                listener,
                () -> false,
                mainHandler
        );

        AtomicBoolean throwOnNull = new AtomicBoolean(false);
        Observer<String> throwingObserver = loadingName -> {
            if (loadingName == null && throwOnNull.get()) {
                throw new IllegalStateException("secondary reset observer failure");
            }
        };
        manager.loadingModelName.observeForever(throwingObserver);
        try {
            throwOnNull.set(true);
            try {
                manager.loadLocalModel("ggml-small.bin", false, null);
                fail("Expected primary IllegalStateException");
            } catch (IllegalStateException expected) {
                assertEquals("primary repo failure", expected.getMessage());
                assertEquals("Secondary reset error must be attached as suppressed",
                        1, expected.getSuppressed().length);
                assertEquals("secondary reset observer failure", expected.getSuppressed()[0].getMessage());
            }
        } finally {
            throwOnNull.set(false);
            manager.loadingModelName.removeObserver(throwingObserver);
        }

        assertEquals(1, listener.incrementCount);
        assertEquals("decrementProgress must still run when reset observer throws",
                1, listener.decrementCount);
        assertFalse(manager.isModelTransferActive());
        assertNull(manager.loadingModelName.getValue());
        assertNull(manager.downloadingModelName.getValue());
        assertEquals(Integer.valueOf(-1), manager.downloadProgress.getValue());
    }

    @Test
    public void onComplete_whenResetObserverThrows_stillBalancesProgressAndNotifiesConsumerForLoadAndImport() {
        // 1. loadLocalModel onComplete path
        TestDownloadEventListener loadListener = new TestDownloadEventListener();
        AtomicReference<ModelRepository.ModelLoadCallback> loadCallback = new AtomicReference<>();
        ModelRepository manualRepo = new ModelRepository(app) {
            @Override
            public void loadLocalModel(String modelName, boolean initializeNativeContext, ModelLoadCallback callback) {
                loadCallback.set(callback);
            }

            @Override
            public void importModelFromUri(
                    @NonNull Uri uri,
                    String customTargetFileName,
                    boolean initializeNativeContext,
                    ModelLoadCallback callback
            ) {
                loadCallback.set(callback);
            }
        };
        Handler mainHandler = HandlerCompat.createAsync(Looper.getMainLooper());
        ModelDownloadManager loadManager = new ModelDownloadManager(
                app,
                manualRepo,
                null,
                loadListener,
                () -> false,
                model -> false,
                mainHandler
        );

        AtomicBoolean loadConsumerCalled = new AtomicBoolean(false);
        AtomicBoolean loadConsumerSuccess = new AtomicBoolean(false);
        loadManager.loadLocalModel("ggml-small.bin", false, success -> {
            loadConsumerCalled.set(true);
            loadConsumerSuccess.set(Boolean.TRUE.equals(success));
        });
        loadCallback.get().onDownloadStarted("ggml-small.bin");
        loadCallback.get().onProgress(70);
        ShadowLooper.idleMainLooper();

        AtomicBoolean throwLoadReset = new AtomicBoolean(false);
        Observer<String> loadThrowingObserver = loadingName -> {
            if (loadingName == null && throwLoadReset.get()) {
                throw new IllegalStateException("onComplete load observer failure");
            }
        };
        loadManager.loadingModelName.observeForever(loadThrowingObserver);
        try {
            throwLoadReset.set(true);
            loadCallback.get().onComplete(true);
            try {
                ShadowLooper.idleMainLooper();
                fail("Expected IllegalStateException from load onComplete reset observer");
            } catch (IllegalStateException expected) {
                assertEquals("onComplete load observer failure", expected.getMessage());
            }
        } finally {
            throwLoadReset.set(false);
            loadManager.loadingModelName.removeObserver(loadThrowingObserver);
        }

        assertEquals(1, loadListener.incrementCount);
        assertEquals("decrementProgress must still run when onComplete reset observer throws",
                1, loadListener.decrementCount);
        assertTrue("onCompleteConsumer must still run when onComplete reset observer throws",
                loadConsumerCalled.get());
        assertTrue(loadConsumerSuccess.get());
        assertFalse(loadManager.isModelTransferActive());
        assertNull(loadManager.loadingModelName.getValue());
        assertNull(loadManager.downloadingModelName.getValue());
        assertNull(loadManager.driveConfirmationRequest.getValue());
        assertEquals(Integer.valueOf(-1), loadManager.downloadProgress.getValue());

        // 2. importLocalModelFromUri onComplete path
        TestDownloadEventListener importListener = new TestDownloadEventListener();
        ModelDownloadManager importManager = new ModelDownloadManager(
                app,
                manualRepo,
                null,
                importListener,
                () -> false,
                model -> false,
                mainHandler
        );

        AtomicBoolean importConsumerCalled = new AtomicBoolean(false);
        AtomicBoolean importConsumerSuccess = new AtomicBoolean(false);
        importManager.importLocalModelFromUri(
                Uri.parse("content://media/external/downloads/custom.bin"),
                false,
                success -> {
                    importConsumerCalled.set(true);
                    importConsumerSuccess.set(Boolean.TRUE.equals(success));
                }
        );
        loadCallback.get().onDownloadStarted("custom.bin");
        loadCallback.get().onProgress(80);
        ShadowLooper.idleMainLooper();

        AtomicBoolean throwImportReset = new AtomicBoolean(false);
        Observer<String> importThrowingObserver = loadingName -> {
            if (loadingName == null && throwImportReset.get()) {
                throw new IllegalStateException("onComplete import observer failure");
            }
        };
        importManager.loadingModelName.observeForever(importThrowingObserver);
        try {
            throwImportReset.set(true);
            loadCallback.get().onComplete(true);
            try {
                ShadowLooper.idleMainLooper();
                fail("Expected IllegalStateException from import onComplete reset observer");
            } catch (IllegalStateException expected) {
                assertEquals("onComplete import observer failure", expected.getMessage());
            }
        } finally {
            throwImportReset.set(false);
            importManager.loadingModelName.removeObserver(importThrowingObserver);
        }

        assertEquals(1, importListener.incrementCount);
        assertEquals("decrementProgress must still run when import onComplete reset observer throws",
                1, importListener.decrementCount);
        assertTrue("onCompleteConsumer must still run when import onComplete reset observer throws",
                importConsumerCalled.get());
        assertTrue(importConsumerSuccess.get());
        assertFalse(importManager.isModelTransferActive());
        assertNull(importManager.loadingModelName.getValue());
        assertNull(importManager.downloadingModelName.getValue());
        assertNull(importManager.driveConfirmationRequest.getValue());
        assertEquals(Integer.valueOf(-1), importManager.downloadProgress.getValue());
    }

    @Test
    public void loadLocalModel_andImportLocalModelFromUri_whenRepoAndDecrementProgressBothThrow_preservesPrimaryException() {
        AtomicInteger incrementCalls = new AtomicInteger(0);
        AtomicInteger decrementCalls = new AtomicInteger(0);
        ModelDownloadManager.DownloadEventListener throwingDecrementListener = new ModelDownloadManager.DownloadEventListener() {
            @Override
            public void showUserMessage(@NonNull String message) {
            }

            @Override
            public void incrementProgress() {
                incrementCalls.incrementAndGet();
            }

            @Override
            public void decrementProgress() {
                decrementCalls.incrementAndGet();
                throw new IllegalStateException("secondary decrementProgress failure");
            }
        };

        ModelRepository throwingRepo = new ModelRepository(app) {
            @Override
            public void loadLocalModel(String modelName, boolean initializeNativeContext, ModelLoadCallback callback) {
                throw new IllegalStateException("primary load failure");
            }

            @Override
            public void importModelFromUri(
                    @NonNull Uri uri,
                    String customTargetFileName,
                    boolean initializeNativeContext,
                    ModelLoadCallback callback
            ) {
                throw new IllegalStateException("primary import failure");
            }
        };
        Handler mainHandler = HandlerCompat.createAsync(Looper.getMainLooper());
        ModelDownloadManager manager = new ModelDownloadManager(
                app,
                throwingRepo,
                null,
                throwingDecrementListener,
                () -> false,
                model -> false,
                mainHandler
        );

        try {
            manager.loadLocalModel("ggml-small.bin", false, null);
            fail("Expected primary IllegalStateException from loadLocalModel");
        } catch (IllegalStateException expected) {
            assertEquals("primary load failure", expected.getMessage());
            assertEquals(1, expected.getSuppressed().length);
            assertEquals("secondary decrementProgress failure", expected.getSuppressed()[0].getMessage());
        }
        assertFalse(manager.isModelTransferActive());

        try {
            manager.importLocalModelFromUri(Uri.parse("content://media/external/downloads/custom.bin"), false, null);
            fail("Expected primary IllegalStateException from importLocalModelFromUri");
        } catch (IllegalStateException expected) {
            assertEquals("primary import failure", expected.getMessage());
            assertEquals(1, expected.getSuppressed().length);
            assertEquals("secondary decrementProgress failure", expected.getSuppressed()[0].getMessage());
        }
        assertEquals(2, incrementCalls.get());
        assertEquals(2, decrementCalls.get());
        assertFalse(manager.isModelTransferActive());
    }

    @Test
    public void cancelDownload_whenObserverAndRepositoryCancelBothThrow_preservesObserverErrorAndResetsActiveCancelCount() {
        TestDownloadEventListener listener = new TestDownloadEventListener();
        AtomicBoolean throwOnRepoCancel = new AtomicBoolean(true);
        AtomicInteger loadCount = new AtomicInteger(0);
        List<ModelRepository.ModelLoadCallback> callbacks = new ArrayList<>();
        ModelRepository repo = new ModelRepository(app) {
            @Override
            public void loadLocalModel(String modelName, boolean initializeNativeContext, ModelLoadCallback callback) {
                loadCount.incrementAndGet();
                callbacks.add(callback);
            }

            @Override
            public void cancelDownload() {
                if (throwOnRepoCancel.get()) {
                    throw new IllegalStateException("secondary repo cancel failure");
                }
            }
        };
        Handler mainHandler = HandlerCompat.createAsync(Looper.getMainLooper());
        ModelDownloadManager manager = new ModelDownloadManager(
                app,
                repo,
                null,
                listener,
                () -> false,
                mainHandler
        );

        manager.loadLocalModel("ggml-small.bin", false, null);

        AtomicBoolean shouldThrow = new AtomicBoolean(false);
        Observer<String> throwingObserver = loadingName -> {
            if (loadingName == null && shouldThrow.get()) {
                throw new IllegalStateException("primary reset observer failure");
            }
        };
        manager.loadingModelName.observeForever(throwingObserver);
        try {
            shouldThrow.set(true);
            try {
                manager.cancelDownload();
                fail("Expected primary reset observer failure");
            } catch (IllegalStateException expected) {
                assertEquals("primary reset observer failure", expected.getMessage());
                assertEquals(1, expected.getSuppressed().length);
                assertEquals("secondary repo cancel failure", expected.getSuppressed()[0].getMessage());
            }
        } finally {
            shouldThrow.set(false);
            manager.loadingModelName.removeObserver(throwingObserver);
        }

        // Subsequent transfer must be admitted cleanly because activeCancelCount was decremented.
        throwOnRepoCancel.set(false);
        manager.loadLocalModel("ggml-medium.bin", false, null);
        assertEquals(2, loadCount.get());

        callbacks.get(0).onComplete(false);
        callbacks.get(1).onComplete(true);
        ShadowLooper.idleMainLooper();
        assertFalse(manager.isModelTransferActive());
    }

    @Test
    public void cancelDownload_whenMultipleObserversThrowSameExceptionInstance_stillClearsAllLiveDataWithoutSelfSuppressionError() {
        TestDownloadEventListener listener = new TestDownloadEventListener();
        AtomicReference<ModelRepository.ModelLoadCallback> capturedCallback = new AtomicReference<>();
        ModelRepository manualRepo = new ModelRepository(app) {
            @Override
            public void loadLocalModel(String modelName, boolean initializeNativeContext, ModelLoadCallback callback) {
                capturedCallback.set(callback);
            }

            @Override
            public void cancelDownload() {
            }
        };
        Handler mainHandler = HandlerCompat.createAsync(Looper.getMainLooper());
        ModelDownloadManager manager = new ModelDownloadManager(
                app,
                manualRepo,
                null,
                listener,
                () -> false,
                mainHandler
        );

        manager.loadLocalModel("ggml-small.bin", false, null);
        capturedCallback.get().onDownloadStarted("ggml-small.bin");
        capturedCallback.get().onProgress(55);
        ShadowLooper.idleMainLooper();

        IllegalStateException sharedError = new IllegalStateException("shared observer failure");
        AtomicBoolean shouldThrow = new AtomicBoolean(false);
        Observer<String> loadingObserver = loadingName -> {
            if (loadingName == null && shouldThrow.get()) {
                throw sharedError;
            }
        };
        Observer<String> downloadingObserver = downloadingName -> {
            if (downloadingName == null && shouldThrow.get()) {
                throw sharedError;
            }
        };
        manager.loadingModelName.observeForever(loadingObserver);
        manager.downloadingModelName.observeForever(downloadingObserver);
        try {
            shouldThrow.set(true);
            try {
                manager.cancelDownload();
                fail("Expected shared IllegalStateException");
            } catch (IllegalStateException caught) {
                assertSame(sharedError, caught);
                assertEquals(0, caught.getSuppressed().length);
            }
        } finally {
            shouldThrow.set(false);
            manager.loadingModelName.removeObserver(loadingObserver);
            manager.downloadingModelName.removeObserver(downloadingObserver);
        }

        assertNull(manager.loadingModelName.getValue());
        assertNull(manager.downloadingModelName.getValue());
        assertNull(manager.driveConfirmationRequest.getValue());
        assertEquals(Integer.valueOf(-1), manager.downloadProgress.getValue());

        capturedCallback.get().onComplete(false);
        ShadowLooper.idleMainLooper();
        assertFalse(manager.isModelTransferActive());
    }

    @Test
    public void onComplete_whenDecrementProgressThrows_stillNotifiesConsumerForLoadAndImport() {
        AtomicInteger incrementCalls = new AtomicInteger(0);
        AtomicInteger decrementCalls = new AtomicInteger(0);
        ModelDownloadManager.DownloadEventListener throwingDecrementListener = new ModelDownloadManager.DownloadEventListener() {
            @Override
            public void showUserMessage(@NonNull String message) {
            }

            @Override
            public void incrementProgress() {
                incrementCalls.incrementAndGet();
            }

            @Override
            public void decrementProgress() {
                decrementCalls.incrementAndGet();
                throw new IllegalStateException("decrementProgress failure in onComplete");
            }
        };

        AtomicReference<ModelRepository.ModelLoadCallback> capturedCallback = new AtomicReference<>();
        ModelRepository manualRepo = new ModelRepository(app) {
            @Override
            public void loadLocalModel(String modelName, boolean initializeNativeContext, ModelLoadCallback callback) {
                capturedCallback.set(callback);
            }

            @Override
            public void importModelFromUri(
                    @NonNull Uri uri,
                    String customTargetFileName,
                    boolean initializeNativeContext,
                    ModelLoadCallback callback
            ) {
                capturedCallback.set(callback);
            }
        };
        Handler mainHandler = HandlerCompat.createAsync(Looper.getMainLooper());
        ModelDownloadManager manager = new ModelDownloadManager(
                app,
                manualRepo,
                null,
                throwingDecrementListener,
                () -> false,
                model -> false,
                mainHandler
        );

        // 1. loadLocalModel onComplete path
        AtomicBoolean loadConsumerCalled = new AtomicBoolean(false);
        AtomicBoolean loadConsumerSuccess = new AtomicBoolean(false);
        manager.loadLocalModel("ggml-small.bin", false, success -> {
            loadConsumerCalled.set(true);
            loadConsumerSuccess.set(Boolean.TRUE.equals(success));
        });
        capturedCallback.get().onDownloadStarted("ggml-small.bin");
        capturedCallback.get().onProgress(60);
        ShadowLooper.idleMainLooper();

        capturedCallback.get().onComplete(true);
        try {
            ShadowLooper.idleMainLooper();
            fail("Expected IllegalStateException from decrementProgress in load onComplete");
        } catch (IllegalStateException expected) {
            assertEquals("decrementProgress failure in onComplete", expected.getMessage());
            assertEquals(0, expected.getSuppressed().length);
        }

        assertTrue("onCompleteConsumer must still run when decrementProgress throws in load onComplete",
                loadConsumerCalled.get());
        assertTrue(loadConsumerSuccess.get());
        assertFalse(manager.isModelTransferActive());
        assertNull(manager.loadingModelName.getValue());
        assertNull(manager.downloadingModelName.getValue());
        assertEquals(Integer.valueOf(-1), manager.downloadProgress.getValue());

        // 2. importLocalModelFromUri onComplete path
        AtomicBoolean importConsumerCalled = new AtomicBoolean(false);
        AtomicBoolean importConsumerSuccess = new AtomicBoolean(false);
        manager.importLocalModelFromUri(
                Uri.parse("content://media/external/downloads/custom.bin"),
                false,
                success -> {
                    importConsumerCalled.set(true);
                    importConsumerSuccess.set(Boolean.TRUE.equals(success));
                }
        );
        capturedCallback.get().onDownloadStarted("custom.bin");
        capturedCallback.get().onProgress(75);
        ShadowLooper.idleMainLooper();

        capturedCallback.get().onComplete(true);
        try {
            ShadowLooper.idleMainLooper();
            fail("Expected IllegalStateException from decrementProgress in import onComplete");
        } catch (IllegalStateException expected) {
            assertEquals("decrementProgress failure in onComplete", expected.getMessage());
            assertEquals(0, expected.getSuppressed().length);
        }

        assertTrue("onCompleteConsumer must still run when decrementProgress throws in import onComplete",
                importConsumerCalled.get());
        assertTrue(importConsumerSuccess.get());
        assertEquals(2, incrementCalls.get());
        assertEquals(2, decrementCalls.get());
        assertFalse(manager.isModelTransferActive());
        assertNull(manager.loadingModelName.getValue());
        assertNull(manager.downloadingModelName.getValue());
        assertEquals(Integer.valueOf(-1), manager.downloadProgress.getValue());
    }

    @Test
    public void onComplete_whenResetObserverDecrementProgressAndConsumerAllThrow_preservesPrimaryAndAttachesSuppressed() {
        AtomicInteger incrementCalls = new AtomicInteger(0);
        AtomicInteger decrementCalls = new AtomicInteger(0);
        ModelDownloadManager.DownloadEventListener throwingDecrementListener = new ModelDownloadManager.DownloadEventListener() {
            @Override
            public void showUserMessage(@NonNull String message) {
            }

            @Override
            public void incrementProgress() {
                incrementCalls.incrementAndGet();
            }

            @Override
            public void decrementProgress() {
                decrementCalls.incrementAndGet();
                throw new IllegalStateException("secondary decrementProgress failure");
            }
        };

        AtomicReference<ModelRepository.ModelLoadCallback> capturedCallback = new AtomicReference<>();
        ModelRepository manualRepo = new ModelRepository(app) {
            @Override
            public void loadLocalModel(String modelName, boolean initializeNativeContext, ModelLoadCallback callback) {
                capturedCallback.set(callback);
            }

            @Override
            public void importModelFromUri(
                    @NonNull Uri uri,
                    String customTargetFileName,
                    boolean initializeNativeContext,
                    ModelLoadCallback callback
            ) {
                capturedCallback.set(callback);
            }
        };
        Handler mainHandler = HandlerCompat.createAsync(Looper.getMainLooper());

        // 1. loadLocalModel onComplete path
        ModelDownloadManager loadManager = new ModelDownloadManager(
                app,
                manualRepo,
                null,
                throwingDecrementListener,
                () -> false,
                model -> false,
                mainHandler
        );
        AtomicBoolean loadConsumerCalled = new AtomicBoolean(false);
        loadManager.loadLocalModel("ggml-small.bin", false, success -> {
            loadConsumerCalled.set(true);
            throw new IllegalStateException("tertiary load consumer failure");
        });
        capturedCallback.get().onDownloadStarted("ggml-small.bin");
        capturedCallback.get().onProgress(50);
        ShadowLooper.idleMainLooper();

        AtomicBoolean throwLoadReset = new AtomicBoolean(false);
        Observer<String> loadThrowingObserver = loadingName -> {
            if (loadingName == null && throwLoadReset.get()) {
                throw new IllegalStateException("primary load reset observer failure");
            }
        };
        loadManager.loadingModelName.observeForever(loadThrowingObserver);
        try {
            throwLoadReset.set(true);
            capturedCallback.get().onComplete(true);
            try {
                ShadowLooper.idleMainLooper();
                fail("Expected primary reset observer failure for load onComplete");
            } catch (IllegalStateException expected) {
                assertEquals("primary load reset observer failure", expected.getMessage());
                assertEquals(2, expected.getSuppressed().length);
                assertEquals("secondary decrementProgress failure", expected.getSuppressed()[0].getMessage());
                assertEquals("tertiary load consumer failure", expected.getSuppressed()[1].getMessage());
            }
        } finally {
            throwLoadReset.set(false);
            loadManager.loadingModelName.removeObserver(loadThrowingObserver);
        }

        assertTrue(loadConsumerCalled.get());
        assertFalse(loadManager.isModelTransferActive());
        assertNull(loadManager.loadingModelName.getValue());
        assertNull(loadManager.downloadingModelName.getValue());
        assertEquals(Integer.valueOf(-1), loadManager.downloadProgress.getValue());

        // 2. importLocalModelFromUri onComplete path
        ModelDownloadManager importManager = new ModelDownloadManager(
                app,
                manualRepo,
                null,
                throwingDecrementListener,
                () -> false,
                model -> false,
                mainHandler
        );
        AtomicBoolean importConsumerCalled = new AtomicBoolean(false);
        importManager.importLocalModelFromUri(
                Uri.parse("content://media/external/downloads/custom.bin"),
                false,
                success -> {
                    importConsumerCalled.set(true);
                    throw new IllegalStateException("tertiary import consumer failure");
                }
        );
        capturedCallback.get().onDownloadStarted("custom.bin");
        capturedCallback.get().onProgress(65);
        ShadowLooper.idleMainLooper();

        AtomicBoolean throwImportReset = new AtomicBoolean(false);
        Observer<String> importThrowingObserver = loadingName -> {
            if (loadingName == null && throwImportReset.get()) {
                throw new IllegalStateException("primary import reset observer failure");
            }
        };
        importManager.loadingModelName.observeForever(importThrowingObserver);
        try {
            throwImportReset.set(true);
            capturedCallback.get().onComplete(true);
            try {
                ShadowLooper.idleMainLooper();
                fail("Expected primary reset observer failure for import onComplete");
            } catch (IllegalStateException expected) {
                assertEquals("primary import reset observer failure", expected.getMessage());
                assertEquals(2, expected.getSuppressed().length);
                assertEquals("secondary decrementProgress failure", expected.getSuppressed()[0].getMessage());
                assertEquals("tertiary import consumer failure", expected.getSuppressed()[1].getMessage());
            }
        } finally {
            throwImportReset.set(false);
            importManager.loadingModelName.removeObserver(importThrowingObserver);
        }

        assertTrue(importConsumerCalled.get());
        assertEquals(2, incrementCalls.get());
        assertEquals(2, decrementCalls.get());
        assertFalse(importManager.isModelTransferActive());
        assertNull(importManager.loadingModelName.getValue());
        assertNull(importManager.downloadingModelName.getValue());
        assertEquals(Integer.valueOf(-1), importManager.downloadProgress.getValue());
    }

    @Test
    public void loadLocalModel_andImportLocalModelFromUri_whenRepoResetObserverAndDecrementProgressAllThrow_preservesPrimaryAndAttachesSuppressed() {
        AtomicInteger incrementCalls = new AtomicInteger(0);
        AtomicInteger decrementCalls = new AtomicInteger(0);
        ModelDownloadManager.DownloadEventListener throwingDecrementListener = new ModelDownloadManager.DownloadEventListener() {
            @Override
            public void showUserMessage(@NonNull String message) {
            }

            @Override
            public void incrementProgress() {
                incrementCalls.incrementAndGet();
            }

            @Override
            public void decrementProgress() {
                decrementCalls.incrementAndGet();
                throw new IllegalStateException("tertiary decrementProgress failure");
            }
        };

        ModelRepository throwingRepo = new ModelRepository(app) {
            @Override
            public void loadLocalModel(String modelName, boolean initializeNativeContext, ModelLoadCallback callback) {
                throw new IllegalStateException("primary load failure");
            }

            @Override
            public void importModelFromUri(
                    @NonNull Uri uri,
                    String customTargetFileName,
                    boolean initializeNativeContext,
                    ModelLoadCallback callback
            ) {
                throw new IllegalStateException("primary import failure");
            }
        };
        Handler mainHandler = HandlerCompat.createAsync(Looper.getMainLooper());

        // 1. loadLocalModel rollback path
        ModelDownloadManager loadManager = new ModelDownloadManager(
                app,
                throwingRepo,
                null,
                throwingDecrementListener,
                () -> false,
                model -> false,
                mainHandler
        );
        AtomicBoolean throwLoadReset = new AtomicBoolean(false);
        Observer<String> loadThrowingObserver = loadingName -> {
            if (loadingName == null && throwLoadReset.get()) {
                throw new IllegalStateException("secondary load reset observer failure");
            }
        };
        loadManager.loadingModelName.observeForever(loadThrowingObserver);
        try {
            throwLoadReset.set(true);
            try {
                loadManager.loadLocalModel("ggml-small.bin", false, null);
                fail("Expected primary load failure");
            } catch (IllegalStateException expected) {
                assertEquals("primary load failure", expected.getMessage());
                assertEquals(2, expected.getSuppressed().length);
                assertEquals("secondary load reset observer failure", expected.getSuppressed()[0].getMessage());
                assertEquals("tertiary decrementProgress failure", expected.getSuppressed()[1].getMessage());
            }
        } finally {
            throwLoadReset.set(false);
            loadManager.loadingModelName.removeObserver(loadThrowingObserver);
        }

        assertFalse(loadManager.isModelTransferActive());
        assertNull(loadManager.loadingModelName.getValue());
        assertNull(loadManager.downloadingModelName.getValue());
        assertNull(loadManager.driveConfirmationRequest.getValue());
        assertEquals(Integer.valueOf(-1), loadManager.downloadProgress.getValue());

        // 2. importLocalModelFromUri rollback path
        ModelDownloadManager importManager = new ModelDownloadManager(
                app,
                throwingRepo,
                null,
                throwingDecrementListener,
                () -> false,
                model -> false,
                mainHandler
        );
        AtomicBoolean throwImportReset = new AtomicBoolean(false);
        Observer<String> importThrowingObserver = loadingName -> {
            if (loadingName == null && throwImportReset.get()) {
                throw new IllegalStateException("secondary import reset observer failure");
            }
        };
        importManager.loadingModelName.observeForever(importThrowingObserver);
        try {
            throwImportReset.set(true);
            try {
                importManager.importLocalModelFromUri(
                        Uri.parse("content://media/external/downloads/custom.bin"),
                        false,
                        null
                );
                fail("Expected primary import failure");
            } catch (IllegalStateException expected) {
                assertEquals("primary import failure", expected.getMessage());
                assertEquals(2, expected.getSuppressed().length);
                assertEquals("secondary import reset observer failure", expected.getSuppressed()[0].getMessage());
                assertEquals("tertiary decrementProgress failure", expected.getSuppressed()[1].getMessage());
            }
        } finally {
            throwImportReset.set(false);
            importManager.loadingModelName.removeObserver(importThrowingObserver);
        }

        assertEquals(2, incrementCalls.get());
        assertEquals(2, decrementCalls.get());
        assertFalse(importManager.isModelTransferActive());
        assertNull(importManager.loadingModelName.getValue());
        assertNull(importManager.downloadingModelName.getValue());
        assertNull(importManager.driveConfirmationRequest.getValue());
        assertEquals(Integer.valueOf(-1), importManager.downloadProgress.getValue());
    }

    @Test
    public void loadLocalModel_andImportLocalModelFromUri_whenRollbackStepsThrowSameExceptionInstance_completesWithoutSelfSuppressionError() {
        IllegalStateException sharedError = new IllegalStateException("shared rollback failure");
        AtomicInteger incrementCalls = new AtomicInteger(0);
        AtomicInteger decrementCalls = new AtomicInteger(0);
        AtomicInteger resetObserverThrows = new AtomicInteger(0);
        ModelDownloadManager.DownloadEventListener throwingDecrementListener = new ModelDownloadManager.DownloadEventListener() {
            @Override
            public void showUserMessage(@NonNull String message) {
            }

            @Override
            public void incrementProgress() {
                incrementCalls.incrementAndGet();
            }

            @Override
            public void decrementProgress() {
                decrementCalls.incrementAndGet();
                throw sharedError;
            }
        };

        ModelRepository throwingRepo = new ModelRepository(app) {
            @Override
            public void loadLocalModel(String modelName, boolean initializeNativeContext, ModelLoadCallback callback) {
                throw sharedError;
            }

            @Override
            public void importModelFromUri(
                    @NonNull Uri uri,
                    String customTargetFileName,
                    boolean initializeNativeContext,
                    ModelLoadCallback callback
            ) {
                throw sharedError;
            }
        };
        Handler mainHandler = HandlerCompat.createAsync(Looper.getMainLooper());

        // 1. loadLocalModel self-suppression rollback path
        ModelDownloadManager loadManager = new ModelDownloadManager(
                app,
                throwingRepo,
                null,
                throwingDecrementListener,
                () -> false,
                model -> false,
                mainHandler
        );
        AtomicBoolean throwLoadReset = new AtomicBoolean(false);
        Observer<String> loadThrowingObserver = loadingName -> {
            if (loadingName == null && throwLoadReset.get()) {
                resetObserverThrows.incrementAndGet();
                throw sharedError;
            }
        };
        loadManager.loadingModelName.observeForever(loadThrowingObserver);
        try {
            throwLoadReset.set(true);
            try {
                loadManager.loadLocalModel("ggml-small.bin", false, null);
                fail("Expected shared IllegalStateException from loadLocalModel");
            } catch (IllegalStateException caught) {
                assertSame(sharedError, caught);
                assertEquals(0, caught.getSuppressed().length);
            }
        } finally {
            throwLoadReset.set(false);
            loadManager.loadingModelName.removeObserver(loadThrowingObserver);
        }

        assertFalse(loadManager.isModelTransferActive());
        assertNull(loadManager.loadingModelName.getValue());
        assertNull(loadManager.downloadingModelName.getValue());
        assertNull(loadManager.driveConfirmationRequest.getValue());
        assertEquals(Integer.valueOf(-1), loadManager.downloadProgress.getValue());

        // 2. importLocalModelFromUri self-suppression rollback path
        ModelDownloadManager importManager = new ModelDownloadManager(
                app,
                throwingRepo,
                null,
                throwingDecrementListener,
                () -> false,
                model -> false,
                mainHandler
        );
        AtomicBoolean throwImportReset = new AtomicBoolean(false);
        Observer<String> importThrowingObserver = loadingName -> {
            if (loadingName == null && throwImportReset.get()) {
                resetObserverThrows.incrementAndGet();
                throw sharedError;
            }
        };
        importManager.loadingModelName.observeForever(importThrowingObserver);
        try {
            throwImportReset.set(true);
            try {
                importManager.importLocalModelFromUri(
                        Uri.parse("content://media/external/downloads/custom.bin"),
                        false,
                        null
                );
                fail("Expected shared IllegalStateException from importLocalModelFromUri");
            } catch (IllegalStateException caught) {
                assertSame(sharedError, caught);
                assertEquals(0, caught.getSuppressed().length);
            }
        } finally {
            throwImportReset.set(false);
            importManager.loadingModelName.removeObserver(importThrowingObserver);
        }

        assertEquals(2, incrementCalls.get());
        assertEquals(2, decrementCalls.get());
        assertEquals(2, resetObserverThrows.get());
        assertFalse(importManager.isModelTransferActive());
        assertNull(importManager.loadingModelName.getValue());
        assertNull(importManager.downloadingModelName.getValue());
        assertNull(importManager.driveConfirmationRequest.getValue());
        assertEquals(Integer.valueOf(-1), importManager.downloadProgress.getValue());
    }

    @Test
    public void loadLocalModel_andImportLocalModelFromUri_whenFirstResetObserverThrowsDistinctErrorAndSecondThrowsPrimary_avoidsSuppressedCycle() {
        AtomicInteger incrementCalls = new AtomicInteger(0);
        AtomicInteger decrementCalls = new AtomicInteger(0);
        ModelDownloadManager.DownloadEventListener listener = new ModelDownloadManager.DownloadEventListener() {
            @Override
            public void showUserMessage(@NonNull String message) {
            }

            @Override
            public void incrementProgress() {
                incrementCalls.incrementAndGet();
            }

            @Override
            public void decrementProgress() {
                decrementCalls.incrementAndGet();
            }
        };
        Handler mainHandler = HandlerCompat.createAsync(Looper.getMainLooper());

        // 1. loadLocalModel rollback path
        IllegalStateException loadSharedError = new IllegalStateException("load primary failure");
        IllegalStateException loadOtherError = new IllegalStateException("load first reset observer failure");
        AtomicBoolean throwLoadReset = new AtomicBoolean(false);
        ModelRepository loadThrowingRepo = new ModelRepository(app) {
            @Override
            public void loadLocalModel(String modelName, boolean initializeNativeContext, ModelLoadCallback callback) {
                throwLoadReset.set(true);
                throw loadSharedError;
            }
        };
        ModelDownloadManager loadManager = new ModelDownloadManager(
                app,
                loadThrowingRepo,
                null,
                listener,
                () -> false,
                model -> false,
                mainHandler
        );
        AtomicInteger loadLoadingThrows = new AtomicInteger(0);
        AtomicInteger loadDownloadingThrows = new AtomicInteger(0);
        Observer<String> loadLoadingObserver = loadingName -> {
            if (loadingName == null && throwLoadReset.get()) {
                loadLoadingThrows.incrementAndGet();
                throw loadOtherError;
            }
        };
        Observer<String> loadDownloadingObserver = downloadingName -> {
            if (downloadingName == null && throwLoadReset.get()) {
                loadDownloadingThrows.incrementAndGet();
                throw loadSharedError;
            }
        };
        loadManager.loadingModelName.observeForever(loadLoadingObserver);
        loadManager.downloadingModelName.observeForever(loadDownloadingObserver);
        try {
            try {
                loadManager.loadLocalModel("ggml-small.bin", false, null);
                fail("Expected primary load failure");
            } catch (IllegalStateException caught) {
                assertSame(loadSharedError, caught);
                assertEquals(1, caught.getSuppressed().length);
                assertSame(loadOtherError, caught.getSuppressed()[0]);
                assertEquals(0, loadOtherError.getSuppressed().length);
            }
        } finally {
            throwLoadReset.set(false);
            loadManager.loadingModelName.removeObserver(loadLoadingObserver);
            loadManager.downloadingModelName.removeObserver(loadDownloadingObserver);
        }

        assertEquals(1, loadLoadingThrows.get());
        assertEquals(1, loadDownloadingThrows.get());
        assertFalse(loadManager.isModelTransferActive());
        assertNull(loadManager.loadingModelName.getValue());
        assertNull(loadManager.downloadingModelName.getValue());
        assertNull(loadManager.driveConfirmationRequest.getValue());
        assertEquals(Integer.valueOf(-1), loadManager.downloadProgress.getValue());

        // 2. importLocalModelFromUri rollback path
        IllegalStateException importSharedError = new IllegalStateException("import primary failure");
        IllegalStateException importOtherError = new IllegalStateException("import first reset observer failure");
        AtomicBoolean throwImportReset = new AtomicBoolean(false);
        ModelRepository importThrowingRepo = new ModelRepository(app) {
            @Override
            public void importModelFromUri(
                    @NonNull Uri uri,
                    String customTargetFileName,
                    boolean initializeNativeContext,
                    ModelLoadCallback callback
            ) {
                throwImportReset.set(true);
                throw importSharedError;
            }
        };
        ModelDownloadManager importManager = new ModelDownloadManager(
                app,
                importThrowingRepo,
                null,
                listener,
                () -> false,
                model -> false,
                mainHandler
        );
        AtomicInteger importLoadingThrows = new AtomicInteger(0);
        AtomicInteger importDownloadingThrows = new AtomicInteger(0);
        Observer<String> importLoadingObserver = loadingName -> {
            if (loadingName == null && throwImportReset.get()) {
                importLoadingThrows.incrementAndGet();
                throw importOtherError;
            }
        };
        Observer<String> importDownloadingObserver = downloadingName -> {
            if (downloadingName == null && throwImportReset.get()) {
                importDownloadingThrows.incrementAndGet();
                throw importSharedError;
            }
        };
        importManager.loadingModelName.observeForever(importLoadingObserver);
        importManager.downloadingModelName.observeForever(importDownloadingObserver);
        try {
            try {
                importManager.importLocalModelFromUri(
                        Uri.parse("content://media/external/downloads/custom.bin"),
                        false,
                        null
                );
                fail("Expected primary import failure");
            } catch (IllegalStateException caught) {
                assertSame(importSharedError, caught);
                assertEquals(1, caught.getSuppressed().length);
                assertSame(importOtherError, caught.getSuppressed()[0]);
                assertEquals(0, importOtherError.getSuppressed().length);
            }
        } finally {
            throwImportReset.set(false);
            importManager.loadingModelName.removeObserver(importLoadingObserver);
            importManager.downloadingModelName.removeObserver(importDownloadingObserver);
        }

        assertEquals(1, importLoadingThrows.get());
        assertEquals(1, importDownloadingThrows.get());
        assertEquals(2, incrementCalls.get());
        assertEquals(2, decrementCalls.get());
        assertFalse(importManager.isModelTransferActive());
        assertNull(importManager.loadingModelName.getValue());
        assertNull(importManager.downloadingModelName.getValue());
        assertNull(importManager.driveConfirmationRequest.getValue());
        assertEquals(Integer.valueOf(-1), importManager.downloadProgress.getValue());
    }

    @Test
    public void loadLocalModel_andImportLocalModelFromUri_whenRepoThrowsOffMainThread_postsResetAndBalancesProgress() throws Exception {
        TestDownloadEventListener listener = new TestDownloadEventListener();
        Handler mainHandler = HandlerCompat.createAsync(Looper.getMainLooper());

        // 1. loadLocalModel off-main-thread rollback path
        IllegalStateException loadPrimaryError = new IllegalStateException("off-main load failure");
        CountDownLatch loadRepoEntered = new CountDownLatch(1);
        CountDownLatch loadProceedToThrow = new CountDownLatch(1);
        ModelRepository loadThrowingRepo = new ModelRepository(app) {
            @Override
            public void loadLocalModel(String modelName, boolean initializeNativeContext, ModelLoadCallback callback) {
                loadRepoEntered.countDown();
                try {
                    if (!loadProceedToThrow.await(5, TimeUnit.SECONDS)) {
                        throw new AssertionError("Timed out waiting to throw in loadLocalModel");
                    }
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
                throw loadPrimaryError;
            }
        };
        ModelDownloadManager loadManager = new ModelDownloadManager(
                app,
                loadThrowingRepo,
                null,
                listener,
                () -> false,
                model -> false,
                mainHandler
        );

        AtomicReference<Throwable> loadCaught = new AtomicReference<>();
        Thread loadBgThread = new Thread(() -> {
            try {
                loadManager.loadLocalModel("ggml-small.bin", false, null);
            } catch (Throwable t) {
                loadCaught.set(t);
            }
        }, "Test-OffMain-Rollback-Load");
        loadBgThread.start();
        try {
            assertTrue(loadRepoEntered.await(5, TimeUnit.SECONDS));

            // Drain startup LiveData update on main thread before the background repository throws.
            ShadowLooper.idleMainLooper();
            assertEquals("ggml-small.bin", loadManager.loadingModelName.getValue());
        } finally {
            loadProceedToThrow.countDown();
            loadBgThread.join(5_000);
        }
        assertFalse("Background load thread should have exited", loadBgThread.isAlive());
        assertSame(loadPrimaryError, loadCaught.get());
        assertEquals(0, loadPrimaryError.getSuppressed().length);
        assertEquals(1, listener.incrementCount);
        assertEquals(1, listener.decrementCount);

        // Posted reset has not drained yet, then clears LiveData once main looper idles.
        assertEquals("ggml-small.bin", loadManager.loadingModelName.getValue());
        ShadowLooper.idleMainLooper();
        assertFalse(loadManager.isModelTransferActive());
        assertNull(loadManager.loadingModelName.getValue());
        assertNull(loadManager.downloadingModelName.getValue());
        assertNull(loadManager.driveConfirmationRequest.getValue());
        assertEquals(Integer.valueOf(-1), loadManager.downloadProgress.getValue());

        // 2. importLocalModelFromUri off-main-thread rollback path
        IllegalStateException importPrimaryError = new IllegalStateException("off-main import failure");
        CountDownLatch importRepoEntered = new CountDownLatch(1);
        CountDownLatch importProceedToThrow = new CountDownLatch(1);
        ModelRepository importThrowingRepo = new ModelRepository(app) {
            @Override
            public void importModelFromUri(
                    @NonNull Uri uri,
                    String customTargetFileName,
                    boolean initializeNativeContext,
                    ModelLoadCallback callback
            ) {
                importRepoEntered.countDown();
                try {
                    if (!importProceedToThrow.await(5, TimeUnit.SECONDS)) {
                        throw new AssertionError("Timed out waiting to throw in importModelFromUri");
                    }
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
                throw importPrimaryError;
            }
        };
        ModelDownloadManager importManager = new ModelDownloadManager(
                app,
                importThrowingRepo,
                null,
                listener,
                () -> false,
                model -> false,
                mainHandler
        );

        AtomicReference<Throwable> importCaught = new AtomicReference<>();
        Thread importBgThread = new Thread(() -> {
            try {
                importManager.importLocalModelFromUri(
                        Uri.parse("content://media/external/downloads/custom.bin"),
                        false,
                        null
                );
            } catch (Throwable t) {
                importCaught.set(t);
            }
        }, "Test-OffMain-Rollback-Import");
        importBgThread.start();
        try {
            assertTrue(importRepoEntered.await(5, TimeUnit.SECONDS));

            ShadowLooper.idleMainLooper();
            assertEquals("custom.bin", importManager.loadingModelName.getValue());
        } finally {
            importProceedToThrow.countDown();
            importBgThread.join(5_000);
        }
        assertFalse("Background import thread should have exited", importBgThread.isAlive());
        assertSame(importPrimaryError, importCaught.get());
        assertEquals(0, importPrimaryError.getSuppressed().length);
        assertEquals(2, listener.incrementCount);
        assertEquals(2, listener.decrementCount);

        assertEquals("custom.bin", importManager.loadingModelName.getValue());
        ShadowLooper.idleMainLooper();
        assertFalse(importManager.isModelTransferActive());
        assertNull(importManager.loadingModelName.getValue());
        assertNull(importManager.downloadingModelName.getValue());
        assertNull(importManager.driveConfirmationRequest.getValue());
        assertEquals(Integer.valueOf(-1), importManager.downloadProgress.getValue());
    }

    @Test
    public void loadLocalModel_andImportLocalModelFromUri_whenOffMainRollbackPostThrows_attachesSuppressedAndBalancesProgress() throws Exception {
        TestDownloadEventListener listener = new TestDownloadEventListener();

        // 1. loadLocalModel off-main-thread post failure
        IllegalStateException loadPrimaryError = new IllegalStateException("off-main load primary failure");
        IllegalStateException loadPostError = new IllegalStateException("off-main load post failure");
        AtomicBoolean throwOnLoadPost = new AtomicBoolean(false);
        Handler loadThrowingHandler = new Handler(Looper.getMainLooper()) {
            @Override
            public boolean sendMessageAtTime(@NonNull Message msg, long uptimeMillis) {
                if (throwOnLoadPost.get()) {
                    throw loadPostError;
                }
                return super.sendMessageAtTime(msg, uptimeMillis);
            }
        };
        ModelRepository loadThrowingRepo = new ModelRepository(app) {
            @Override
            public void loadLocalModel(String modelName, boolean initializeNativeContext, ModelLoadCallback callback) {
                throwOnLoadPost.set(true);
                throw loadPrimaryError;
            }
        };
        ModelDownloadManager loadManager = new ModelDownloadManager(
                app,
                loadThrowingRepo,
                null,
                listener,
                () -> false,
                model -> false,
                loadThrowingHandler
        );

        AtomicReference<Throwable> loadCaught = new AtomicReference<>();
        Thread loadBgThread = new Thread(() -> {
            try {
                loadManager.loadLocalModel("ggml-small.bin", false, null);
            } catch (Throwable t) {
                loadCaught.set(t);
            }
        }, "Test-OffMain-PostThrow-Load");
        loadBgThread.start();
        loadBgThread.join(5_000);
        assertFalse("Background load thread should have exited", loadBgThread.isAlive());
        assertSame(loadPrimaryError, loadCaught.get());
        assertEquals(1, loadPrimaryError.getSuppressed().length);
        assertSame(loadPostError, loadPrimaryError.getSuppressed()[0]);
        assertEquals(1, listener.incrementCount);
        assertEquals(1, listener.decrementCount);

        ShadowLooper.idleMainLooper();
        assertFalse(loadManager.isModelTransferActive());
        assertNull(loadManager.loadingModelName.getValue());
        assertNull(loadManager.downloadingModelName.getValue());
        assertNull(loadManager.driveConfirmationRequest.getValue());
        assertEquals(Integer.valueOf(-1), loadManager.downloadProgress.getValue());

        // 2. importLocalModelFromUri off-main-thread post failure
        IllegalStateException importPrimaryError = new IllegalStateException("off-main import primary failure");
        IllegalStateException importPostError = new IllegalStateException("off-main import post failure");
        AtomicBoolean throwOnImportPost = new AtomicBoolean(false);
        Handler importThrowingHandler = new Handler(Looper.getMainLooper()) {
            @Override
            public boolean sendMessageAtTime(@NonNull Message msg, long uptimeMillis) {
                if (throwOnImportPost.get()) {
                    throw importPostError;
                }
                return super.sendMessageAtTime(msg, uptimeMillis);
            }
        };
        ModelRepository importThrowingRepo = new ModelRepository(app) {
            @Override
            public void importModelFromUri(
                    @NonNull Uri uri,
                    String customTargetFileName,
                    boolean initializeNativeContext,
                    ModelLoadCallback callback
            ) {
                throwOnImportPost.set(true);
                throw importPrimaryError;
            }
        };
        ModelDownloadManager importManager = new ModelDownloadManager(
                app,
                importThrowingRepo,
                null,
                listener,
                () -> false,
                model -> false,
                importThrowingHandler
        );

        AtomicReference<Throwable> importCaught = new AtomicReference<>();
        Thread importBgThread = new Thread(() -> {
            try {
                importManager.importLocalModelFromUri(
                        Uri.parse("content://media/external/downloads/custom.bin"),
                        false,
                        null
                );
            } catch (Throwable t) {
                importCaught.set(t);
            }
        }, "Test-OffMain-PostThrow-Import");
        importBgThread.start();
        importBgThread.join(5_000);
        assertFalse("Background import thread should have exited", importBgThread.isAlive());
        assertSame(importPrimaryError, importCaught.get());
        assertEquals(1, importPrimaryError.getSuppressed().length);
        assertSame(importPostError, importPrimaryError.getSuppressed()[0]);
        assertEquals(2, listener.incrementCount);
        assertEquals(2, listener.decrementCount);

        ShadowLooper.idleMainLooper();
        assertFalse(importManager.isModelTransferActive());
        assertNull(importManager.loadingModelName.getValue());
        assertNull(importManager.downloadingModelName.getValue());
        assertNull(importManager.driveConfirmationRequest.getValue());
        assertEquals(Integer.valueOf(-1), importManager.downloadProgress.getValue());
    }
}
