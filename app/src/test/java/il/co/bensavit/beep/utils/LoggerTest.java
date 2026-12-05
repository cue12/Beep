package il.co.bensavit.beep.utils;

import org.junit.Before;
import org.junit.Test;

import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

public class LoggerTest {

    @Before
    public void setUp() {
        Logger.clear();
    }

    @Test
    public void logBuffer_truncatesOldLogsWhenMaxCapacityExceeded() {
        StringBuilder largeMsgBuilder = new StringBuilder();
        for (int i = 0; i < 500; i++) {
            largeMsgBuilder.append("This is log line number ").append(i).append(" with verbose text output.\n");
        }
        String largeMsg = largeMsgBuilder.toString();

        for (int i = 0; i < 10; i++) {
            Logger.i("TestTag", largeMsg);
        }

        String logs = Logger.getLogs();
        assertTrue("Log buffer length should not exceed max capacity limit", logs.length() <= 100_000);
    }

    @Test
    public void addListenerAndRemoveListener_receivesAndStopsLogs() {
        StringBuilder received = new StringBuilder();
        Logger.LogListener listener = received::append;
        Logger.addListener(listener);

        Logger.i("TestTag", "First message");
        assertTrue(received.toString().contains("First message"));

        Logger.removeListener(listener);
        int lengthBefore = received.length();
        Logger.i("TestTag", "Second message");
        assertEquals(lengthBefore, received.length());
    }

    @Test
    public void clear_clearsLogBuffer() {
        Logger.i("TestTag", "Sample message");
        assertTrue(Logger.getLogs().contains("Sample message"));

        Logger.clear();
        assertEquals("", Logger.getLogs());
    }

    @Test
    public void listenerThrowingException_doesNotDuplicateInvocationOrCrash() {
        AtomicInteger invokeCount = new AtomicInteger(0);
        Logger.LogListener throwingListener = msg -> {
            invokeCount.incrementAndGet();
            throw new RuntimeException("Simulated listener exception");
        };

        Logger.addListener(throwingListener);
        try {
            Logger.i("TestTag", "Message for throwing listener");
        } finally {
            Logger.removeListener(throwingListener);
        }

        assertEquals("Throwing listener should be invoked exactly once", 1, invokeCount.get());
    }
}
