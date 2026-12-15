package il.co.bensavit.beep;

import androidx.annotation.NonNull;
import androidx.arch.core.executor.ArchTaskExecutor;
import androidx.arch.core.executor.TaskExecutor;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.io.File;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class PendingSharedModelTaskEventTest {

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
    public void pendingSharedModelTaskEvent_startsUnhandledAndMarksHandled() {
        File file = new File("sample.wav");
        MainViewModel.PendingSharedModelTaskEvent event =
                new MainViewModel.PendingSharedModelTaskEvent("task_123", file);

        assertEquals("task_123", event.taskKey);
        assertEquals(file, event.file);
        assertFalse("Event should initially be unhandled", event.isHandled());

        event.markHandled();
        assertTrue("Event should be marked handled after consumption", event.isHandled());
    }

    @Test
    public void pendingSharedModelTaskEvent_markHandledIsIdempotent() {
        File file = new File("audio.mp3");
        MainViewModel.PendingSharedModelTaskEvent event =
                new MainViewModel.PendingSharedModelTaskEvent("task_456", file);

        assertFalse(event.isHandled());
        event.markHandled();
        assertTrue("Event should be handled after first markHandled call", event.isHandled());
        event.markHandled();
        assertTrue("Event should remain handled after subsequent markHandled calls", event.isHandled());
    }
}
