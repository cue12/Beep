package il.co.bensavit.beep;

import android.app.Application;

import androidx.annotation.NonNull;
import androidx.arch.core.executor.ArchTaskExecutor;
import androidx.arch.core.executor.TaskExecutor;
import androidx.lifecycle.LiveData;
import androidx.lifecycle.MutableLiveData;
import androidx.lifecycle.Observer;
import androidx.work.WorkInfo;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.UUID;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;

public class TranscriptionTaskViewModelTest {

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
    public void cleanupObserver_nullTargetLiveData_doesNotResetNewTaskObserverState() throws Exception {
        TranscriptionTaskViewModel viewModel = new TranscriptionTaskViewModel(new Application());

        Field currentWorkIdField = TranscriptionTaskViewModel.class.getDeclaredField("mCurrentWorkId");
        currentWorkIdField.setAccessible(true);

        Field workInfoObserverField = TranscriptionTaskViewModel.class.getDeclaredField("mWorkInfoObserver");
        workInfoObserverField.setAccessible(true);

        Field workInfoLiveDataField = TranscriptionTaskViewModel.class.getDeclaredField("mWorkInfoLiveData");
        workInfoLiveDataField.setAccessible(true);

        UUID testWorkId = UUID.randomUUID();
        Observer<WorkInfo> testObserver = workInfo -> {};

        currentWorkIdField.set(viewModel, testWorkId);
        workInfoObserverField.set(viewModel, testObserver);
        workInfoLiveDataField.set(viewModel, null);

        Method cleanupObserverMethod = TranscriptionTaskViewModel.class.getDeclaredMethod(
                "cleanupObserver", LiveData.class, Observer.class
        );
        cleanupObserverMethod.setAccessible(true);

        cleanupObserverMethod.invoke(viewModel, null, testObserver);

        assertEquals("mCurrentWorkId must not be cleared when targetLiveData is null", testWorkId, currentWorkIdField.get(viewModel));
        assertEquals("mWorkInfoObserver must not be cleared when targetLiveData is null", testObserver, workInfoObserverField.get(viewModel));
        assertNull("mWorkInfoLiveData remains null", workInfoLiveDataField.get(viewModel));
    }

    @Test
    public void cleanupObserver_matchingTargetLiveData_resetsTaskObserverState() throws Exception {
        TranscriptionTaskViewModel viewModel = new TranscriptionTaskViewModel(new Application());

        Field currentWorkIdField = TranscriptionTaskViewModel.class.getDeclaredField("mCurrentWorkId");
        currentWorkIdField.setAccessible(true);

        Field workInfoObserverField = TranscriptionTaskViewModel.class.getDeclaredField("mWorkInfoObserver");
        workInfoObserverField.setAccessible(true);

        Field workInfoLiveDataField = TranscriptionTaskViewModel.class.getDeclaredField("mWorkInfoLiveData");
        workInfoLiveDataField.setAccessible(true);

        UUID testWorkId = UUID.randomUUID();
        Observer<WorkInfo> testObserver = workInfo -> {};
        MutableLiveData<WorkInfo> liveData = new MutableLiveData<>();

        currentWorkIdField.set(viewModel, testWorkId);
        workInfoObserverField.set(viewModel, testObserver);
        workInfoLiveDataField.set(viewModel, liveData);

        Method cleanupObserverMethod = TranscriptionTaskViewModel.class.getDeclaredMethod(
                "cleanupObserver", LiveData.class, Observer.class
        );
        cleanupObserverMethod.setAccessible(true);

        cleanupObserverMethod.invoke(viewModel, liveData, testObserver);

        assertNull("mCurrentWorkId should be cleared when targetLiveData matches", currentWorkIdField.get(viewModel));
        assertNull("mWorkInfoObserver should be cleared when targetLiveData matches", workInfoObserverField.get(viewModel));
        assertNull("mWorkInfoLiveData should be cleared when targetLiveData matches", workInfoLiveDataField.get(viewModel));
    }

    @Test
    public void cleanupObserver_mismatchedTargetLiveData_preservesTaskObserverState() throws Exception {
        TranscriptionTaskViewModel viewModel = new TranscriptionTaskViewModel(new Application());

        Field currentWorkIdField = TranscriptionTaskViewModel.class.getDeclaredField("mCurrentWorkId");
        currentWorkIdField.setAccessible(true);

        Field workInfoObserverField = TranscriptionTaskViewModel.class.getDeclaredField("mWorkInfoObserver");
        workInfoObserverField.setAccessible(true);

        Field workInfoLiveDataField = TranscriptionTaskViewModel.class.getDeclaredField("mWorkInfoLiveData");
        workInfoLiveDataField.setAccessible(true);

        UUID testWorkId = UUID.randomUUID();
        Observer<WorkInfo> testObserver = workInfo -> {};
        MutableLiveData<WorkInfo> currentLiveData = new MutableLiveData<>();
        MutableLiveData<WorkInfo> staleLiveData = new MutableLiveData<>();

        currentWorkIdField.set(viewModel, testWorkId);
        workInfoObserverField.set(viewModel, testObserver);
        workInfoLiveDataField.set(viewModel, currentLiveData);

        Method cleanupObserverMethod = TranscriptionTaskViewModel.class.getDeclaredMethod(
                "cleanupObserver", LiveData.class, Observer.class
        );
        cleanupObserverMethod.setAccessible(true);

        cleanupObserverMethod.invoke(viewModel, staleLiveData, testObserver);

        assertEquals("mCurrentWorkId must not be cleared when targetLiveData does not match", testWorkId, currentWorkIdField.get(viewModel));
        assertEquals("mWorkInfoObserver must not be cleared when targetLiveData does not match", testObserver, workInfoObserverField.get(viewModel));
        assertEquals("mWorkInfoLiveData must not be cleared when targetLiveData does not match", currentLiveData, workInfoLiveDataField.get(viewModel));
    }

    @Test
    public void cleanupObserver_matchingLiveData_mismatchedObserver_preservesTaskObserverState() throws Exception {
        TranscriptionTaskViewModel viewModel = new TranscriptionTaskViewModel(new Application());

        Field currentWorkIdField = TranscriptionTaskViewModel.class.getDeclaredField("mCurrentWorkId");
        currentWorkIdField.setAccessible(true);

        Field workInfoObserverField = TranscriptionTaskViewModel.class.getDeclaredField("mWorkInfoObserver");
        workInfoObserverField.setAccessible(true);

        Field workInfoLiveDataField = TranscriptionTaskViewModel.class.getDeclaredField("mWorkInfoLiveData");
        workInfoLiveDataField.setAccessible(true);

        UUID testWorkId = UUID.randomUUID();
        Observer<WorkInfo> currentObserver = workInfo -> {};
        Observer<WorkInfo> staleObserver = workInfo -> {};
        MutableLiveData<WorkInfo> liveData = new MutableLiveData<>();

        currentWorkIdField.set(viewModel, testWorkId);
        workInfoObserverField.set(viewModel, currentObserver);
        workInfoLiveDataField.set(viewModel, liveData);

        Method cleanupObserverMethod = TranscriptionTaskViewModel.class.getDeclaredMethod(
                "cleanupObserver", LiveData.class, Observer.class
        );
        cleanupObserverMethod.setAccessible(true);

        cleanupObserverMethod.invoke(viewModel, liveData, staleObserver);

        assertEquals("mCurrentWorkId must not be cleared when targetObserver does not match", testWorkId, currentWorkIdField.get(viewModel));
        assertEquals("mWorkInfoObserver must not be cleared when targetObserver does not match", currentObserver, workInfoObserverField.get(viewModel));
        assertEquals("mWorkInfoLiveData must not be cleared when targetObserver does not match", liveData, workInfoLiveDataField.get(viewModel));
    }

    @Test
    public void initTask_setsTaskKeyAndListener() throws Exception {
        TranscriptionTaskViewModel viewModel = new TranscriptionTaskViewModel(new Application());
        String taskKey = "task_test_key_123";
        TaskStateListener listener = new TaskStateListener() {
            @Override
            public void onTaskProgress(@NonNull String taskKey, String progressMessage, String modelName) {}

            @Override
            public void onTaskFinished(@NonNull String taskKey, @NonNull WorkInfo.State finalState, String outputResult, String outputError, String outputModelName, long fallbackElapsedMs) {}
        };

        viewModel.initTask(taskKey, listener);

        Field taskKeyField = TranscriptionTaskViewModel.class.getDeclaredField("mTaskKey");
        taskKeyField.setAccessible(true);
        assertEquals("mTaskKey should match initialized key", taskKey, taskKeyField.get(viewModel));
    }
}
