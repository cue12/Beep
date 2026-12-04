package il.co.bensavit.beep.services.gemini;

import org.junit.Test;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import il.co.bensavit.beep.services.TranscriptionCallback;

import static org.junit.Assert.assertTrue;

public class GeminiApiClientTest {

  @Test
  public void checkModelAvailability_nullCallback_doesNotThrowNpe() {
    // Null callback with null modelId
    GeminiApiClient.INSTANCE.checkModelAvailability(null, "valid_key", null);

    // Null callback with null/empty apiKey
    GeminiApiClient.INSTANCE.checkModelAvailability("gemini-1.5-flash", null, null);
    GeminiApiClient.INSTANCE.checkModelAvailability("gemini-1.5-flash", "   ", null);

    // Null callback with "auto" modelId
    GeminiApiClient.INSTANCE.checkModelAvailability("auto", "valid_key", null);

    // Null callback with valid parameters
    GeminiApiClient.INSTANCE.checkModelAvailability("gemini-1.5-flash", "valid_key", null);
  }

  @Test
  public void checkModelAvailability_autoModel_invokesOnSuccess() throws Exception {
    CountDownLatch latch = new CountDownLatch(1);
    boolean[] successCalled = new boolean[1];
    GeminiApiClient.INSTANCE.checkModelAvailability("auto", "valid_key", new TranscriptionCallback() {
      @Override
      public void onSuccess(String result) {
        successCalled[0] = true;
        latch.countDown();
      }

      @Override
      public void onError(String error) {}
    });
    assertTrue("Auto model callback should complete", latch.await(2, TimeUnit.SECONDS));
    assertTrue("Auto model should immediately trigger onSuccess", successCalled[0]);
  }
}
