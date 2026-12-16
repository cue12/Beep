package il.co.bensavit.beep;

import android.app.Application;
import android.os.Looper;

import androidx.annotation.Keep;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.lifecycle.AndroidViewModel;
import androidx.lifecycle.LiveData;
import androidx.lifecycle.MutableLiveData;
import androidx.work.Data;
import androidx.work.ExistingWorkPolicy;
import androidx.work.OneTimeWorkRequest;
import androidx.work.WorkManager;

import java.io.File;
import java.util.UUID;

import il.co.bensavit.beep.services.TranscriptionWorker;
import il.co.bensavit.beep.utils.Logger;

/**
 * ViewModel dedicated to submitting WorkManager requests for background transcription tasks.
 * Owned exclusively by {@link TaskExecutionCoordinator}.
 *
 * <p><b>Architecture Metadata:</b></p>
 * <ul>
 *   <li><b>Threading Model:</b> Main Thread (UI Thread / Submission Owner)</li>
 *   <li><b>Singleton / Scope:</b> ViewModel-Scoped (Per-task ViewModel instance managed by TaskExecutionCoordinator)</li>
 *   <li><b>Architectural Role:</b> Presentation Bridge / WorkManager Execution Enqueuer</li>
 *   <li><b>Statefulness:</b> Stateless with respect to UI data flow (Task updates flow strictly via TaskRepository SSOT)</li>
 * </ul>
 */
@Keep
public class TranscriptionTaskViewModel extends AndroidViewModel implements TaskExecutionCoordinator.TaskRunner {

    private static final String TAG = "TranscriptionTaskVM";
    public static final String TRANSCRIPTION_QUEUE_NAME = "beep_transcription_queue";

    private static final MutableLiveData<Boolean> _isTranscriptionRunning = new MutableLiveData<>(false);
    public static final LiveData<Boolean> isTranscriptionRunning = _isTranscriptionRunning;

    private static final MutableLiveData<Integer> _activeTaskCount = new MutableLiveData<>(0);
    public static final LiveData<Integer> activeTaskCount = _activeTaskCount;

    private static volatile int sActiveTranscriptionCount = 0;

    public static synchronized void updateTranscriptionRunning(boolean increment) {
        sActiveTranscriptionCount = Math.max(0, sActiveTranscriptionCount + (increment ? 1 : -1));
        boolean running = sActiveTranscriptionCount > 0;
        int count = sActiveTranscriptionCount;
        if (Looper.getMainLooper() != null && Looper.myLooper() == Looper.getMainLooper()) {
            _isTranscriptionRunning.setValue(running);
            _activeTaskCount.setValue(count);
        } else {
            _isTranscriptionRunning.postValue(running);
            _activeTaskCount.postValue(count);
        }
    }

    public static synchronized void setActiveTaskCount(int count) {
        sActiveTranscriptionCount = Math.max(0, count);
        boolean running = sActiveTranscriptionCount > 0;
        if (Looper.getMainLooper() != null && Looper.myLooper() == Looper.getMainLooper()) {
            _isTranscriptionRunning.setValue(running);
            _activeTaskCount.setValue(sActiveTranscriptionCount);
        } else {
            _isTranscriptionRunning.postValue(running);
            _activeTaskCount.postValue(sActiveTranscriptionCount);
        }
    }

    public static boolean isAnyTranscriptionRunning() {
        return sActiveTranscriptionCount > 0;
    }

    public static int getActiveTaskCount() {
        return sActiveTranscriptionCount;
    }

    private volatile UUID mCurrentWorkId;
    private volatile String mTaskKey;

    public TranscriptionTaskViewModel(@NonNull Application application) {
        super(application);
    }

    @Override
    public void initTask(@NonNull String taskKey, @Nullable TaskStateListener taskStateListener) {
        this.mTaskKey = taskKey;
    }

    @NonNull
    public static OneTimeWorkRequest createWorkRequest(
            @NonNull File file,
            @Nullable String language,
            boolean useGemini,
            @Nullable String taskKey
    ) {
        Data.Builder inputDataBuilder = new Data.Builder()
                .putString(TranscriptionWorker.KEY_FILE_PATH, file.getAbsolutePath())
                .putString(TranscriptionWorker.KEY_LANGUAGE, language != null ? language : "auto")
                .putBoolean(TranscriptionWorker.KEY_USE_GEMINI, useGemini);
        if (taskKey != null) {
            inputDataBuilder.putString(TranscriptionWorker.KEY_TASK_KEY, taskKey);
        }
        return new OneTimeWorkRequest.Builder(TranscriptionWorker.class)
                .setInputData(inputDataBuilder.build())
                .build();
    }

    @Override
    public void enqueueAndObserveWork(@NonNull OneTimeWorkRequest workRequest) {
        final UUID workId = workRequest.getId();
        cancelWithoutPersistingExcept(workId);
        mCurrentWorkId = workId;

        WorkManager workManager = WorkManager.getInstance(getApplication());
        workManager.enqueueUniqueWork(
                TRANSCRIPTION_QUEUE_NAME,
                ExistingWorkPolicy.APPEND_OR_REPLACE,
                workRequest
        );
    }

    @Override
    public void observeExistingWork(@Nullable String workIdStr) {
        if (workIdStr == null || workIdStr.isEmpty() || mCurrentWorkId != null) {
            return;
        }
        try {
            mCurrentWorkId = UUID.fromString(workIdStr);
        } catch (Exception e) {
            Logger.e(TAG, "Failed to parse work ID: " + workIdStr, e);
        }
    }

    @Override
    public void cancelWithoutPersisting() {
        cancelWithoutPersistingExcept(null);
    }

    private void cancelWithoutPersistingExcept(@Nullable UUID excludedWorkId) {
        UUID workIdToCancel = mCurrentWorkId;
        mCurrentWorkId = null;

        if (workIdToCancel != null && !workIdToCancel.equals(excludedWorkId)) {
            Logger.i(TAG, "Cancelling transcription task: " + workIdToCancel);
            WorkManager workManager = WorkManager.getInstance(getApplication());
            workManager.cancelWorkById(workIdToCancel);
        }
    }

    @Override
    public void dispose() {
        cancelWithoutPersisting();
        mTaskKey = null;
    }

    @Override
    protected void onCleared() {
        super.onCleared();
        dispose();
    }
}
