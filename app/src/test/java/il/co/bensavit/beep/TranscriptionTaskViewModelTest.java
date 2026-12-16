package il.co.bensavit.beep;

import android.app.Application;

import androidx.annotation.NonNull;
import androidx.arch.core.executor.ArchTaskExecutor;
import androidx.arch.core.executor.TaskExecutor;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class TranscriptionTaskViewModelTest {

    @Before
    public void setUp() {
        TranscriptionTaskViewModel.setActiveTaskCount(0);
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
        TranscriptionTaskViewModel.setActiveTaskCount(0);
        ArchTaskExecutor.getInstance().setDelegate(null);
    }

    @Test
    public void testUpdateTranscriptionRunning_incrementsAndDecrementsCorrectly() {
        assertFalse("Initial running state should be false", TranscriptionTaskViewModel.isAnyTranscriptionRunning());

        TranscriptionTaskViewModel.updateTranscriptionRunning(true);
        assertTrue("Running state should be true when count > 0", TranscriptionTaskViewModel.isAnyTranscriptionRunning());
        assertEquals("Active task count should be 1", 1, TranscriptionTaskViewModel.getActiveTaskCount());

        TranscriptionTaskViewModel.updateTranscriptionRunning(false);
        assertFalse("Running state should be false when count is 0", TranscriptionTaskViewModel.isAnyTranscriptionRunning());
        assertEquals("Active task count should be 0", 0, TranscriptionTaskViewModel.getActiveTaskCount());
    }

    @Test
    public void testInitTask_acceptsTaskKey() {
        TranscriptionTaskViewModel viewModel = new TranscriptionTaskViewModel(new Application());
        String taskKey = "task_test_key_123";

        viewModel.initTask(taskKey, null);
    }
}
