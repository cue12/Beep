package il.co.bensavit.beep;

import androidx.annotation.NonNull;
import androidx.arch.core.executor.ArchTaskExecutor;
import androidx.arch.core.executor.TaskExecutor;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.io.File;
import java.util.Arrays;
import java.util.Collections;

import il.co.bensavit.beep.data.AppExecutionState;
import il.co.bensavit.beep.data.TaskEntry;
import il.co.bensavit.beep.data.TaskStatus;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class AppExecutionStateTrackerTest {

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
                AppExecutionStateTracker.resolveExecutionStateForTasks(AppExecutionState.IDLE, true)
        );
    }

    @Test
    public void resolveExecutionStateForTasks_nullWithRunningTask_transitionsToTranscribing() {
        assertEquals(
                AppExecutionState.TRANSCRIBING,
                AppExecutionStateTracker.resolveExecutionStateForTasks(null, true)
        );
    }

    @Test
    public void resolveExecutionStateForTasks_nullWithNoRunningTask_transitionsToIdle() {
        assertEquals(
                AppExecutionState.IDLE,
                AppExecutionStateTracker.resolveExecutionStateForTasks(null, false)
        );
    }

    @Test
    public void resolveExecutionStateForTasks_recordingWithRunningTask_preservesRecording() {
        assertEquals(
                AppExecutionState.RECORDING,
                AppExecutionStateTracker.resolveExecutionStateForTasks(AppExecutionState.RECORDING, true)
        );
    }

    @Test
    public void resolveExecutionStateForTasks_recordingWithNoRunningTask_preservesRecording() {
        assertEquals(
                AppExecutionState.RECORDING,
                AppExecutionStateTracker.resolveExecutionStateForTasks(AppExecutionState.RECORDING, false)
        );
    }

    @Test
    public void resolveExecutionStateForTasks_transcribingWithRunningTask_remainsTranscribing() {
        assertEquals(
                AppExecutionState.TRANSCRIBING,
                AppExecutionStateTracker.resolveExecutionStateForTasks(AppExecutionState.TRANSCRIBING, true)
        );
    }

    @Test
    public void resolveExecutionStateForTasks_transcribingWithNoRunningTask_transitionsToIdle() {
        assertEquals(
                AppExecutionState.IDLE,
                AppExecutionStateTracker.resolveExecutionStateForTasks(AppExecutionState.TRANSCRIBING, false)
        );
    }

    @Test
    public void resolveExecutionStateAfterRecording_recordingWithRunningTask_restoresTranscribing() {
        assertEquals(
                AppExecutionState.TRANSCRIBING,
                AppExecutionStateTracker.resolveExecutionStateAfterRecording(AppExecutionState.RECORDING, true)
        );
    }

    @Test
    public void resolveExecutionStateAfterRecording_recordingWithNoRunningTask_transitionsToIdle() {
        assertEquals(
                AppExecutionState.IDLE,
                AppExecutionStateTracker.resolveExecutionStateAfterRecording(AppExecutionState.RECORDING, false)
        );
    }

    @Test
    public void resolveExecutionStateAfterRecording_nullWithRunningTask_transitionsToTranscribing() {
        assertEquals(
                AppExecutionState.TRANSCRIBING,
                AppExecutionStateTracker.resolveExecutionStateAfterRecording(null, true)
        );
    }

    @Test
    public void resolveExecutionStateAfterRecording_nullWithNoRunningTask_transitionsToIdle() {
        assertEquals(
                AppExecutionState.IDLE,
                AppExecutionStateTracker.resolveExecutionStateAfterRecording(null, false)
        );
    }

    @Test
    public void resolveExecutionStateAfterRecording_transcribingState_remainsTranscribing() {
        assertEquals(
                AppExecutionState.TRANSCRIBING,
                AppExecutionStateTracker.resolveExecutionStateAfterRecording(AppExecutionState.TRANSCRIBING, true)
        );
    }

    @Test
    public void resolveExecutionStateAfterRecording_idleState_remainsIdle() {
        assertEquals(
                AppExecutionState.IDLE,
                AppExecutionStateTracker.resolveExecutionStateAfterRecording(AppExecutionState.IDLE, false)
        );
    }

    @Test
    public void resolveExecutionStateAfterRecording_transcribingWithNoRunningTask_remainsTranscribing() {
        assertEquals(
                AppExecutionState.TRANSCRIBING,
                AppExecutionStateTracker.resolveExecutionStateAfterRecording(AppExecutionState.TRANSCRIBING, false)
        );
    }

    @Test
    public void hasRunningTask_nullOrEmptyOrCompleted_returnsFalse() {
        assertFalse(AppExecutionStateTracker.hasRunningTask(null));
        assertFalse(AppExecutionStateTracker.hasRunningTask(Collections.emptyList()));

        TaskEntry succeeded = new TaskEntry(new File("a.wav"), "k1");
        succeeded.status = TaskStatus.SUCCEEDED;
        TaskEntry failed = new TaskEntry(new File("b.wav"), "k2");
        failed.status = TaskStatus.FAILED;
        assertFalse(AppExecutionStateTracker.hasRunningTask(Arrays.asList(succeeded, failed)));
    }

    @Test
    public void hasRunningTask_containsRunningTask_returnsTrue() {
        TaskEntry succeeded = new TaskEntry(new File("a.wav"), "k1");
        succeeded.status = TaskStatus.SUCCEEDED;
        TaskEntry running = new TaskEntry(new File("b.wav"), "k2");
        running.status = TaskStatus.RUNNING;
        assertTrue(AppExecutionStateTracker.hasRunningTask(Arrays.asList(succeeded, running)));
    }

    @Test
    public void hasRunningTask_ignoresNullElements() {
        TaskEntry succeeded = new TaskEntry(new File("a.wav"), "k1");
        succeeded.status = TaskStatus.SUCCEEDED;
        assertFalse(AppExecutionStateTracker.hasRunningTask(Arrays.asList(null, succeeded, null)));

        TaskEntry running = new TaskEntry(new File("b.wav"), "k2");
        running.status = TaskStatus.RUNNING;
        assertTrue(AppExecutionStateTracker.hasRunningTask(Arrays.asList(null, running)));
    }

    @Test
    public void hasActiveTranscriptionWork_remainsTrueWhileRunningTaskOrSharedUriPreparationExists() {
        assertTrue(AppExecutionStateTracker.hasActiveTranscriptionWork(true, 0));
        assertTrue(AppExecutionStateTracker.hasActiveTranscriptionWork(false, 1));
        assertFalse(AppExecutionStateTracker.hasActiveTranscriptionWork(false, 0));
    }

    @Test
    public void sharedPreparationLifecycle_maintainsTranscribingUntilCompleted() {
        AppExecutionStateTracker tracker = new AppExecutionStateTracker(Runnable::run);
        assertEquals(AppExecutionState.IDLE, tracker.getExecutionState());
        assertEquals(Boolean.FALSE, tracker.isProgressVisible.getValue());

        tracker.beginSharedUriPreparation();
        assertEquals(AppExecutionState.TRANSCRIBING, tracker.getExecutionState());
        assertEquals(Boolean.TRUE, tracker.isProgressVisible.getValue());

        // Task list update with no running task must keep TRANSCRIBING while shared prep is active
        tracker.reconcileWithTasks(Collections.emptyList());
        assertEquals(AppExecutionState.TRANSCRIBING, tracker.getExecutionState());

        tracker.finishSharedUriPreparation(() -> false);
        tracker.decrementProgress();
        assertEquals(AppExecutionState.IDLE, tracker.getExecutionState());
        assertEquals(Boolean.FALSE, tracker.isProgressVisible.getValue());
    }

    @Test
    public void progressCounter_handlesNestedIncrementsAndUnderflowClamping() {
        AppExecutionStateTracker tracker = new AppExecutionStateTracker(Runnable::run);
        tracker.incrementProgress();
        tracker.incrementProgress();
        assertEquals(Boolean.TRUE, tracker.isProgressVisible.getValue());

        tracker.decrementProgress();
        assertEquals(Boolean.TRUE, tracker.isProgressVisible.getValue());

        tracker.decrementProgress();
        assertEquals(Boolean.FALSE, tracker.isProgressVisible.getValue());

        // Extra decrement should not break subsequent increment
        tracker.decrementProgress();
        assertEquals(Boolean.FALSE, tracker.isProgressVisible.getValue());

        tracker.incrementProgress();
        assertEquals(Boolean.TRUE, tracker.isProgressVisible.getValue());
    }

    @Test
    public void isOnMainThread_returnsFalseWhenMainLooperIsNullInUnitTests() {
        assertFalse(AppExecutionStateTracker.isOnMainThread());
    }
}
