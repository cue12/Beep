package il.co.bensavit.beep;

import androidx.annotation.NonNull;
import androidx.arch.core.executor.ArchTaskExecutor;
import androidx.arch.core.executor.TaskExecutor;
import androidx.work.OneTimeWorkRequest;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.io.File;

import il.co.bensavit.beep.services.TranscriptionWorker;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;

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
    public void testCreateWorkRequest_createsValidRequestData() {
        File file = new File("/storage/test.wav");
        OneTimeWorkRequest request = TranscriptionTaskViewModel.createWorkRequest(file, "en", false, "task_123");
        assertNotNull(request);
        assertEquals(file.getAbsolutePath(), request.getWorkSpec().input.getString(TranscriptionWorker.KEY_FILE_PATH));
        assertEquals("en", request.getWorkSpec().input.getString(TranscriptionWorker.KEY_LANGUAGE));
        assertEquals("task_123", request.getWorkSpec().input.getString(TranscriptionWorker.KEY_TASK_KEY));
    }
}
