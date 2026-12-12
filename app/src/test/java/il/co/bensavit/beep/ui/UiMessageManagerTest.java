package il.co.bensavit.beep.ui;

import androidx.annotation.NonNull;
import androidx.arch.core.executor.ArchTaskExecutor;
import androidx.arch.core.executor.TaskExecutor;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.util.concurrent.atomic.AtomicBoolean;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

public class UiMessageManagerTest {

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
    public void showUserMessage_updatesUserMessageLiveData() {
        UiMessageManager manager = new UiMessageManager();
        assertNull(manager.userMessage.getValue());

        manager.showUserMessage("Test Message");
        assertNotNull(manager.userMessage.getValue());
        assertEquals("Test Message", manager.userMessage.getValue().message);
        assertNull(manager.userMessage.getValue().actionLabel);
    }

    @Test
    public void showUserMessageWithAction_updatesUserMessageLiveDataAndAction() {
        UiMessageManager manager = new UiMessageManager();
        AtomicBoolean actionRan = new AtomicBoolean(false);

        manager.showUserMessage("Error", "Retry", () -> actionRan.set(true));
        UiMessageManager.UserMessage msg = manager.userMessage.getValue();
        assertNotNull(msg);
        assertEquals("Error", msg.message);
        assertEquals("Retry", msg.actionLabel);
        assertNotNull(msg.actionRunnable);

        msg.actionRunnable.run();
        assertTrue(actionRan.get());
    }

    @Test
    public void clearUserMessage_resetsUserMessageToNull() {
        UiMessageManager manager = new UiMessageManager();
        manager.showUserMessage("Test");
        assertNotNull(manager.userMessage.getValue());

        manager.clearUserMessage();
        assertNull(manager.userMessage.getValue());
    }

    @Test
    public void requestShowLogWindowAndOnLogWindowShown_toggleShowLogWindowLiveData() {
        UiMessageManager manager = new UiMessageManager();
        assertEquals(Boolean.FALSE, manager.showLogWindow.getValue());

        manager.requestShowLogWindow();
        assertEquals(Boolean.TRUE, manager.showLogWindow.getValue());

        manager.onLogWindowShown();
        assertEquals(Boolean.FALSE, manager.showLogWindow.getValue());
    }
}
