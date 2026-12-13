package il.co.bensavit.beep;

import android.app.Application;
import android.os.Handler;
import android.os.Looper;

import androidx.annotation.Keep;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.os.HandlerCompat;
import androidx.lifecycle.AndroidViewModel;
import androidx.lifecycle.LiveData;
import androidx.lifecycle.MutableLiveData;
import androidx.lifecycle.Observer;
import androidx.work.Data;
import androidx.work.ExistingWorkPolicy;
import androidx.work.OneTimeWorkRequest;
import androidx.work.WorkInfo;
import androidx.work.WorkManager;

import java.io.File;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;

import il.co.bensavit.beep.services.TranscriptionWorker;
import il.co.bensavit.beep.utils.Logger;

/**
 * ViewModel dedicated to managing the WorkManager execution and observation lifecycle of a single
 * audio transcription task. Owned exclusively by {@link TaskExecutionCoordinator}; never observed
 * directly by RecyclerView ViewHolders.
 *
 * <p><b>Architecture Metadata:</b></p>
 * <ul>
 *   <li><b>Threading Model:</b> Main Thread (UI Thread / State Owner) - Observes WorkManager background tasks</li>
 *   <li><b>Singleton / Scope:</b> ViewModel-Scoped (Per-task ViewModel instance managed by TaskExecutionCoordinator)</li>
 *   <li><b>Architectural Role:</b> Task Execution / WorkManager Observer Wrapper</li>
 *   <li><b>Statefulness:</b> Stateful (Tracks active WorkManager work ID and observer lifecycle)</li>
 * </ul>
 */
@Keep
public class TranscriptionTaskViewModel extends AndroidViewModel implements TaskExecutionCoordinator.TaskRunner {

    private static final String TAG = "TranscriptionTaskVM";
    public static final String TRANSCRIPTION_QUEUE_NAME = "beep_transcription_queue";

    private final Handler mainHandler;

    private static final MutableLiveData<Boolean> _isTranscriptionRunning = new MutableLiveData<>(false);
    public static final LiveData<Boolean> isTranscriptionRunning = _isTranscriptionRunning;

    private static final MutableLiveData<Integer> _activeTaskCount = new MutableLiveData<>(0);
    public static final LiveData<Integer> activeTaskCount = _activeTaskCount;

    private static volatile int sActiveTranscriptionCount = 0;

    private static synchronized void updateTranscriptionRunning(boolean increment) {
        sActiveTranscriptionCount = Math.max(0, sActiveTranscriptionCount + (increment ? 1 : -1));
        boolean running = sActiveTranscriptionCount > 0;
        int count = sActiveTranscriptionCount;
        if (Looper.myLooper() == Looper.getMainLooper()) {
            _isTranscriptionRunning.setValue(running);
            _activeTaskCount.setValue(count);
        } else {
            _isTranscriptionRunning.postValue(running);
            _activeTaskCount.postValue(count);
        }
    }

    public static boolean isAnyTranscriptionRunning() {
        return sActiveTranscriptionCount > 0;
    }

    public static int getActiveTaskCount() {
        return sActiveTranscriptionCount;
    }

    private final Object mObserverLock = new Object();
    private volatile UUID mCurrentWorkId;
    private volatile Observer<WorkInfo> mWorkInfoObserver;
    private volatile LiveData<WorkInfo> mWorkInfoLiveData;
    private final AtomicBoolean mIsTaskRunning = new AtomicBoolean(false);

    private volatile String mTaskKey;
    private volatile TaskStateListener mTaskStateListener;
    private volatile long mStartTime = 0;

    public TranscriptionTaskViewModel(@NonNull Application application) {
        super(application);
        this.mainHandler = HandlerCompat.createAsync(Looper.getMainLooper());
    }

    @Override
    public void initTask(@NonNull String taskKey, @Nullable TaskStateListener taskStateListener) {
        this.mTaskKey = taskKey;
        this.mTaskStateListener = taskStateListener;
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

        mStartTime = 0;
        WorkManager workManager = WorkManager.getInstance(getApplication());
        workManager.enqueueUniqueWork(
                TRANSCRIPTION_QUEUE_NAME,
                ExistingWorkPolicy.APPEND_OR_REPLACE,
                workRequest
        );

        if (!mIsTaskRunning.getAndSet(true)) {
            updateTranscriptionRunning(true);
        }

        ensureWorkInfoObserver(workId);
        bindWorkInfoObserver(workManager, workId);
    }

    @Override
    public void observeExistingWork(@Nullable String workIdStr) {
        if (workIdStr == null || workIdStr.isEmpty() || mCurrentWorkId != null) {
            return;
        }
        try {
            cleanupObserver();
            final UUID workId = UUID.fromString(workIdStr);
            mStartTime = 0;
            WorkManager workManager = WorkManager.getInstance(getApplication());

            if (mIsTaskRunning.compareAndSet(false, true)) {
                updateTranscriptionRunning(true);
            }

            ensureWorkInfoObserver(workId);
            bindWorkInfoObserver(workManager, workId);
        } catch (Exception e) {
            Logger.e(TAG, "Failed to parse work ID: " + workIdStr, e);
            if (mIsTaskRunning.compareAndSet(true, false)) {
                updateTranscriptionRunning(false);
            }
            cleanupObserver();
        }
    }

    private void bindWorkInfoObserver(WorkManager workManager, UUID workId) {
        if (Looper.myLooper() == Looper.getMainLooper()) {
            synchronized (mObserverLock) {
                if (mWorkInfoObserver != null && mCurrentWorkId != null && mCurrentWorkId.equals(workId)) {
                    mWorkInfoLiveData = workManager.getWorkInfoByIdLiveData(workId);
                    mWorkInfoLiveData.observeForever(mWorkInfoObserver);
                }
            }
        } else {
            mainHandler.post(() -> bindWorkInfoObserver(workManager, workId));
        }
    }

    private void ensureWorkInfoObserver(UUID workId) {
        synchronized (mObserverLock) {
            cleanupObserver();
            mCurrentWorkId = workId;
            mWorkInfoObserver = new Observer<WorkInfo>() {
                @Override
                public void onChanged(WorkInfo workInfo) {
                    if (workInfo == null) {
                        return;
                    }
                    String taskKey = mTaskKey;
                    TaskStateListener listener = mTaskStateListener;

                    if ((workInfo.getState() == WorkInfo.State.RUNNING || !workInfo.getProgress().getKeyValueMap().isEmpty()) && mStartTime == 0) {
                        mStartTime = System.currentTimeMillis();
                    }

                    Data progress = workInfo.getProgress();
                    String progressMsg = progress.getString(TranscriptionWorker.KEY_PROGRESS);
                    String progressModel = progress.getString(TranscriptionWorker.KEY_MODEL_NAME);
                    if ((progressMsg != null || (progressModel != null && !progressModel.isEmpty()))
                            && listener != null && taskKey != null && !workInfo.getState().isFinished()) {
                        listener.onTaskProgress(taskKey, progressMsg, progressModel);
                    }

                    if (workInfo.getState().isFinished()) {
                        boolean wasRunning = mIsTaskRunning.compareAndSet(true, false);
                        if (wasRunning) {
                            updateTranscriptionRunning(false);
                        }
                        long fallbackElapsedMs = mStartTime > 0 ? System.currentTimeMillis() - mStartTime : 0;

                        LiveData<WorkInfo> targetLiveData = mWorkInfoLiveData;
                        cleanupObserver(targetLiveData, this);

                        if (listener != null && taskKey != null) {
                            Data outputData = workInfo.getOutputData();
                            String outputResult = outputData.getString(TranscriptionWorker.KEY_RESULT);
                            String outputError = outputData.getString(TranscriptionWorker.KEY_ERROR);
                            String outputModel = outputData.getString(TranscriptionWorker.KEY_MODEL_NAME);
                            listener.onTaskFinished(
                                    taskKey,
                                    workInfo.getState(),
                                    outputResult,
                                    outputError,
                                    outputModel,
                                    fallbackElapsedMs
                            );
                        }
                    }
                }
            };
        }
    }

    private void dispatchRemoveObserver(LiveData<WorkInfo> liveData, Observer<WorkInfo> observer) {
        if (liveData != null && observer != null) {
            if (Looper.myLooper() == Looper.getMainLooper()) {
                liveData.removeObserver(observer);
            } else {
                mainHandler.post(() -> liveData.removeObserver(observer));
            }
        }
    }

    private void cleanupObserver() {
        LiveData<WorkInfo> liveData;
        Observer<WorkInfo> observer;
        synchronized (mObserverLock) {
            liveData = mWorkInfoLiveData;
            observer = mWorkInfoObserver;
            mWorkInfoObserver = null;
            mWorkInfoLiveData = null;
            mCurrentWorkId = null;
        }
        dispatchRemoveObserver(liveData, observer);
    }

    private void cleanupObserver(LiveData<WorkInfo> targetLiveData, Observer<WorkInfo> targetObserver) {
        dispatchRemoveObserver(targetLiveData, targetObserver);
        synchronized (mObserverLock) {
            if (targetLiveData != null && targetLiveData == mWorkInfoLiveData && targetObserver == mWorkInfoObserver) {
                mWorkInfoObserver = null;
                mWorkInfoLiveData = null;
                mCurrentWorkId = null;
            }
        }
    }

    /**
     * Cancels active WorkManager execution and cleans up observers without emitting a terminal
     * state mutation to TaskRepository (used when removing or resending a task).
     */
    @Override
    public void cancelWithoutPersisting() {
        cancelWithoutPersistingExcept(null);
    }

    private void cancelWithoutPersistingExcept(@Nullable UUID excludedWorkId) {
        UUID workIdToCancel;
        synchronized (mObserverLock) {
            workIdToCancel = mCurrentWorkId;
        }
        cleanupObserver();

        if (workIdToCancel != null && !workIdToCancel.equals(excludedWorkId)) {
            Logger.i(TAG, "Cancelling transcription task: " + workIdToCancel);
            WorkManager workManager = WorkManager.getInstance(getApplication());
            workManager.cancelWorkById(workIdToCancel);
        }

        if (mIsTaskRunning.compareAndSet(true, false)) {
            updateTranscriptionRunning(false);
        }
    }

    @Override
    public void dispose() {
        if (Looper.myLooper() == Looper.getMainLooper()) {
            cancelWithoutPersisting();
            mTaskStateListener = null;
            mTaskKey = null;
        } else {
            mainHandler.post(this::dispose);
        }
    }

    @Override
    protected void onCleared() {
        super.onCleared();
        dispose();
    }
}
