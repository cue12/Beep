package il.co.bensavit.beep.single;

import com.whispercpp.java.whisper.WhisperContext;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class LocalWhisperTest {

    private LocalWhisper localWhisper;

    @Before
    public void setUp() {
        localWhisper = LocalWhisper.INSTANCE;
        while (localWhisper.getActiveTaskCount() > 0) {
            localWhisper.notifyTaskFinished();
        }
        localWhisper.release();
        localWhisper.setIdleTimeoutMs(LocalWhisper.DEFAULT_IDLE_TIMEOUT_MS);
        localWhisper.setModelPath("models/ggml-base.bin");
    }

    @After
    public void tearDown() {
        while (localWhisper.getActiveTaskCount() > 0) {
            localWhisper.notifyTaskFinished();
        }
        localWhisper.release();
        localWhisper.setIdleTimeoutMs(LocalWhisper.DEFAULT_IDLE_TIMEOUT_MS);
        localWhisper.setModelPath("models/ggml-base.bin");
    }

    @Test
    public void defaultIdleTimeout_isThreeMinutes() {
        assertEquals(180_000L, localWhisper.getIdleTimeoutMs());
    }

    @Test
    public void setIdleTimeoutMs_updatesTimeoutValue() {
        localWhisper.setIdleTimeoutMs(60_000L);
        assertEquals(60_000L, localWhisper.getIdleTimeoutMs());
    }

    @Test
    public void notifyTaskStartedAndFinished_managesActiveTaskCount() {
        assertEquals(0, localWhisper.getActiveTaskCount());

        localWhisper.notifyTaskStarted();
        assertEquals(1, localWhisper.getActiveTaskCount());

        localWhisper.notifyTaskStarted();
        assertEquals(2, localWhisper.getActiveTaskCount());

        localWhisper.notifyTaskFinished();
        assertEquals(1, localWhisper.getActiveTaskCount());

        localWhisper.notifyTaskFinished();
        assertEquals(0, localWhisper.getActiveTaskCount());
    }

    @Test
    public void scheduleIdleUnload_zeroDelay_executesImmediateRelease() {
        localWhisper.setWhisperContextForTesting(WhisperContext.createForTesting(1L));
        assertTrue(localWhisper.isInitialized());

        localWhisper.scheduleIdleUnload(0L);

        assertFalse(localWhisper.isInitialized());
        assertEquals(0, localWhisper.getActiveTaskCount());
    }

    @Test
    public void release_whenNoActiveTasks_unloadsContext() {
        localWhisper.setWhisperContextForTesting(WhisperContext.createForTesting(1L));
        assertTrue(localWhisper.isInitialized());

        localWhisper.release();

        assertFalse(localWhisper.isInitialized());
        assertEquals(0, localWhisper.getActiveTaskCount());
    }

    @Test
    public void release_whenTaskActive_guardsAgainstRelease() {
        localWhisper.setWhisperContextForTesting(WhisperContext.createForTesting(1L));
        localWhisper.notifyTaskStarted();

        localWhisper.release();

        assertTrue(localWhisper.isInitialized());
        assertEquals(1, localWhisper.getActiveTaskCount());
    }

    @Test
    public void setModelPath_whenTaskActive_guardsAgainstModelSwitch() {
        localWhisper.setWhisperContextForTesting(WhisperContext.createForTesting(1L));
        localWhisper.notifyTaskStarted();

        localWhisper.setModelPath("models/ggml-small.bin");

        assertTrue(localWhisper.isInitialized());
        assertEquals("ggml-base.bin", localWhisper.getCurrentModelName());
    }
}
