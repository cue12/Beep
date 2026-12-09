package il.co.bensavit.beep;

import androidx.annotation.NonNull;
import androidx.arch.core.executor.ArchTaskExecutor;
import androidx.arch.core.executor.TaskExecutor;
import androidx.lifecycle.MutableLiveData;

import java.io.File;
import java.io.IOException;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Deque;
import java.util.List;
import java.util.concurrent.AbstractExecutorService;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import il.co.bensavit.beep.data.AppExecutionState;
import il.co.bensavit.beep.data.TaskEntry;
import il.co.bensavit.beep.data.TaskStatus;
import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

public class MainViewModelExecutionStateTest {

    @Rule
    public final TemporaryFolder tempFolder = new TemporaryFolder();

    @Before
    public void setUp() {
        ArchTaskExecutor.getInstance().setDelegate(new TaskExecutor() {
            @Override
            public void executeOnDiskIO(@NonNull Runnable runnable) {
                runnable.run();
            }

            @Override
            public void postToMainThread(@NonNull Runnable runnable) {
                runnable.run();
            }

            @Override
            public boolean isMainThread() {
                return true;
            }
        });
    }

    @After
    public void tearDown() {
        ArchTaskExecutor.getInstance().setDelegate(null);
    }

    @Test
    public void resolveExecutionStateForTasks_idleWithRunningTask_transitionsToTranscribing() {
        assertEquals(
                AppExecutionState.TRANSCRIBING,
                MainViewModel.resolveExecutionStateForTasks(AppExecutionState.IDLE, true)
        );
    }

    @Test
    public void resolveExecutionStateForTasks_nullWithRunningTask_transitionsToTranscribing() {
        assertEquals(
                AppExecutionState.TRANSCRIBING,
                MainViewModel.resolveExecutionStateForTasks(null, true)
        );
    }

    @Test
    public void resolveExecutionStateForTasks_nullWithNoRunningTask_transitionsToIdle() {
        assertEquals(
                AppExecutionState.IDLE,
                MainViewModel.resolveExecutionStateForTasks(null, false)
        );
    }

    @Test
    public void resolveExecutionStateForTasks_recordingWithRunningTask_preservesRecording() {
        assertEquals(
                AppExecutionState.RECORDING,
                MainViewModel.resolveExecutionStateForTasks(AppExecutionState.RECORDING, true)
        );
    }

    @Test
    public void resolveExecutionStateForTasks_recordingWithNoRunningTask_preservesRecording() {
        assertEquals(
                AppExecutionState.RECORDING,
                MainViewModel.resolveExecutionStateForTasks(AppExecutionState.RECORDING, false)
        );
    }

    @Test
    public void resolveExecutionStateForTasks_transcribingWithRunningTask_remainsTranscribing() {
        assertEquals(
                AppExecutionState.TRANSCRIBING,
                MainViewModel.resolveExecutionStateForTasks(AppExecutionState.TRANSCRIBING, true)
        );
    }

    @Test
    public void resolveExecutionStateForTasks_transcribingWithNoRunningTask_transitionsToIdle() {
        assertEquals(
                AppExecutionState.IDLE,
                MainViewModel.resolveExecutionStateForTasks(AppExecutionState.TRANSCRIBING, false)
        );
    }

    @Test
    public void resolveExecutionStateAfterRecording_recordingWithRunningTask_restoresTranscribing() {
        assertEquals(
                AppExecutionState.TRANSCRIBING,
                MainViewModel.resolveExecutionStateAfterRecording(AppExecutionState.RECORDING, true)
        );
    }

    @Test
    public void resolveExecutionStateAfterRecording_recordingWithNoRunningTask_transitionsToIdle() {
        assertEquals(
                AppExecutionState.IDLE,
                MainViewModel.resolveExecutionStateAfterRecording(AppExecutionState.RECORDING, false)
        );
    }

    @Test
    public void resolveExecutionStateAfterRecording_nullWithRunningTask_transitionsToTranscribing() {
        assertEquals(
                AppExecutionState.TRANSCRIBING,
                MainViewModel.resolveExecutionStateAfterRecording(null, true)
        );
    }

    @Test
    public void resolveExecutionStateAfterRecording_nullWithNoRunningTask_transitionsToIdle() {
        assertEquals(
                AppExecutionState.IDLE,
                MainViewModel.resolveExecutionStateAfterRecording(null, false)
        );
    }

    @Test
    public void resolveExecutionStateAfterRecording_transcribingState_remainsTranscribing() {
        assertEquals(
                AppExecutionState.TRANSCRIBING,
                MainViewModel.resolveExecutionStateAfterRecording(AppExecutionState.TRANSCRIBING, true)
        );
    }

    @Test
    public void resolveExecutionStateAfterRecording_idleState_remainsIdle() {
        assertEquals(
                AppExecutionState.IDLE,
                MainViewModel.resolveExecutionStateAfterRecording(AppExecutionState.IDLE, false)
        );
    }

    @Test
    public void resolveExecutionStateAfterRecording_transcribingWithNoRunningTask_remainsTranscribing() {
        assertEquals(
                AppExecutionState.TRANSCRIBING,
                MainViewModel.resolveExecutionStateAfterRecording(AppExecutionState.TRANSCRIBING, false)
        );
    }

    @Test
    public void hasRunningTask_nullOrEmptyOrCompleted_returnsFalse() {
        assertFalse(MainViewModel.hasRunningTask(null));
        assertFalse(MainViewModel.hasRunningTask(Collections.emptyList()));

        TaskEntry succeeded = new TaskEntry(new File("a.wav"), "k1");
        succeeded.status = TaskStatus.SUCCEEDED;
        TaskEntry failed = new TaskEntry(new File("b.wav"), "k2");
        failed.status = TaskStatus.FAILED;
        assertFalse(MainViewModel.hasRunningTask(Arrays.asList(succeeded, failed)));
    }

    @Test
    public void hasRunningTask_containsRunningTask_returnsTrue() {
        TaskEntry succeeded = new TaskEntry(new File("a.wav"), "k1");
        succeeded.status = TaskStatus.SUCCEEDED;
        TaskEntry running = new TaskEntry(new File("b.wav"), "k2");
        running.status = TaskStatus.RUNNING;
        assertTrue(MainViewModel.hasRunningTask(Arrays.asList(succeeded, running)));
    }

    @Test
    public void hasRunningTask_ignoresNullElements() {
        TaskEntry succeeded = new TaskEntry(new File("a.wav"), "k1");
        succeeded.status = TaskStatus.SUCCEEDED;
        assertFalse(MainViewModel.hasRunningTask(Arrays.asList(null, succeeded, null)));

        TaskEntry running = new TaskEntry(new File("b.wav"), "k2");
        running.status = TaskStatus.RUNNING;
        assertTrue(MainViewModel.hasRunningTask(Arrays.asList(null, running)));
    }

    @Test
    public void hasActiveTranscriptionWork_remainsTrueWhileSharedUriPreparationOrPendingFileExists() {
        assertTrue(MainViewModel.hasActiveTranscriptionWork(true, 0, false));
        assertTrue(MainViewModel.hasActiveTranscriptionWork(false, 1, false));
        assertTrue(MainViewModel.hasActiveTranscriptionWork(false, 0, true));
        assertFalse(MainViewModel.hasActiveTranscriptionWork(false, 0, false));
    }

    @Test
    public void resolveExecutionStateForTasks_activeSharedUriPreparationWithoutRunningTask_keepsTranscribing() {
        boolean hasActiveWork = MainViewModel.hasActiveTranscriptionWork(false, 1, false);
        assertEquals(
                AppExecutionState.TRANSCRIBING,
                MainViewModel.resolveExecutionStateForTasks(AppExecutionState.TRANSCRIBING, hasActiveWork)
        );

        boolean noActiveWork = MainViewModel.hasActiveTranscriptionWork(false, 0, false);
        assertEquals(
                AppExecutionState.IDLE,
                MainViewModel.resolveExecutionStateForTasks(AppExecutionState.TRANSCRIBING, noActiveWork)
        );
    }

    @Test
    public void deleteFileWithExecutor_handlesRejectedExecutionAndPropagatesUnexpectedRuntimeExceptions() {
        File file = new File("temp.wav");
        ExecutorService shutdownExecutor = Executors.newSingleThreadExecutor();
        shutdownExecutor.shutdown();

        List<File> mainThreadFallbackDeletes = new ArrayList<>();
        MainViewModel.deleteFileWithExecutor(shutdownExecutor, file, true, mainThreadFallbackDeletes::add);
        assertTrue(mainThreadFallbackDeletes.isEmpty());

        List<File> bgThreadFallbackDeletes = new ArrayList<>();
        MainViewModel.deleteFileWithExecutor(shutdownExecutor, file, false, bgThreadFallbackDeletes::add);
        assertEquals(Collections.singletonList(file), bgThreadFallbackDeletes);

        IllegalStateException unexpected = new IllegalStateException("executor bug");
        ExecutorService failingExecutor = new AbstractExecutorService() {
            @Override
            public void shutdown() {}

            @NonNull
            @Override
            public List<Runnable> shutdownNow() {
                return Collections.emptyList();
            }

            @Override
            public boolean isShutdown() {
                return false;
            }

            @Override
            public boolean isTerminated() {
                return false;
            }

            @Override
            public boolean awaitTermination(long timeout, @NonNull TimeUnit unit) {
                return true;
            }

            @Override
            public void execute(@NonNull Runnable command) {
                throw unexpected;
            }
        };

        try {
            MainViewModel.deleteFileWithExecutor(failingExecutor, file, false, f -> fail("Should not fall back"));
            fail("Expected non-RejectedExecutionException RuntimeException to propagate");
        } catch (IllegalStateException actual) {
            assertEquals(unexpected, actual);
        }
    }

    @Test
    public void isOnMainThread_returnsFalseWhenMainLooperIsNullInUnitTests() {
        assertFalse(MainViewModel.isOnMainThread());
    }

    @Test
    public void copySharedSourceAndCleanupTempFile_deletesTempSourceAfterCopyOnSuccessAndFailure() throws IOException {
        File tempRecorded = tempFolder.newFile("record_123.wav");
        File copiedTarget = tempFolder.newFile("shared_record_123.wav");
        List<File> deletedTempFiles = new ArrayList<>();

        File copied = MainViewModel.copySharedSourceAndCleanupTempFile(
                () -> {
                    assertTrue("Temp source must exist while copying", deletedTempFiles.isEmpty());
                    return copiedTarget;
                },
                tempRecorded,
                deletedTempFiles::add
        );

        assertEquals(copiedTarget, copied);
        assertEquals(Collections.singletonList(tempRecorded), deletedTempFiles);

        List<File> failedCopyDeletes = new ArrayList<>();
        File nullCopy = MainViewModel.copySharedSourceAndCleanupTempFile(
                () -> null,
                tempRecorded,
                failedCopyDeletes::add
        );
        assertNull(nullCopy);
        assertEquals(Collections.singletonList(tempRecorded), failedCopyDeletes);

        List<File> throwingCopyDeletes = new ArrayList<>();
        RuntimeException expected = new RuntimeException("stream failed");
        try {
            MainViewModel.copySharedSourceAndCleanupTempFile(
                    () -> {
                        throw expected;
                    },
                    tempRecorded,
                    throwingCopyDeletes::add
            );
            fail("Expected exception to propagate");
        } catch (RuntimeException actual) {
            assertEquals(expected, actual);
        }
        assertEquals(Collections.singletonList(tempRecorded), throwingCopyDeletes);

        List<File> historyFileDeletes = new ArrayList<>();
        File historyCopy = MainViewModel.copySharedSourceAndCleanupTempFile(
                () -> copiedTarget,
                null,
                historyFileDeletes::add
        );
        assertEquals(copiedTarget, historyCopy);
        assertTrue(historyFileDeletes.isEmpty());
    }

    @Test
    public void cleanupCopiedFileOnProcessingFailure_preservesCopiedFileWhenTempSourceWasDeleted() throws IOException {
        File copiedExternalFile = tempFolder.newFile("shared_external.m4a");
        List<File> externalDeletes = new ArrayList<>();
        MainViewModel.cleanupCopiedFileOnProcessingFailure(copiedExternalFile, null, externalDeletes::add);
        assertEquals(Collections.singletonList(copiedExternalFile), externalDeletes);

        File tempInAppSegment = new File("record_123.wav");
        File copiedInAppRecording = tempFolder.newFile("1700000000_record_123.wav");
        List<File> inAppDeletes = new ArrayList<>();
        MainViewModel.cleanupCopiedFileOnProcessingFailure(copiedInAppRecording, tempInAppSegment, inAppDeletes::add);
        assertTrue(
                "Copied in-app recording must be preserved in shared history when temp source was deleted",
                inAppDeletes.isEmpty()
        );

        List<File> nullCopiedDeletes = new ArrayList<>();
        MainViewModel.cleanupCopiedFileOnProcessingFailure(null, null, nullCopiedDeletes::add);
        assertTrue(nullCopiedDeletes.isEmpty());
    }

    @Test
    public void pendingFilesForTranscription_deliversAllBufferedFilesInFifoOrderAndKeepsTranscribingUntilDrained() {
        Deque<File> queue = new ArrayDeque<>();
        MutableLiveData<File> liveData = new MutableLiveData<>();
        File first = new File("first.wav");
        File second = new File("second.wav");
        File third = new File("third.wav");

        // Enqueue multiple files while no observer has consumed them yet (e.g. Activity below STARTED)
        MainViewModel.enqueuePendingFileForTranscription(queue, liveData, first);
        MainViewModel.enqueuePendingFileForTranscription(queue, liveData, second);
        MainViewModel.enqueuePendingFileForTranscription(queue, liveData, third);
        MainViewModel.enqueuePendingFileForTranscription(queue, liveData, third); // duplicate reference

        assertEquals(first, liveData.getValue());
        assertEquals(
                AppExecutionState.TRANSCRIBING,
                MainViewModel.resolveExecutionStateForTasks(
                        AppExecutionState.TRANSCRIBING,
                        MainViewModel.hasActiveTranscriptionWork(false, 0, liveData.getValue() != null)
                )
        );

        // Attach observer matching MainActivity's consumption contract
        List<File> consumedFiles = new ArrayList<>();
        AtomicReference<AppExecutionState> executionState = new AtomicReference<>(AppExecutionState.TRANSCRIBING);
        liveData.observeForever(file -> {
            if (file != null) {
                consumedFiles.add(file);
                MainViewModel.advancePendingFileForTranscription(queue, liveData);
                executionState.set(
                        MainViewModel.resolveExecutionStateForTasks(
                                executionState.get(),
                                MainViewModel.hasActiveTranscriptionWork(false, 0, liveData.getValue() != null)
                        )
                );
            }
        });

        assertEquals(Arrays.asList(first, second, third, third), consumedFiles);
        assertTrue(queue.isEmpty());
        assertNull(liveData.getValue());
        assertEquals(AppExecutionState.IDLE, executionState.get());
    }

    @Test
    public void submitSharedUriPreparation_incrementsCounterBeforeTranscribingAndRestoresStateOnRejection() throws IOException {
        ExecutorService shutdownExecutor = Executors.newSingleThreadExecutor();
        shutdownExecutor.shutdown();

        File tempRecording = tempFolder.newFile("record_rejected.wav");
        AtomicInteger activePreparations = new AtomicInteger(0);
        AtomicInteger progressCount = new AtomicInteger(0);
        AtomicReference<AppExecutionState> executionState = new AtomicReference<>(AppExecutionState.IDLE);
        AtomicInteger preparationsObservedOnEnter = new AtomicInteger(-1);
        AtomicBoolean userNotifiedOfRejection = new AtomicBoolean(false);
        List<File> deletedTempFiles = new ArrayList<>();

        MainViewModel.submitSharedUriPreparation(
                shutdownExecutor,
                activePreparations,
                () -> {
                    preparationsObservedOnEnter.set(activePreparations.get());
                    executionState.set(AppExecutionState.TRANSCRIBING);
                    progressCount.incrementAndGet();
                },
                () -> fail("Rejected task should not run"),
                tempRecording,
                file -> {
                    deletedTempFiles.add(file);
                    assertTrue(file.delete());
                },
                () -> {
                    progressCount.decrementAndGet();
                    activePreparations.updateAndGet(v -> Math.max(0, v - 1));
                    executionState.set(
                            MainViewModel.resolveExecutionStateForTasks(
                                    executionState.get(),
                                    MainViewModel.hasActiveTranscriptionWork(false, activePreparations.get(), false)
                            )
                    );
                },
                () -> userNotifiedOfRejection.set(true)
        );

        assertEquals(
                "activeSharedUriPreparations must be incremented before TRANSCRIBING is published",
                1,
                preparationsObservedOnEnter.get()
        );
        assertEquals(Collections.singletonList(tempRecording), deletedTempFiles);
        assertFalse(tempRecording.exists());
        assertEquals(0, activePreparations.get());
        assertEquals(0, progressCount.get());
        assertEquals(AppExecutionState.IDLE, executionState.get());
        assertTrue(userNotifiedOfRejection.get());
    }

    @Test
    public void clearPendingFiles_clearsQueueAndResetsLiveData() {
        Deque<File> queue = new ArrayDeque<>();
        MutableLiveData<File> liveData = new MutableLiveData<>();
        File pending = new File("pending.wav");

        MainViewModel.enqueuePendingFileForTranscription(queue, liveData, pending);
        assertEquals(pending, liveData.getValue());
        assertFalse(queue.isEmpty());

        MainViewModel.clearPendingFilesForTranscription(queue, liveData);

        assertTrue(queue.isEmpty());
        assertNull(liveData.getValue());
    }

    @Test
    public void resolveExecutionStateForTasks_afterClearingPendingFilesAndNoTasks_transitionsToIdle() {
        AppExecutionState current = AppExecutionState.TRANSCRIBING;
        Deque<File> queue = new ArrayDeque<>();
        MutableLiveData<File> liveData = new MutableLiveData<>();
        MainViewModel.enqueuePendingFileForTranscription(queue, liveData, new File("pending.wav"));
        assertFalse(queue.isEmpty());

        MainViewModel.clearPendingFilesForTranscription(queue, liveData);
        assertTrue(queue.isEmpty());
        assertNull(liveData.getValue());

        boolean hasActiveWork = MainViewModel.hasActiveTranscriptionWork(false, 0, liveData.getValue() != null);
        AppExecutionState next = MainViewModel.resolveExecutionStateForTasks(current, hasActiveWork);
        assertEquals(AppExecutionState.IDLE, next);
    }

    @Test
    public void clearPendingFiles_offMainThreadWithDeferredDispatcher_keepsQueueAndLiveDataConsistentAndTransitionsToIdle() {
        Deque<File> queue = new ArrayDeque<>();
        MutableLiveData<File> liveData = new MutableLiveData<>();
        List<Runnable> pendingMainThreadActions = new ArrayList<>();
        AtomicReference<AppExecutionState> executionState = new AtomicReference<>(AppExecutionState.TRANSCRIBING);

        File first = new File("first.wav");
        File second = new File("second.wav");
        File afterClear = new File("after_clear.wav");

        MainViewModel.enqueuePendingFileForTranscription(queue, liveData, first);
        assertEquals(first, liveData.getValue());

        // Simulate background-thread clear posting atomically to main Looper
        MainViewModel.clearPendingFilesForTranscription(
                queue,
                liveData,
                false,
                pendingMainThreadActions::add,
                () -> {
                    boolean hasActiveWork = MainViewModel.hasActiveTranscriptionWork(
                            false,
                            0,
                            liveData.getValue() != null
                    );
                    executionState.set(
                            MainViewModel.resolveExecutionStateForTasks(executionState.get(), hasActiveWork)
                    );
                }
        );

        // Before the posted clear runs on main thread, queue and LiveData remain consistent
        assertEquals(1, pendingMainThreadActions.size());
        assertEquals(first, liveData.getValue());
        assertFalse(queue.isEmpty());
        assertEquals(AppExecutionState.TRANSCRIBING, executionState.get());

        // A main-thread enqueue arriving before the posted clear is cleared atomically with it
        MainViewModel.enqueuePendingFileForTranscription(queue, liveData, second);
        assertEquals(2, queue.size());

        // Drain the deferred main-thread clear
        for (Runnable action : new ArrayList<>(pendingMainThreadActions)) {
            action.run();
        }
        pendingMainThreadActions.clear();

        assertTrue(queue.isEmpty());
        assertNull(liveData.getValue());
        assertEquals(AppExecutionState.IDLE, executionState.get());

        // A subsequent main-thread enqueue is never clobbered or orphaned
        MainViewModel.enqueuePendingFileForTranscription(queue, liveData, afterClear);
        assertEquals(1, queue.size());
        assertEquals(afterClear, liveData.getValue());
    }

    @Test
    public void clearPendingFiles_onMainThread_clearsSynchronouslyWithoutUsingDispatcherAndRunsOnCleared() {
        Deque<File> queue = new ArrayDeque<>();
        MutableLiveData<File> liveData = new MutableLiveData<>();
        AtomicBoolean dispatcherInvoked = new AtomicBoolean(false);
        AtomicBoolean onClearedInvoked = new AtomicBoolean(false);
        AtomicReference<AppExecutionState> executionState = new AtomicReference<>(AppExecutionState.TRANSCRIBING);

        MainViewModel.enqueuePendingFileForTranscription(queue, liveData, new File("first.wav"));
        MainViewModel.enqueuePendingFileForTranscription(queue, liveData, new File("second.wav"));
        assertEquals(2, queue.size());

        MainViewModel.clearPendingFilesForTranscription(
                queue,
                liveData,
                true,
                runnable -> dispatcherInvoked.set(true),
                () -> {
                    onClearedInvoked.set(true);
                    assertTrue(queue.isEmpty());
                    assertNull(liveData.getValue());
                    boolean hasActiveWork = MainViewModel.hasActiveTranscriptionWork(
                            false,
                            0,
                            MainViewModel.hasPendingFilesForTranscription(queue)
                    );
                    executionState.set(
                            MainViewModel.resolveExecutionStateForTasks(executionState.get(), hasActiveWork)
                    );
                }
        );

        assertFalse(dispatcherInvoked.get());
        assertTrue(onClearedInvoked.get());
        assertTrue(queue.isEmpty());
        assertNull(liveData.getValue());
        assertEquals(AppExecutionState.IDLE, executionState.get());
    }

    @Test
    public void clearPendingFiles_offMainThreadWithCancelledDispatcher_doesNotExecuteCallbackAfterClear() {
        Deque<File> queue = new ArrayDeque<>();
        MutableLiveData<File> liveData = new MutableLiveData<>();
        List<Runnable> pendingMainThreadActions = new ArrayList<>();
        AtomicBoolean onClearedInvoked = new AtomicBoolean(false);

        File first = new File("first.wav");
        MainViewModel.enqueuePendingFileForTranscription(queue, liveData, first);

        MainViewModel.clearPendingFilesForTranscription(
                queue,
                liveData,
                false,
                pendingMainThreadActions::add,
                () -> onClearedInvoked.set(true)
        );
        assertEquals(1, pendingMainThreadActions.size());
        assertFalse(onClearedInvoked.get());

        // Simulate MainViewModel.onCleared() cancelling mainHandler callbacks and clearing synchronously
        pendingMainThreadActions.clear();
        MainViewModel.clearPendingFilesForTranscription(
                queue,
                liveData,
                true,
                pendingMainThreadActions::add,
                null
        );

        assertTrue(pendingMainThreadActions.isEmpty());
        assertFalse(onClearedInvoked.get());
        assertTrue(queue.isEmpty());
        assertNull(liveData.getValue());
    }

    @Test
    public void clearPendingFiles_withDeferredArchTaskExecutor_updatesLiveDataWhenPostedTaskRuns() {
        List<Runnable> postedTasks = new ArrayList<>();
        ArchTaskExecutor.getInstance().setDelegate(new TaskExecutor() {
            @Override
            public void executeOnDiskIO(@NonNull Runnable runnable) {
                runnable.run();
            }

            @Override
            public void postToMainThread(@NonNull Runnable runnable) {
                postedTasks.add(runnable);
            }

            @Override
            public boolean isMainThread() {
                return true;
            }
        });

        Deque<File> queue = new ArrayDeque<>();
        MutableLiveData<File> liveData = new MutableLiveData<>();
        File pending = new File("pending.wav");
        MainViewModel.enqueuePendingFileForTranscription(queue, liveData, pending);

        MainViewModel.clearPendingFilesForTranscription(queue, liveData);
        assertFalse(queue.isEmpty());
        assertEquals(pending, liveData.getValue());
        assertEquals(1, postedTasks.size());

        postedTasks.get(0).run();
        assertTrue(queue.isEmpty());
        assertNull(liveData.getValue());
    }

    @Test
    public void clearPendingFiles_withOnClearedAndDeferredArchTaskExecutor_transitionsToIdleWithoutStaleState() {
        List<Runnable> postedTasks = new ArrayList<>();
        ArchTaskExecutor.getInstance().setDelegate(new TaskExecutor() {
            @Override
            public void executeOnDiskIO(@NonNull Runnable runnable) {
                runnable.run();
            }

            @Override
            public void postToMainThread(@NonNull Runnable runnable) {
                postedTasks.add(runnable);
            }

            @Override
            public boolean isMainThread() {
                return true;
            }
        });

        Deque<File> queue = new ArrayDeque<>();
        MutableLiveData<File> liveData = new MutableLiveData<>();
        AtomicBoolean onClearedInvoked = new AtomicBoolean(false);
        AtomicReference<AppExecutionState> executionState = new AtomicReference<>(AppExecutionState.TRANSCRIBING);

        File first = new File("first.wav");
        File interim = new File("interim.wav");
        File afterClear = new File("after_clear.wav");
        MainViewModel.enqueuePendingFileForTranscription(queue, liveData, first);

        MainViewModel.clearPendingFilesForTranscription(
                queue,
                liveData,
                () -> {
                    onClearedInvoked.set(true);
                    assertFalse(MainViewModel.hasPendingFilesForTranscription(queue));
                    assertNull(liveData.getValue());
                    boolean hasActiveWork = MainViewModel.hasActiveTranscriptionWork(
                            false,
                            0,
                            MainViewModel.hasPendingFilesForTranscription(queue)
                    );
                    executionState.set(
                            MainViewModel.resolveExecutionStateForTasks(executionState.get(), hasActiveWork)
                    );
                }
        );

        assertFalse(onClearedInvoked.get());
        assertEquals(AppExecutionState.TRANSCRIBING, executionState.get());
        assertEquals(1, postedTasks.size());

        // An enqueue arriving before the deferred clear runs is cleared atomically with it
        MainViewModel.enqueuePendingFileForTranscription(queue, liveData, interim);
        assertEquals(2, queue.size());

        postedTasks.get(0).run();
        postedTasks.clear();

        assertTrue(onClearedInvoked.get());
        assertTrue(queue.isEmpty());
        assertNull(liveData.getValue());
        assertEquals(AppExecutionState.IDLE, executionState.get());

        // Subsequent enqueues are neither orphaned nor clobbered
        MainViewModel.enqueuePendingFileForTranscription(queue, liveData, afterClear);
        assertEquals(1, queue.size());
        assertEquals(afterClear, liveData.getValue());
    }
}
