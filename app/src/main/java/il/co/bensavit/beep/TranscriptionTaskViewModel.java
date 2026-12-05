package il.co.bensavit.beep;

import android.app.Application;
import android.os.Handler;
import android.os.Looper;

import androidx.annotation.Keep;
import androidx.annotation.NonNull;
import androidx.core.os.HandlerCompat;
import androidx.lifecycle.AndroidViewModel;
import androidx.lifecycle.LiveData;
import androidx.lifecycle.MutableLiveData;
import androidx.lifecycle.Observer;
import androidx.work.Data;
import androidx.work.OneTimeWorkRequest;
import androidx.work.WorkInfo;
import androidx.work.WorkManager;

import java.io.File;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;

import il.co.bensavit.beep.data.TaskEntry;
import il.co.bensavit.beep.data.TaskStatus;
import il.co.bensavit.beep.services.TranscriptionWorker;
import il.co.bensavit.beep.utils.Logger;

/**
 * ViewModel dedicated to managing the lifecycle, progress, and execution of a single
 * audio transcription task using WorkManager.
 *
 * <p><b>Architecture Metadata:</b></p>
 * <ul>
 *   <li><b>Threading Model:</b> Main Thread (UI Thread / State Owner) - Observes WorkManager background tasks and posts LiveData</li>
 *   <li><b>Singleton / Scope:</b> ViewModel-Scoped (Per-task ViewModel instance scope)</li>
 *   <li><b>Architectural Role:</b> Presentation ViewModel / Task Execution State Holder</li>
 *   <li><b>Statefulness:</b> Stateful (Tracks active WorkManager work IDs and progress messages)</li>
 * </ul>
 */
@Keep
public class TranscriptionTaskViewModel extends AndroidViewModel {

    private static final String TAG = "TranscriptionTaskVM";

    private final Handler mainHandler;

    private static final MutableLiveData<Boolean> _isTranscriptionRunning = new MutableLiveData<>(false);
    public static final LiveData<Boolean> isTranscriptionRunning = _isTranscriptionRunning;

    private static final MutableLiveData<Integer> _activeTaskCount = new MutableLiveData<>(0);
    public static final LiveData<Integer> activeTaskCount = _activeTaskCount;

    private static volatile int sActiveTranscriptionCount = 0;

    private static synchronized void updateTranscriptionRunning(boolean increment) {
        sActiveTranscriptionCount = Math.max(0, sActiveTranscriptionCount + (increment ? 1 : -1));
        _isTranscriptionRunning.postValue(sActiveTranscriptionCount > 0);
        _activeTaskCount.postValue(sActiveTranscriptionCount);
    }

    public static boolean isAnyTranscriptionRunning() {
        return sActiveTranscriptionCount > 0;
    }

    public static int getActiveTaskCount() {
        return sActiveTranscriptionCount;
    }

    private final MutableLiveData<String> _transcriptionText = new MutableLiveData<>();
    public final LiveData<String> transcriptionText = _transcriptionText;

    private final MutableLiveData<Boolean> _isProgressVisible = new MutableLiveData<>(false);
    public final LiveData<Boolean> isProgressVisible = _isProgressVisible;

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

    public void initTask(String taskKey, TaskStateListener taskStateListener) {
        this.mTaskKey = taskKey;
        this.mTaskStateListener = taskStateListener;
    }

    public void setRestoredResult(String text, boolean isProgressVisible) {
        _transcriptionText.setValue(text);
        _isProgressVisible.setValue(isProgressVisible);
    }

    public void runTranscription(File file, String language, boolean useGemini) {
        stopTranscription(); // Cancel any existing transcription before starting a new one

        mStartTime = System.currentTimeMillis();

        Data.Builder inputDataBuilder = new Data.Builder()
                .putString(TranscriptionWorker.KEY_FILE_PATH, file.getAbsolutePath())
                .putString(TranscriptionWorker.KEY_LANGUAGE, language != null ? language : "auto")
                .putBoolean(TranscriptionWorker.KEY_USE_GEMINI, useGemini);
        if (mTaskKey != null) {
            inputDataBuilder.putString(TranscriptionWorker.KEY_TASK_KEY, mTaskKey);
        }
        Data inputData = inputDataBuilder.build();

        OneTimeWorkRequest workRequest = new OneTimeWorkRequest.Builder(TranscriptionWorker.class)
                .setInputData(inputData)
                .build();

        WorkManager workManager = WorkManager.getInstance(getApplication());
        workManager.enqueue(workRequest);

        final UUID workId = workRequest.getId();

        if (mTaskStateListener != null && mTaskKey != null) {
            mTaskStateListener.updateTaskWorkId(mTaskKey, workId.toString());
        }

        if (!mIsTaskRunning.getAndSet(true)) {
            updateTranscriptionRunning(true);
        }

        _transcriptionText.postValue(getApplication().getString(R.string.transcription_starting));
        _isProgressVisible.postValue(true);

        ensureWorkInfoObserver(workId);
        bindWorkInfoObserver(workManager, workId);
    }

    public void observeExistingWork(String workIdStr) {
        if (workIdStr == null || workIdStr.isEmpty() || mCurrentWorkId != null) return;
        try {
            cleanupObserver();
            final UUID workId = UUID.fromString(workIdStr);
            if (mStartTime == 0) {
                mStartTime = System.currentTimeMillis();
            }
            WorkManager workManager = WorkManager.getInstance(getApplication());

            if (mIsTaskRunning.compareAndSet(false, true)) {
                updateTranscriptionRunning(true);
            }
            _isProgressVisible.postValue(true);

            ensureWorkInfoObserver(workId);
            bindWorkInfoObserver(workManager, workId);
        } catch (Exception e) {
            Logger.e(TAG, "Failed to parse work ID: " + workIdStr, e);
            if (mIsTaskRunning.compareAndSet(true, false)) {
                updateTranscriptionRunning(false);
            }
            _isProgressVisible.postValue(false);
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
                    if (workInfo != null) {
                        Data progress = workInfo.getProgress();
                        String progressMsg = progress.getString(TranscriptionWorker.KEY_PROGRESS);
                        String progressModel = progress.getString(TranscriptionWorker.KEY_MODEL_NAME);
                        if (progressModel != null && !progressModel.isEmpty() && mTaskStateListener != null && mTaskKey != null) {
                            mTaskStateListener.updateTaskModelName(mTaskKey, progressModel);
                        }
                        if (progressMsg != null) {
                            _transcriptionText.postValue(progressMsg);
                        }

                        if (workInfo.getState().isFinished()) {
                            _isProgressVisible.postValue(false);
                            boolean wasRunning = mIsTaskRunning.compareAndSet(true, false);
                            if (wasRunning) {
                                updateTranscriptionRunning(false);
                            }
                            long elapsedMs = mStartTime > 0 ? System.currentTimeMillis() - mStartTime : 0;
                            if (workInfo.getState() == WorkInfo.State.SUCCEEDED) {
                                String result = workInfo.getOutputData().getString(TranscriptionWorker.KEY_RESULT);
                                String actualModel = workInfo.getOutputData().getString(TranscriptionWorker.KEY_MODEL_NAME);
                                if (actualModel != null && !actualModel.isEmpty() && mTaskStateListener != null && mTaskKey != null) {
                                    mTaskStateListener.updateTaskModelName(mTaskKey, actualModel);
                                }
                                if (result == null && mTaskStateListener != null && mTaskKey != null) {
                                    TaskEntry entry = mTaskStateListener.getTaskEntry(mTaskKey);
                                    if (entry != null) {
                                        result = entry.resultText;
                                    }
                                }
                                if (result != null) {
                                    _transcriptionText.postValue(result);
                                    if (mTaskStateListener != null && mTaskKey != null && wasRunning) {
                                        mTaskStateListener.updateTaskResult(mTaskKey, TaskStatus.SUCCEEDED, result, elapsedMs);
                                    }
                                }
                            } else if (workInfo.getState() == WorkInfo.State.FAILED) {
                                String error = workInfo.getOutputData().getString(TranscriptionWorker.KEY_ERROR);
                                if (error == null) error = "Unknown error";
                                String errorText;
                                if ("OUT_OF_MEMORY".equals(error)) {
                                    errorText = getApplication().getString(R.string.error_low_memory);
                                } else if (error.startsWith(getApplication().getString(R.string.error_transcription_failed)) || error.startsWith("Error")) {
                                    errorText = error;
                                } else {
                                    errorText = getApplication().getString(R.string.error_transcription_failed) + ": " + error;
                                }
                                _transcriptionText.postValue(errorText);
                                if (mTaskStateListener != null && mTaskKey != null && wasRunning) {
                                    mTaskStateListener.updateTaskResult(mTaskKey, TaskStatus.FAILED, errorText, elapsedMs);
                                }
                            } else if (workInfo.getState() == WorkInfo.State.CANCELLED) {
                                String cancelText = getApplication().getString(R.string.transcription_cancelled);
                                _transcriptionText.postValue(cancelText);
                                if (mTaskStateListener != null && mTaskKey != null && wasRunning) {
                                    mTaskStateListener.updateTaskResult(mTaskKey, TaskStatus.CANCELLED, cancelText, elapsedMs);
                                }
                            }

                            LiveData<WorkInfo> targetLiveData = mWorkInfoLiveData;
                            cleanupObserver(targetLiveData, this);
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

    public void stopTranscription() {
        UUID workIdToCancel;
        synchronized (mObserverLock) {
            workIdToCancel = mCurrentWorkId;
        }
        cleanupObserver();

        if (workIdToCancel != null) {
            Logger.i(TAG, "Stopping transcription task: " + workIdToCancel);
            WorkManager workManager = WorkManager.getInstance(getApplication());
            workManager.cancelWorkById(workIdToCancel);
        }

        boolean wasRunning = mIsTaskRunning.compareAndSet(true, false);
        if (wasRunning) {
            updateTranscriptionRunning(false);
        }

        if (mTaskStateListener != null && mTaskKey != null && wasRunning) {
            long elapsedMs = mStartTime > 0 ? System.currentTimeMillis() - mStartTime : 0;
            String cancelText = getApplication().getString(R.string.transcription_cancelled);
            _transcriptionText.postValue(cancelText);
            mTaskStateListener.updateTaskResult(mTaskKey, TaskStatus.CANCELLED, cancelText, elapsedMs);
        }

        _isProgressVisible.postValue(false);
    }

    public void clearTranscription() {
        stopTranscription();
        _transcriptionText.setValue("");
    }

    public void dispose() {
        if (Looper.myLooper() == Looper.getMainLooper()) {
            stopTranscription();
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
