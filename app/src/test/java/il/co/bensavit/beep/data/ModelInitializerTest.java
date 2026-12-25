package il.co.bensavit.beep.data;

import android.app.Application;
import android.os.Looper;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.whispercpp.java.whisper.WhisperContext;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.Shadows;
import org.robolectric.annotation.Config;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;
import java.util.Queue;
import java.util.concurrent.AbstractExecutorService;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

import il.co.bensavit.beep.MainViewModel;
import il.co.bensavit.beep.app.RobolectricTestApp;
import il.co.bensavit.beep.services.WhisperService;
import il.co.bensavit.beep.single.LocalWhisper;
import il.co.bensavit.beep.utils.StorageUtils;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNotSame;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

@RunWith(RobolectricTestRunner.class)
@Config(application = RobolectricTestApp.class)
public class ModelInitializerTest {

    private static final class RecordingExecutorService extends AbstractExecutorService {
        private final Queue<Runnable> queuedTasks = new ConcurrentLinkedQueue<>();
        private volatile boolean shutdown = false;

        @Override
        public void shutdown() {
            shutdown = true;
        }

        @NonNull
        @Override
        public List<Runnable> shutdownNow() {
            shutdown = true;
            List<Runnable> drained = new ArrayList<>(queuedTasks);
            queuedTasks.clear();
            return drained;
        }

        @Override
        public boolean isShutdown() {
            return shutdown;
        }

        @Override
        public boolean isTerminated() {
            return shutdown && queuedTasks.isEmpty();
        }

        @Override
        public boolean awaitTermination(long timeout, @NonNull TimeUnit unit) {
            return isTerminated();
        }

        @Override
        public void execute(@NonNull Runnable command) {
            if (shutdown) {
                throw new RejectedExecutionException("Executor is shut down");
            }
            queuedTasks.add(command);
        }

        int getQueuedCount() {
            return queuedTasks.size();
        }

        void runNext() {
            Runnable task = queuedTasks.poll();
            assertNotNull("Expected a queued pre-warm task", task);
            task.run();
        }
    }

    private static final class ControllableModelRepository extends ModelRepository {
        @Nullable
        ModelLoadCallback lastCallback;
        boolean triggerHtmlConfirmation = false;

        ControllableModelRepository(
                @NonNull Application application,
                @Nullable SettingsManager settingsManager,
                @NonNull ExecutorService executorService
        ) {
            super(application, settingsManager, executorService);
        }

        @Override
        public void loadLocalModel(String modelName, boolean initializeNativeContext, ModelLoadCallback callback) {
            lastCallback = callback;
            if (callback != null) {
                if (triggerHtmlConfirmation) {
                    callback.onHtmlConfirmationRequired(modelName, "https://drive.google.com/uc?id=test");
                } else {
                    callback.onDownloadStarted(modelName);
                }
            }
        }
    }

    private RobolectricTestApp app;
    private SettingsManager settingsManager;
    private RecordingExecutorService recordingExecutor;

    @Before
    public void setUp() {
        app = (RobolectricTestApp) RuntimeEnvironment.getApplication();
        settingsManager = app.getSettingsManager();
        recordingExecutor = new RecordingExecutorService();
        app.setExecutorServiceForTest(recordingExecutor);
    }

    @After
    public void tearDown() {
        LocalWhisper.INSTANCE.cancelIdleUnload();
        LocalWhisper.INSTANCE.release();
    }

    private void writeModelFile(@NonNull String fileName) throws IOException {
        File modelsDir = StorageUtils.getModelsDir(app);
        assertTrue(modelsDir.exists() || modelsDir.mkdirs());
        File file = new File(modelsDir, fileName);
        try (FileOutputStream fos = new FileOutputStream(file)) {
            fos.write(new byte[]{1, 2, 3, 4});
        }
    }

    private static void setLocalWhisperContext(@Nullable WhisperContext context) throws Exception {
        Method setter = LocalWhisper.class.getDeclaredMethod("setWhisperContextForTesting", WhisperContext.class);
        setter.setAccessible(true);
        setter.invoke(LocalWhisper.INSTANCE, context);
    }

    @Nullable
    private static ScheduledFuture<?> getIdleFuture() throws Exception {
        Field field = LocalWhisper.class.getDeclaredField("idleFuture");
        field.setAccessible(true);
        return (ScheduledFuture<?>) field.get(LocalWhisper.INSTANCE);
    }

    @Test
    public void preInitLocalModel_whenGeminiSelected_skipsExecutorAndPreservesLocalWhisper() throws Exception {
        writeModelFile("ggml-tiny.bin");
        LocalWhisper.INSTANCE.setModelPath("models/ggml-base.bin");
        setLocalWhisperContext(WhisperContext.createForTesting(1L));

        settingsManager.setGeminiSelected(true);
        settingsManager.setModelName("ggml-tiny.bin");

        ModelInitializer initializer = new ModelInitializer(app, settingsManager);
        initializer.preInitLocalModel();

        assertEquals(0, recordingExecutor.getQueuedCount());
        assertEquals("ggml-base.bin", LocalWhisper.INSTANCE.getCurrentModelName());
        assertTrue(LocalWhisper.INSTANCE.isInitialized());
    }

    @Test
    public void preInitLocalModel_whenModelNameNullEmptyOrBlank_skipsExecutorAndPreservesExistingContext() throws Exception {
        LocalWhisper.INSTANCE.setModelPath("models/ggml-base.bin");
        setLocalWhisperContext(WhisperContext.createForTesting(1L));
        settingsManager.setGeminiSelected(false);

        ModelInitializer initializer = new ModelInitializer(app, settingsManager);
        for (String invalidName : new String[]{"", "   "}) {
            settingsManager.setModelName(invalidName);
            initializer.preInitLocalModel();

            assertEquals(0, recordingExecutor.getQueuedCount());
            assertEquals("ggml-base.bin", LocalWhisper.INSTANCE.getCurrentModelName());
            assertTrue("Existing context must not be unloaded for blank model name", LocalWhisper.INSTANCE.isInitialized());
        }

        SettingsManager nullModelSettings = new SettingsManager(app) {
            @Override
            public String getModelName() {
                return null;
            }
        };
        ModelInitializer nullModelInitializer = new ModelInitializer(app, nullModelSettings);
        nullModelInitializer.preInitLocalModel();

        assertEquals(0, recordingExecutor.getQueuedCount());
        assertEquals("ggml-base.bin", LocalWhisper.INSTANCE.getCurrentModelName());
        assertTrue("Existing context must not be unloaded for null model name", LocalWhisper.INSTANCE.isInitialized());
    }

    @Test
    public void preInitLocalModel_whenModelMissingOrCorrupted_doesNotMutateLocalWhisperPathOrUnloadContext() throws Exception {
        LocalWhisper.INSTANCE.setModelPath("models/ggml-base.bin");
        setLocalWhisperContext(WhisperContext.createForTesting(1L));

        settingsManager.setGeminiSelected(false);
        settingsManager.setModelName("ggml-small.bin");

        ModelInitializer initializer = new ModelInitializer(app, settingsManager);
        initializer.preInitLocalModel();
        assertEquals(1, recordingExecutor.getQueuedCount());
        recordingExecutor.runNext();

        assertEquals("ggml-base.bin", LocalWhisper.INSTANCE.getCurrentModelName());
        assertTrue("Missing model must not release existing context", LocalWhisper.INSTANCE.isInitialized());

        // Now place both the model file and a _CORRUPTED marker so verifyModel returns false.
        writeModelFile("ggml-small.bin");
        writeModelFile("ggml-small.bin" + ModelRepository.SUFFIX_CORRUPTED);

        initializer.preInitLocalModel();
        assertEquals(1, recordingExecutor.getQueuedCount());
        recordingExecutor.runNext();

        assertEquals("ggml-base.bin", LocalWhisper.INSTANCE.getCurrentModelName());
        assertTrue("Corrupted model must not release existing context", LocalWhisper.INSTANCE.isInitialized());
    }

    @Test
    public void preInitLocalModel_dispatchesOffMainThreadWithoutBlockingWhenLocalWhisperMonitorHeld() throws Exception {
        writeModelFile("ggml-tiny.bin");
        LocalWhisper.INSTANCE.setModelPath("models/ggml-base.bin");
        settingsManager.setGeminiSelected(false);
        settingsManager.setModelName("  ggml-tiny.bin  ");

        ModelInitializer initializer = new ModelInitializer(app, settingsManager);

        CountDownLatch lockAcquired = new CountDownLatch(1);
        CountDownLatch releaseLock = new CountDownLatch(1);
        Thread lockHolder = new Thread(() -> {
            synchronized (LocalWhisper.INSTANCE) {
                lockAcquired.countDown();
                try {
                    if (!releaseLock.await(5, TimeUnit.SECONDS)) {
                        throw new AssertionError("Timed out waiting to release LocalWhisper monitor");
                    }
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            }
        }, "Test-LocalWhisper-LockHolder");
        lockHolder.start();
        assertTrue(lockAcquired.await(2, TimeUnit.SECONDS));

        try {
            // Must return immediately on caller thread without blocking on synchronized LocalWhisper.INSTANCE.
            initializer.preInitLocalModel();

            assertEquals(1, recordingExecutor.getQueuedCount());
            assertEquals("setModelPath must not execute on caller thread", "ggml-base.bin", LocalWhisper.INSTANCE.getCurrentModelName());
        } finally {
            releaseLock.countDown();
            lockHolder.join(2_000);
        }

        recordingExecutor.runNext();
        assertEquals("ggml-tiny.bin", LocalWhisper.INSTANCE.getCurrentModelName());
    }

    @Test
    public void preInitLocalModel_coalescesConcurrentCallsWhileInFlight() throws Exception {
        writeModelFile("ggml-tiny.bin");
        settingsManager.setGeminiSelected(false);
        settingsManager.setModelName("ggml-tiny.bin");

        ModelInitializer initializer = new ModelInitializer(app, settingsManager);
        initializer.preInitLocalModel();
        initializer.preInitLocalModel();
        initializer.preInitLocalModel();

        assertEquals("Concurrent pre-warm calls must coalesce to a single queued task", 1, recordingExecutor.getQueuedCount());

        recordingExecutor.runNext();
        assertEquals(0, recordingExecutor.getQueuedCount());

        // Once the in-flight task finishes, a subsequent call can enqueue again.
        initializer.preInitLocalModel();
        assertEquals(1, recordingExecutor.getQueuedCount());
    }

    @Test
    public void preInitLocalModel_whenToggledToGeminiBeforeTaskExecutes_skipsLocalWhisperMutation() throws Exception {
        writeModelFile("ggml-tiny.bin");
        LocalWhisper.INSTANCE.setModelPath("models/ggml-base.bin");
        setLocalWhisperContext(WhisperContext.createForTesting(1L));
        settingsManager.setGeminiSelected(false);
        settingsManager.setModelName("ggml-tiny.bin");

        ModelInitializer initializer = new ModelInitializer(app, settingsManager);
        initializer.preInitLocalModel();
        assertEquals(1, recordingExecutor.getQueuedCount());

        settingsManager.setGeminiSelected(true);
        recordingExecutor.runNext();

        assertEquals("ggml-base.bin", LocalWhisper.INSTANCE.getCurrentModelName());
        assertTrue(LocalWhisper.INSTANCE.isInitialized());
    }

    @Test
    public void preInitLocalModel_whenExecutorRejectsTask_resetsInFlightFlagForLaterCalls() throws Exception {
        writeModelFile("ggml-tiny.bin");
        settingsManager.setGeminiSelected(false);
        settingsManager.setModelName("ggml-tiny.bin");

        recordingExecutor.shutdown();
        ModelInitializer initializer = new ModelInitializer(app, settingsManager);
        initializer.preInitLocalModel();

        RecordingExecutorService healthyExecutor = new RecordingExecutorService();
        app.setExecutorServiceForTest(healthyExecutor);
        initializer.preInitLocalModel();

        assertEquals(1, healthyExecutor.getQueuedCount());
    }

    @Test
    public void preInitLocalModel_whenAlreadyInitializedForTargetModel_refreshesIdleUnloadTimer() throws Exception {
        writeModelFile("ggml-base.bin");
        LocalWhisper.INSTANCE.setModelPath("models/ggml-base.bin");
        setLocalWhisperContext(WhisperContext.createForTesting(1L));
        LocalWhisper.INSTANCE.setIdleTimeoutMs(60_000L);
        LocalWhisper.INSTANCE.scheduleIdleUnload(60_000L);

        ScheduledFuture<?> initialFuture = getIdleFuture();
        assertNotNull(initialFuture);
        assertFalse(initialFuture.isCancelled());

        settingsManager.setGeminiSelected(false);
        settingsManager.setModelName("ggml-base.bin");

        ModelInitializer initializer = new ModelInitializer(app, settingsManager);
        initializer.preInitLocalModel();
        assertEquals(1, recordingExecutor.getQueuedCount());
        recordingExecutor.runNext();

        ScheduledFuture<?> refreshedFuture = getIdleFuture();
        assertTrue("Previous idle unload timer must be cancelled", initialFuture.isCancelled());
        assertNotNull("Fresh idle unload timer must be scheduled", refreshedFuture);
        assertNotSame(initialFuture, refreshedFuture);
        assertFalse(refreshedFuture.isCancelled());
        assertTrue("Initialized native context must remain loaded", LocalWhisper.INSTANCE.isInitialized());
    }

    @Test
    public void preInitLocalModel_respectsSkipSupplierBothBeforeAndInsideWorker() throws Exception {
        writeModelFile("ggml-tiny.bin");
        LocalWhisper.INSTANCE.setModelPath("models/ggml-base.bin");
        settingsManager.setGeminiSelected(false);
        settingsManager.setModelName("ggml-tiny.bin");

        AtomicBoolean blocked = new AtomicBoolean(true);
        ModelInitializer initializer = new ModelInitializer(app, settingsManager, blocked::get);

        initializer.preInitLocalModel();
        assertEquals("Blocked pre-warm must not enqueue task", 0, recordingExecutor.getQueuedCount());

        blocked.set(false);
        initializer.preInitLocalModel();
        assertEquals(1, recordingExecutor.getQueuedCount());

        // Block again before the queued task runs -> worker must abort without touching LocalWhisper.
        blocked.set(true);
        recordingExecutor.runNext();
        assertEquals("ggml-base.bin", LocalWhisper.INSTANCE.getCurrentModelName());
    }

    @Test
    public void mainViewModel_preWarmOfflineModel_skipsDuringActiveOfflineTaskOrModelDownload() throws Exception {
        writeModelFile("ggml-base.bin");
        settingsManager.setGeminiSelected(false);
        settingsManager.setModelName("ggml-base.bin");

        ControllableModelRepository controllableRepo =
                new ControllableModelRepository(app, settingsManager, recordingExecutor);
        app.setModelRepositoryForTest(controllableRepo);

        // Start with an active offline RUNNING task in TaskRepository.
        TaskRepository taskRepository = TaskRepository.getInstance(app);
        File audioFile = new File(StorageUtils.getSharedDir(app), "running.wav");
        taskRepository.addTask(audioFile, "offline-running-task");

        MainViewModel viewModel = new MainViewModel(app);
        Shadows.shadowOf(Looper.getMainLooper()).idle();
        assertEquals("MainViewModel init must skip pre-warm while offline task is running", 0, recordingExecutor.getQueuedCount());

        viewModel.preWarmOfflineModel();
        assertEquals("preWarmOfflineModel must skip while offline task is running", 0, recordingExecutor.getQueuedCount());

        // Finish the offline task -> pre-warming is now allowed.
        taskRepository.updateTaskResult("offline-running-task", TaskStatus.SUCCEEDED, "ok", "ggml-base.bin", 100L);
        Shadows.shadowOf(Looper.getMainLooper()).idle();

        viewModel.preWarmOfflineModel();
        assertEquals("preWarmOfflineModel must enqueue once idle", 1, recordingExecutor.getQueuedCount());
        recordingExecutor.runNext();
        assertEquals(0, recordingExecutor.getQueuedCount());

        // Start a model download -> downloadingModelName is non-null, so pre-warm must skip.
        viewModel.loadLocalModel("ggml-small.bin", true, null);
        Shadows.shadowOf(Looper.getMainLooper()).idle();
        assertNotNull(viewModel.downloadingModelName.getValue());

        viewModel.preWarmOfflineModel();
        assertEquals("preWarmOfflineModel must skip while model download is active", 0, recordingExecutor.getQueuedCount());
    }

    @Test
    public void preInitLocalModel_neverInvokesSkipSupplierWhileHoldingLocalWhisperMonitor() throws Exception {
        writeModelFile("ggml-tiny.bin");
        LocalWhisper.INSTANCE.setModelPath("models/ggml-base.bin");
        settingsManager.setGeminiSelected(false);
        settingsManager.setModelName("ggml-tiny.bin");

        AtomicBoolean supplierCalledUnderLock = new AtomicBoolean(false);
        AtomicBoolean workerPhase = new AtomicBoolean(false);
        CountDownLatch preWarmEnteredSupplier = new CountDownLatch(1);
        ModelInitializer initializer = new ModelInitializer(app, settingsManager, () -> {
            if (Thread.holdsLock(LocalWhisper.INSTANCE)) {
                supplierCalledUnderLock.set(true);
            }
            if (workerPhase.get()) {
                preWarmEnteredSupplier.countDown();
            }
            return WhisperService.INSTANCE.isBusy();
        });

        initializer.preInitLocalModel();
        assertEquals(1, recordingExecutor.getQueuedCount());

        AtomicReference<Throwable> threadFailure = new AtomicReference<>();
        CountDownLatch whisperLockAcquired = new CountDownLatch(1);
        CountDownLatch releaseWhisperLock = new CountDownLatch(1);
        Thread releaseThread = new Thread(() -> {
            try {
                synchronized (WhisperService.INSTANCE) {
                    whisperLockAcquired.countDown();
                    assertTrue("Timed out waiting to release WhisperService monitor",
                            releaseWhisperLock.await(5, TimeUnit.SECONDS));
                    LocalWhisper.INSTANCE.release();
                }
            } catch (Throwable t) {
                threadFailure.compareAndSet(null, t);
            }
        }, "Test-WhisperService-Releaser");
        releaseThread.start();
        assertTrue(whisperLockAcquired.await(2, TimeUnit.SECONDS));

        workerPhase.set(true);
        Thread preWarmThread = new Thread(() -> {
            try {
                recordingExecutor.runNext();
            } catch (Throwable t) {
                threadFailure.compareAndSet(null, t);
            }
        }, "Test-PreWarm-Worker");
        preWarmThread.start();
        assertTrue("preWarmThread should reach skipPreWarmSupplier while WhisperService monitor is held",
                preWarmEnteredSupplier.await(2, TimeUnit.SECONDS));
        releaseWhisperLock.countDown();

        releaseThread.join(5_000);
        preWarmThread.join(5_000);

        if (threadFailure.get() != null) {
            throw new AssertionError("Worker thread failed", threadFailure.get());
        }
        assertFalse("releaseThread must not deadlock", releaseThread.isAlive());
        assertFalse("preWarmThread must not deadlock", preWarmThread.isAlive());
        assertFalse("skipPreWarmSupplier must never be called while holding LocalWhisper monitor", supplierCalledUnderLock.get());
    }

    @Test
    public void preInitLocalModel_whenLocalWhisperHasActiveTask_skipsMutation() throws Exception {
        writeModelFile("ggml-tiny.bin");
        LocalWhisper.INSTANCE.setModelPath("models/ggml-base.bin");
        setLocalWhisperContext(WhisperContext.createForTesting(1L));
        settingsManager.setGeminiSelected(false);
        settingsManager.setModelName("ggml-tiny.bin");

        LocalWhisper.INSTANCE.notifyTaskStarted();
        try {
            ModelInitializer initializer = new ModelInitializer(app, settingsManager);
            initializer.preInitLocalModel();
            assertEquals(1, recordingExecutor.getQueuedCount());
            recordingExecutor.runNext();

            assertEquals("Active LocalWhisper task must prevent model path switch", "ggml-base.bin", LocalWhisper.INSTANCE.getCurrentModelName());
            assertTrue("Active LocalWhisper context must remain initialized", LocalWhisper.INSTANCE.isInitialized());
        } finally {
            LocalWhisper.INSTANCE.notifyTaskFinished();
        }
    }

    @Test
    public void preInitLocalModel_whenModelChangesWhileWaitingForLocalWhisperMonitor_doesNotClobberNewModel() throws Exception {
        writeModelFile("ggml-tiny.bin");
        writeModelFile("ggml-small.bin");
        LocalWhisper.INSTANCE.setModelPath("models/ggml-base.bin");
        settingsManager.setGeminiSelected(false);
        settingsManager.setModelName("ggml-tiny.bin");

        ModelInitializer initializer = new ModelInitializer(app, settingsManager);
        initializer.preInitLocalModel();
        assertEquals(1, recordingExecutor.getQueuedCount());

        AtomicReference<Throwable> threadFailure = new AtomicReference<>();
        CountDownLatch lockAcquired = new CountDownLatch(1);
        CountDownLatch allowModelSwitch = new CountDownLatch(1);
        Thread lockHolder = new Thread(() -> {
            try {
                synchronized (LocalWhisper.INSTANCE) {
                    lockAcquired.countDown();
                    assertTrue("Timed out waiting to perform model switch under lock",
                            allowModelSwitch.await(5, TimeUnit.SECONDS));
                    LocalWhisper.INSTANCE.setModelPath("models/ggml-small.bin");
                    setLocalWhisperContext(WhisperContext.createForTesting(1L));
                    settingsManager.setModelName("ggml-small.bin");
                }
            } catch (Throwable t) {
                threadFailure.compareAndSet(null, t);
            }
        }, "Test-ModelSwitch-LockHolder");
        lockHolder.start();
        assertTrue(lockAcquired.await(2, TimeUnit.SECONDS));

        Thread preWarmWorker = new Thread(() -> {
            try {
                recordingExecutor.runNext();
            } catch (Throwable t) {
                threadFailure.compareAndSet(null, t);
            }
        }, "Test-PreWarm-WaitingWorker");
        preWarmWorker.start();

        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(2);
        while (preWarmWorker.getState() != Thread.State.BLOCKED && System.nanoTime() < deadline) {
            Thread.yield();
        }
        assertEquals("Pre-warm worker should block on LocalWhisper monitor after pre-lock checks", Thread.State.BLOCKED, preWarmWorker.getState());

        allowModelSwitch.countDown();
        lockHolder.join(5_000);
        preWarmWorker.join(5_000);

        if (threadFailure.get() != null) {
            throw new AssertionError("Worker thread failed", threadFailure.get());
        }
        assertEquals("Stale pre-warm must not overwrite newly loaded model", "ggml-small.bin", LocalWhisper.INSTANCE.getCurrentModelName());
        assertTrue("Newly loaded context must not be unloaded by stale pre-warm", LocalWhisper.INSTANCE.isInitialized());
    }

    @Test
    public void preInitLocalModel_whenModelChangesWhileQueued_convergesOnLatestModel() throws Exception {
        writeModelFile("ggml-tiny.bin");
        writeModelFile("ggml-small.bin");
        LocalWhisper.INSTANCE.setModelPath("models/ggml-base.bin");
        settingsManager.setGeminiSelected(false);
        settingsManager.setModelName("ggml-tiny.bin");

        ModelInitializer initializer = new ModelInitializer(app, settingsManager);
        initializer.preInitLocalModel();
        assertEquals(1, recordingExecutor.getQueuedCount());

        settingsManager.setModelName("ggml-small.bin");
        initializer.preInitLocalModel();
        assertEquals("Overlapping call should coalesce with in-flight task", 1, recordingExecutor.getQueuedCount());

        recordingExecutor.runNext();
        assertEquals("Coalesced pre-warm must converge on latest configured model", "ggml-small.bin", LocalWhisper.INSTANCE.getCurrentModelName());
    }

    @Test
    public void preInitLocalModel_whenExecutorThrowsRuntimeException_resetsInFlightFlagForLaterCalls() throws Exception {
        writeModelFile("ggml-tiny.bin");
        settingsManager.setGeminiSelected(false);
        settingsManager.setModelName("ggml-tiny.bin");

        ExecutorService failingExecutor = new AbstractExecutorService() {
            @Override public void shutdown() {}
            @NonNull @Override public List<Runnable> shutdownNow() { return new ArrayList<>(); }
            @Override public boolean isShutdown() { return false; }
            @Override public boolean isTerminated() { return false; }
            @Override public boolean awaitTermination(long timeout, @NonNull TimeUnit unit) { return true; }
            @Override public void execute(@NonNull Runnable command) {
                throw new IllegalStateException("Unexpected executor failure");
            }
        };
        app.setExecutorServiceForTest(failingExecutor);

        ModelInitializer initializer = new ModelInitializer(app, settingsManager);
        try {
            initializer.preInitLocalModel();
            fail("Expected IllegalStateException to propagate");
        } catch (IllegalStateException expected) {
            assertEquals("Unexpected executor failure", expected.getMessage());
        }

        RecordingExecutorService healthyExecutor = new RecordingExecutorService();
        app.setExecutorServiceForTest(healthyExecutor);
        initializer.preInitLocalModel();
        assertEquals("preWarmInFlight must reset after unexpected executor exception", 1, healthyExecutor.getQueuedCount());
    }

    @Test
    public void mainViewModel_preWarmOfflineModel_skipsDuringDriveConfirmationAndPostValueTransition() throws Exception {
        writeModelFile("ggml-base.bin");
        settingsManager.setGeminiSelected(false);
        settingsManager.setModelName("ggml-base.bin");

        ControllableModelRepository controllableRepo =
                new ControllableModelRepository(app, settingsManager, recordingExecutor);
        controllableRepo.triggerHtmlConfirmation = true;
        app.setModelRepositoryForTest(controllableRepo);

        MainViewModel viewModel = new MainViewModel(app);
        Shadows.shadowOf(Looper.getMainLooper()).idle();
        assertEquals(1, recordingExecutor.getQueuedCount());
        recordingExecutor.runNext();

        // Trigger Google Drive HTML confirmation: downloadingModelName and loadingModelName become null,
        // while driveConfirmationRequest is non-null.
        viewModel.loadLocalModel("ggml-small.bin", true, null);
        // Even before main looper drains postValue calls, pre-warm must be blocked.
        viewModel.preWarmOfflineModel();
        assertEquals("preWarmOfflineModel must skip immediately while model transfer is active", 0, recordingExecutor.getQueuedCount());

        Shadows.shadowOf(Looper.getMainLooper()).idle();
        assertNull(viewModel.downloadingModelName.getValue());
        assertNull(viewModel.loadingModelName.getValue());
        assertNotNull(viewModel.driveConfirmationRequest.getValue());

        viewModel.preWarmOfflineModel();
        assertEquals("preWarmOfflineModel must skip while Google Drive confirmation is active", 0, recordingExecutor.getQueuedCount());

        // Completing the transfer unblocks pre-warming.
        assertNotNull(controllableRepo.lastCallback);
        controllableRepo.lastCallback.onComplete(false);
        Shadows.shadowOf(Looper.getMainLooper()).idle();

        viewModel.preWarmOfflineModel();
        assertEquals("preWarmOfflineModel must resume once model transfer completes", 1, recordingExecutor.getQueuedCount());
    }

    @Test
    public void mainViewModel_preWarmBlockedOnLocalWhisper_doesNotClobberFreshlyLoadedModelBeforeSettingsPersist() throws Exception {
        writeModelFile("ggml-base.bin");
        writeModelFile("ggml-small.bin");
        settingsManager.setGeminiSelected(false);
        settingsManager.setModelName("ggml-base.bin");

        ControllableModelRepository controllableRepo =
                new ControllableModelRepository(app, settingsManager, recordingExecutor);
        app.setModelRepositoryForTest(controllableRepo);

        MainViewModel viewModel = new MainViewModel(app);
        Shadows.shadowOf(Looper.getMainLooper()).idle();
        assertEquals(1, recordingExecutor.getQueuedCount());

        AtomicReference<Throwable> threadFailure = new AtomicReference<>();
        CountDownLatch lockAcquired = new CountDownLatch(1);
        CountDownLatch allowRelease = new CountDownLatch(1);
        Thread lockHolder = new Thread(() -> {
            try {
                synchronized (LocalWhisper.INSTANCE) {
                    lockAcquired.countDown();
                    assertTrue("Timed out waiting to simulate model load under lock",
                            allowRelease.await(5, TimeUnit.SECONDS));
                    // Simulate ModelRepository finishing native load while settingsManager still holds ggml-base.bin
                    // and ModelDownloadManager.isModelTransferActive() is true.
                    LocalWhisper.INSTANCE.setModelPath("models/ggml-small.bin");
                    setLocalWhisperContext(WhisperContext.createForTesting(1L));
                }
            } catch (Throwable t) {
                threadFailure.compareAndSet(null, t);
            }
        }, "Test-ModelLoad-LockHolder");
        lockHolder.start();
        assertTrue(lockAcquired.await(2, TimeUnit.SECONDS));

        Thread preWarmWorker = new Thread(() -> {
            try {
                recordingExecutor.runNext();
            } catch (Throwable t) {
                threadFailure.compareAndSet(null, t);
            }
        }, "Test-PreWarm-WaitingForModelLoad");
        preWarmWorker.start();

        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(2);
        while (preWarmWorker.getState() != Thread.State.BLOCKED && System.nanoTime() < deadline) {
            Thread.yield();
        }
        assertEquals("Pre-warm worker should block on LocalWhisper monitor", Thread.State.BLOCKED, preWarmWorker.getState());

        // Start a model transfer so isModelTransferActive() is true before releasing LocalWhisper.INSTANCE,
        // while settingsManager.getModelName() has not yet been updated to ggml-small.bin.
        viewModel.loadLocalModel("ggml-small.bin", true, null);
        assertEquals("ggml-base.bin", settingsManager.getModelName());

        allowRelease.countDown();
        lockHolder.join(5_000);
        preWarmWorker.join(5_000);

        if (threadFailure.get() != null) {
            throw new AssertionError("Worker thread failed", threadFailure.get());
        }
        assertEquals("Waiting pre-warm must not clobber freshly loaded model while transfer is active",
                "ggml-small.bin", LocalWhisper.INSTANCE.getCurrentModelName());
        assertTrue("Freshly loaded context must remain initialized", LocalWhisper.INSTANCE.isInitialized());
    }

    @Test
    public void mainViewModel_preWarmBlockedOnLocalWhisper_doesNotClobberOverrideModelWhileOfflineTaskPreparesAudio() throws Exception {
        writeModelFile("ggml-base.bin");
        writeModelFile("ggml-small.bin");
        settingsManager.setGeminiSelected(false);
        settingsManager.setModelName("ggml-base.bin");

        MainViewModel viewModel = new MainViewModel(app);
        Shadows.shadowOf(Looper.getMainLooper()).idle();
        assertEquals(1, recordingExecutor.getQueuedCount());

        TaskRepository taskRepository = TaskRepository.getInstance(app);
        AtomicReference<Throwable> threadFailure = new AtomicReference<>();
        CountDownLatch lockAcquired = new CountDownLatch(1);
        CountDownLatch allowRelease = new CountDownLatch(1);
        Thread lockHolder = new Thread(() -> {
            try {
                synchronized (LocalWhisper.INSTANCE) {
                    lockAcquired.countDown();
                    assertTrue("Timed out waiting to simulate override task setup",
                            allowRelease.await(5, TimeUnit.SECONDS));
                    // Simulate LocalWhisperEngine switching to an override model and starting an offline task
                    // whose audio preparation runs before LocalWhisper.notifyTaskStarted() (activeTaskCount == 0).
                    File audioFile = new File(StorageUtils.getSharedDir(app), "override.wav");
                    taskRepository.addTask(audioFile, "override-task-key");
                    LocalWhisper.INSTANCE.setModelPath("models/ggml-small.bin");
                    setLocalWhisperContext(WhisperContext.createForTesting(1L));
                }
            } catch (Throwable t) {
                threadFailure.compareAndSet(null, t);
            }
        }, "Test-OverrideTask-LockHolder");
        lockHolder.start();
        assertTrue(lockAcquired.await(2, TimeUnit.SECONDS));

        Thread preWarmWorker = new Thread(() -> {
            try {
                recordingExecutor.runNext();
            } catch (Throwable t) {
                threadFailure.compareAndSet(null, t);
            }
        }, "Test-PreWarm-WaitingForOverrideTask");
        preWarmWorker.start();

        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(2);
        while (preWarmWorker.getState() != Thread.State.BLOCKED && System.nanoTime() < deadline) {
            Thread.yield();
        }
        assertEquals("Pre-warm worker should block on LocalWhisper monitor", Thread.State.BLOCKED, preWarmWorker.getState());

        allowRelease.countDown();
        lockHolder.join(5_000);
        preWarmWorker.join(5_000);

        if (threadFailure.get() != null) {
            throw new AssertionError("Worker thread failed", threadFailure.get());
        }
        assertEquals(0, LocalWhisper.INSTANCE.getActiveTaskCount());
        assertTrue(viewModel.isOfflineTransactionOrShareEventActive());
        assertEquals("Waiting pre-warm must not clobber override model while offline task is running",
                "ggml-small.bin", LocalWhisper.INSTANCE.getCurrentModelName());
        assertTrue("Override context must remain initialized", LocalWhisper.INSTANCE.isInitialized());
    }

    @Test
    public void preInitLocalModel_whenModelChangesMidFlightWhileWaitingForLock_reschedulesAndConvergesOnNewModel() throws Exception {
        writeModelFile("ggml-tiny.bin");
        writeModelFile("ggml-small.bin");
        LocalWhisper.INSTANCE.setModelPath("models/ggml-base.bin");
        settingsManager.setGeminiSelected(false);
        settingsManager.setModelName("ggml-tiny.bin");

        ModelInitializer initializer = new ModelInitializer(app, settingsManager);
        initializer.preInitLocalModel();
        assertEquals(1, recordingExecutor.getQueuedCount());

        AtomicReference<Throwable> threadFailure = new AtomicReference<>();
        CountDownLatch lockAcquired = new CountDownLatch(1);
        CountDownLatch allowRelease = new CountDownLatch(1);
        Thread lockHolder = new Thread(() -> {
            try {
                synchronized (LocalWhisper.INSTANCE) {
                    lockAcquired.countDown();
                    assertTrue("Timed out waiting to release lock",
                            allowRelease.await(5, TimeUnit.SECONDS));
                }
            } catch (Throwable t) {
                threadFailure.compareAndSet(null, t);
            }
        }, "Test-MidFlight-LockHolder");
        lockHolder.start();
        assertTrue(lockAcquired.await(2, TimeUnit.SECONDS));

        Thread preWarmWorker = new Thread(() -> {
            try {
                recordingExecutor.runNext();
            } catch (Throwable t) {
                threadFailure.compareAndSet(null, t);
            }
        }, "Test-PreWarm-MidFlightWorker");
        preWarmWorker.start();

        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(2);
        while (preWarmWorker.getState() != Thread.State.BLOCKED && System.nanoTime() < deadline) {
            Thread.yield();
        }
        assertEquals("Pre-warm worker should block on LocalWhisper monitor after reading ggml-tiny.bin",
                Thread.State.BLOCKED, preWarmWorker.getState());

        // Switch model and request a new pre-warm while the first worker is already past reading latestModelName.
        settingsManager.setModelName("ggml-small.bin");
        initializer.preInitLocalModel();
        assertEquals("Mid-flight request must coalesce into pending flag rather than queueing immediately",
                0, recordingExecutor.getQueuedCount());

        allowRelease.countDown();
        lockHolder.join(5_000);
        preWarmWorker.join(5_000);

        if (threadFailure.get() != null) {
            throw new AssertionError("Worker thread failed", threadFailure.get());
        }
        assertEquals("First worker must reschedule a follow-up pre-warm for the new model",
                1, recordingExecutor.getQueuedCount());

        recordingExecutor.runNext();
        assertEquals("Follow-up pre-warm must converge on ggml-small.bin",
                "ggml-small.bin", LocalWhisper.INSTANCE.getCurrentModelName());
    }

    @Test
    public void preInitLocalModel_whenUpdateBareStateThrowsInFinally_resetsInFlightFlagForLaterCalls() throws Exception {
        writeModelFile("ggml-tiny.bin");
        settingsManager.setGeminiSelected(false);
        settingsManager.setModelName("ggml-tiny.bin");

        AtomicBoolean shouldThrow = new AtomicBoolean(true);
        SettingsManager throwingSettings = new SettingsManager(app) {
            @Override
            public void updateBareState() {
                if (shouldThrow.get()) {
                    throw new IllegalStateException("updateBareState failure");
                }
                super.updateBareState();
            }
        };

        ModelInitializer initializer = new ModelInitializer(app, throwingSettings);
        initializer.preInitLocalModel();
        assertEquals(1, recordingExecutor.getQueuedCount());

        try {
            recordingExecutor.runNext();
            fail("Expected IllegalStateException from updateBareState");
        } catch (IllegalStateException expected) {
            assertEquals("updateBareState failure", expected.getMessage());
        }

        shouldThrow.set(false);
        initializer.preInitLocalModel();
        assertEquals("inFlight flag must reset even if updateBareState() throws in finally",
                1, recordingExecutor.getQueuedCount());
    }

    @Test
    public void preInitLocalModel_whenUpdateBareStateThrowsInFinallyWithPendingRequest_reschedulesPendingPreWarm() throws Exception {
        writeModelFile("ggml-tiny.bin");
        writeModelFile("ggml-small.bin");
        LocalWhisper.INSTANCE.setModelPath("models/ggml-base.bin");
        settingsManager.setGeminiSelected(false);
        settingsManager.setModelName("ggml-tiny.bin");

        AtomicBoolean shouldThrow = new AtomicBoolean(true);
        SettingsManager throwingSettings = new SettingsManager(app) {
            @Override
            public void updateBareState() {
                if (shouldThrow.get()) {
                    throw new IllegalStateException("updateBareState failure");
                }
                super.updateBareState();
            }
        };

        ModelInitializer initializer = new ModelInitializer(app, throwingSettings);
        initializer.preInitLocalModel();
        assertEquals(1, recordingExecutor.getQueuedCount());

        AtomicReference<Throwable> threadFailure = new AtomicReference<>();
        CountDownLatch lockAcquired = new CountDownLatch(1);
        CountDownLatch allowRelease = new CountDownLatch(1);
        Thread lockHolder = new Thread(() -> {
            try {
                synchronized (LocalWhisper.INSTANCE) {
                    lockAcquired.countDown();
                    assertTrue("Timed out waiting to release lock",
                            allowRelease.await(5, TimeUnit.SECONDS));
                }
            } catch (Throwable t) {
                threadFailure.compareAndSet(null, t);
            }
        }, "Test-PendingThrow-LockHolder");
        lockHolder.start();
        assertTrue(lockAcquired.await(2, TimeUnit.SECONDS));

        AtomicReference<Throwable> workerError = new AtomicReference<>();
        Thread preWarmWorker = new Thread(() -> {
            try {
                recordingExecutor.runNext();
            } catch (Throwable t) {
                workerError.set(t);
            }
        }, "Test-PendingThrow-Worker");
        preWarmWorker.start();

        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(2);
        while (preWarmWorker.getState() != Thread.State.BLOCKED && System.nanoTime() < deadline) {
            Thread.yield();
        }
        assertEquals("Pre-warm worker should block on LocalWhisper monitor",
                Thread.State.BLOCKED, preWarmWorker.getState());

        // Coalesce a second pre-warm request into pending = true while worker is mid-flight.
        settingsManager.setModelName("ggml-small.bin");
        initializer.preInitLocalModel();
        assertEquals(0, recordingExecutor.getQueuedCount());

        allowRelease.countDown();
        lockHolder.join(5_000);
        preWarmWorker.join(5_000);

        if (threadFailure.get() != null) {
            throw new AssertionError("Lock holder thread failed", threadFailure.get());
        }
        assertNotNull("Expected IllegalStateException from updateBareState", workerError.get());
        assertTrue(workerError.get() instanceof IllegalStateException);
        assertEquals("updateBareState failure", workerError.get().getMessage());
        assertEquals("Coalesced pending pre-warm must be rescheduled even when updateBareState throws",
                1, recordingExecutor.getQueuedCount());

        shouldThrow.set(false);
        recordingExecutor.runNext();
        assertEquals("Rescheduled pre-warm must converge on ggml-small.bin",
                "ggml-small.bin", LocalWhisper.INSTANCE.getCurrentModelName());
    }

    @Test
    public void preInitLocalModel_whenUpdateBareStateThrowsAndRescheduleAlsoThrows_preservesOriginalException() throws Exception {
        writeModelFile("ggml-tiny.bin");
        writeModelFile("ggml-small.bin");
        LocalWhisper.INSTANCE.setModelPath("models/ggml-base.bin");
        settingsManager.setGeminiSelected(false);
        settingsManager.setModelName("ggml-tiny.bin");

        AtomicBoolean shouldThrow = new AtomicBoolean(true);
        SettingsManager throwingSettings = new SettingsManager(app) {
            @Override
            public void updateBareState() {
                if (shouldThrow.get()) {
                    throw new IllegalStateException("primary updateBareState failure");
                }
                super.updateBareState();
            }
        };

        ModelInitializer initializer = new ModelInitializer(app, throwingSettings);
        initializer.preInitLocalModel();
        assertEquals(1, recordingExecutor.getQueuedCount());

        AtomicReference<Throwable> threadFailure = new AtomicReference<>();
        CountDownLatch lockAcquired = new CountDownLatch(1);
        CountDownLatch allowRelease = new CountDownLatch(1);
        Thread lockHolder = new Thread(() -> {
            try {
                synchronized (LocalWhisper.INSTANCE) {
                    lockAcquired.countDown();
                    assertTrue("Timed out waiting to release lock",
                            allowRelease.await(5, TimeUnit.SECONDS));
                }
            } catch (Throwable t) {
                threadFailure.compareAndSet(null, t);
            }
        }, "Test-RescheduleThrow-LockHolder");
        lockHolder.start();
        assertTrue(lockAcquired.await(2, TimeUnit.SECONDS));

        AtomicReference<Throwable> workerError = new AtomicReference<>();
        Thread preWarmWorker = new Thread(() -> {
            try {
                recordingExecutor.runNext();
            } catch (Throwable t) {
                workerError.set(t);
            }
        }, "Test-RescheduleThrow-Worker");
        preWarmWorker.start();

        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(2);
        while (preWarmWorker.getState() != Thread.State.BLOCKED && System.nanoTime() < deadline) {
            Thread.yield();
        }
        assertEquals("Pre-warm worker should block on LocalWhisper monitor",
                Thread.State.BLOCKED, preWarmWorker.getState());

        // Coalesce a pending request, then swap in a failing executor so the reschedule call throws.
        settingsManager.setModelName("ggml-small.bin");
        initializer.preInitLocalModel();
        assertEquals(0, recordingExecutor.getQueuedCount());

        AtomicBoolean rescheduleExecuted = new AtomicBoolean(false);
        ExecutorService failingRescheduleExecutor = new AbstractExecutorService() {
            @Override public void shutdown() {}
            @NonNull @Override public List<Runnable> shutdownNow() { return new ArrayList<>(); }
            @Override public boolean isShutdown() { return false; }
            @Override public boolean isTerminated() { return false; }
            @Override public boolean awaitTermination(long timeout, @NonNull TimeUnit unit) { return true; }
            @Override public void execute(@NonNull Runnable command) {
                rescheduleExecuted.set(true);
                throw new RuntimeException("secondary reschedule failure");
            }
        };
        app.setExecutorServiceForTest(failingRescheduleExecutor);

        allowRelease.countDown();
        lockHolder.join(5_000);
        preWarmWorker.join(5_000);

        if (threadFailure.get() != null) {
            throw new AssertionError("Lock holder thread failed", threadFailure.get());
        }
        assertTrue("Expected failing reschedule executor to be invoked",
                rescheduleExecuted.get());
        assertNotNull("Expected primary IllegalStateException to propagate unmasked", workerError.get());
        assertTrue(workerError.get() instanceof IllegalStateException);
        assertEquals("primary updateBareState failure", workerError.get().getMessage());

        // Subsequent pre-warm calls must still work once a healthy executor is restored.
        shouldThrow.set(false);
        app.setExecutorServiceForTest(recordingExecutor);
        initializer.preInitLocalModel();
        assertEquals("inFlight flag must remain reset after secondary reschedule failure",
                1, recordingExecutor.getQueuedCount());
    }
}
