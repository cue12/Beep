package il.co.bensavit.beep.services.gemini;

import org.junit.After;
import org.junit.Test;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class GeminiRequestManagerTest {

  @After
  public void tearDown() {
    GeminiRequestManager.INSTANCE.release();
  }

  @Test
  public void startRequest_afterCancellation_clearsCancelledState() {
    String reqId = "test-request-101";

    // Start and cancel request
    GeminiRequestManager.INSTANCE.startRequest(reqId);
    GeminiRequestManager.INSTANCE.cancelRequest(reqId);
    assertTrue("Request should be marked as cancelled", GeminiRequestManager.INSTANCE.isCancelled(reqId));

    // Restart/retry request with same ID
    String restartedId = GeminiRequestManager.INSTANCE.startRequest(reqId);
    assertFalse("Restarting request should clear cancelled status", GeminiRequestManager.INSTANCE.isCancelled(restartedId));
  }
}
