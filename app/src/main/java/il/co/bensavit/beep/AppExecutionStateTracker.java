package il.co.bensavit.beep;

import android.os.Handler;
import android.os.Looper;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.lifecycle.LiveData;
import androidx.lifecycle.MutableLiveData;

import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;

import il.co.bensavit.beep.data.AppExecutionState;
import il.co.bensavit.beep.data.TaskEntry;
import il.co.bensavit.beep.data.TaskStatus;

/**
 * Tracks the application-wide execution state machine ({@link AppExecutionState}) across
 * audio recording, active transcription tasks, and in-flight shared media imports, along with
 * reference-counted global progress indicator visibility.
 *
 * <p><b>Architecture Metadata:</b></p>
 * <ul>
 *   <li><b>Threading Model:</b> Thread-Safe / Main-Thread LiveData Publisher - Uses atomic counters and posts state updates safely</li>
 *   <li><b>Singleton / Scope:</b> ViewModel-Scoped (Owned by {@link MainViewModel})</li>
 *   <li><b>Architectural Role:</b> Presentation State Helper / Execution State Machine &amp; Progress Counter</li>
 *   <li><b>Statefulness:</b> Stateful (Holds execution state LiveData and atomic active work counters)</li>
 * </ul>
 */
public class AppExecutionStateTracker {

    private final Consumer<Runnable> mainThreadPoster;
    private final MutableLiveData<AppExecutionState> _appExecutionState = new MutableLiveData<>(AppExecutionState.IDLE);
    public final LiveData<AppExecutionState> appExecutionState = _appExecutionState;

    private final AtomicInteger activeSharedUriPreparations = new AtomicInteger(0);
    private final AtomicInteger activeProgressCount = new AtomicInteger(0);

    private final MutableLiveData<Boolean> _isProgressVisible = new MutableLiveData<>(false);
    public final LiveData<Boolean> isProgressVisible = _isProgressVisible;

    public AppExecutionStateTracker(@NonNull Handler mainHandler) {
        this(mainHandler::post);
    }

    AppExecutionStateTracker(@NonNull Consumer<Runnable> mainThreadPoster) {
        this.mainThreadPoster = mainThreadPoster;
    }

    @NonNull
    public AppExecutionState getExecutionState() {
        AppExecutionState state = _appExecutionState.getValue();
        return state != null ? state : AppExecutionState.IDLE;
    }

    public void updateExecutionState(@NonNull AppExecutionState newState) {
        if (isOnMainThread()) {
            _appExecutionState.setValue(newState);
        } else {
            _appExecutionState.postValue(newState);
        }
    }

    public void reconcileWithTasks(@Nullable List<TaskEntry> tasks) {
        reconcileWithRunningTask(hasRunningTask(tasks));
    }

    public void reconcileWithRunningTask(boolean hasRunningTask) {
        boolean hasActiveWork = hasActiveTranscriptionWork(hasRunningTask, activeSharedUriPreparations.get());
        AppExecutionState current = getExecutionState();
        AppExecutionState next = resolveExecutionStateForTasks(current, hasActiveWork);
        if (next != current) {
            updateExecutionState(next);
        }
    }

    public void finishRecording(boolean hasRunningTask) {
        boolean hasActiveWork = hasActiveTranscriptionWork(hasRunningTask, activeSharedUriPreparations.get());
        AppExecutionState current = getExecutionState();
        AppExecutionState next = resolveExecutionStateAfterRecording(current, hasActiveWork);
        if (next != current) {
            updateExecutionState(next);
        }
    }

    public void beginSharedUriPreparation() {
        activeSharedUriPreparations.incrementAndGet();
        updateExecutionState(AppExecutionState.TRANSCRIBING);
        incrementProgress();
    }

    public void completeSharedUriPreparationOnMainThread(boolean hasRunningTask) {
        activeSharedUriPreparations.updateAndGet(v -> Math.max(0, v - 1));
        reconcileWithRunningTask(hasRunningTask);
    }

    public void finishSharedUriPreparation(@NonNull BooleanSupplier hasRunningTaskSupplier) {
        if (isOnMainThread()) {
            completeSharedUriPreparationOnMainThread(hasRunningTaskSupplier.getAsBoolean());
        } else {
            mainThreadPoster.accept(() -> completeSharedUriPreparationOnMainThread(hasRunningTaskSupplier.getAsBoolean()));
        }
    }

    public void incrementProgress() {
        if (activeProgressCount.getAndIncrement() == 0) {
            if (isOnMainThread()) {
                _isProgressVisible.setValue(true);
            } else {
                _isProgressVisible.postValue(true);
            }
        }
    }

    public void decrementProgress() {
        int count = activeProgressCount.updateAndGet(v -> Math.max(0, v - 1));
        if (count == 0) {
            if (isOnMainThread()) {
                _isProgressVisible.setValue(false);
            } else {
                _isProgressVisible.postValue(false);
            }
        }
    }

    @NonNull
    public static AppExecutionState resolveExecutionStateForTasks(
            @Nullable AppExecutionState current,
            boolean hasRunningTask
    ) {
        if (hasRunningTask) {
            if (current == null || current == AppExecutionState.IDLE) {
                return AppExecutionState.TRANSCRIBING;
            }
            return current;
        }
        if (current == AppExecutionState.TRANSCRIBING) {
            return AppExecutionState.IDLE;
        }
        return current != null ? current : AppExecutionState.IDLE;
    }

    @NonNull
    public static AppExecutionState resolveExecutionStateAfterRecording(
            @Nullable AppExecutionState current,
            boolean hasRunningTask
    ) {
        if (current == null || current == AppExecutionState.RECORDING) {
            return hasRunningTask ? AppExecutionState.TRANSCRIBING : AppExecutionState.IDLE;
        }
        return current;
    }

    public static boolean hasRunningTask(@Nullable List<TaskEntry> tasks) {
        if (tasks != null) {
            for (TaskEntry entry : tasks) {
                if (entry != null && entry.status == TaskStatus.RUNNING) {
                    return true;
                }
            }
        }
        return false;
    }

    public static int getActiveTaskCount(@Nullable List<TaskEntry> tasks) {
        int count = 0;
        if (tasks != null) {
            for (TaskEntry entry : tasks) {
                if (entry != null && entry.status == TaskStatus.RUNNING) {
                    count++;
                }
            }
        }
        return count;
    }

    public static boolean hasActiveTranscriptionWork(
            boolean hasRunningTask,
            int activeSharedUriPreparations
    ) {
        return hasRunningTask || activeSharedUriPreparations > 0;
    }

    public static boolean isOnMainThread() {
        Looper mainLooper = Looper.getMainLooper();
        return mainLooper != null && Looper.myLooper() == mainLooper;
    }
}
