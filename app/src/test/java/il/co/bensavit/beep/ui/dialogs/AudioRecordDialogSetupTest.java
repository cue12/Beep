package il.co.bensavit.beep.ui.dialogs;

import org.junit.Test;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class AudioRecordDialogSetupTest {

    @Test
    public void engineSetupRequest_waitsForReadyEngineAndCompletesOnlyOnce() {
        AudioRecordDialogFragment.EngineSetupRequest request =
                new AudioRecordDialogFragment.EngineSetupRequest();
        request.begin();

        assertFalse(request.complete(false));
        assertTrue(request.complete(true));
        assertFalse(request.complete(true));
    }

    @Test
    public void engineSetupRequest_cancellationPreventsLaterCompletion() {
        AudioRecordDialogFragment.EngineSetupRequest request =
                new AudioRecordDialogFragment.EngineSetupRequest();
        request.begin();
        request.cancel();

        assertFalse(request.complete(true));
    }
}
