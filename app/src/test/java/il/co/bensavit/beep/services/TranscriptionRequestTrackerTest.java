package il.co.bensavit.beep.services;

import org.junit.Before;
import org.junit.Test;

import java.util.concurrent.atomic.AtomicBoolean;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

public class TranscriptionRequestTrackerTest {

  private TranscriptionRequestTracker tracker;

  @Before
  public void setUp() {
    GeminiService.INSTANCE.release();
    tracker = new TranscriptionRequestTracker();
  }

  @Test
  public void startRequest_nullId_generatesUniqueId() {
    String id = tracker.startRequest(null);
    assertNotNull(id);
    assertFalse(id.isEmpty());
  }

  @Test
  public void startRequest_emptyOrBlankId_generatesUniqueId() {
    String id1 = tracker.startRequest("");
    assertNotNull(id1);
    assertFalse(id1.trim().isEmpty());

    String id2 = tracker.startRequest("   ");
    assertNotNull(id2);
    assertFalse(id2.trim().isEmpty());
  }

  @Test
  public void cancelRequest_marksSpecificIdAsCancelled() {
    String reqId = tracker.startRequest("req-123");
    assertFalse(tracker.isCancelled(reqId));

    tracker.cancelRequest(reqId);
    assertTrue(tracker.isCancelled(reqId));
  }

  @Test
  public void stopCurrentTranscription_cancelsAllActiveRequests() {
    String reqId1 = tracker.startRequest("req-1");
    String reqId2 = tracker.startRequest("req-2");

    tracker.stopCurrentTranscription();

    assertTrue(tracker.isCancelled(reqId1));
    assertTrue(tracker.isCancelled(reqId2));
  }

  @Test
  public void startRequest_duplicateId_doesNotDoubleIncrementCounter() {
    String reqId = tracker.startRequest("req-dup");
    tracker.startRequest("req-dup");

    tracker.finishRequest(reqId);
    assertFalse(tracker.isBusy());
  }

  @Test
  public void finishRequest_unregisteredOrNullId_doesNotCorruptIsBusy() {
    String reqId = tracker.startRequest("active-req");
    assertTrue(tracker.isBusy());

    tracker.finishRequest(null);
    assertTrue(tracker.isBusy());

    tracker.finishRequest("unknown-req");
    assertTrue(tracker.isBusy());

    tracker.finishRequest(reqId);
    assertFalse(tracker.isBusy());
  }

  @Test
  public void startRequest_afterStop_doesNotUncancelPreviouslyCancelledRequests() {
    String reqId1 = tracker.startRequest("req-1");
    tracker.stopCurrentTranscription();

    assertTrue(tracker.isCancelled(reqId1));

    String reqId2 = tracker.startRequest("req-2");
    assertTrue(tracker.isCancelled(reqId1));
    assertFalse(tracker.isCancelled(reqId2));
  }

  @Test
  public void wrapCallback_tracksSuccessCompletion() {
    String reqId = tracker.startRequest("req-test");
    AtomicBoolean successCalled = new AtomicBoolean(false);

    TranscriptionCallback callback = new TranscriptionCallback() {
      @Override
      public void onProgress(String message) {}

      @Override
      public void onSuccess(String result) {
        successCalled.set(true);
      }

      @Override
      public void onError(String error) {}
    };

    TranscriptionCallback wrapped = tracker.wrapCallback(callback, reqId);
    wrapped.onSuccess("Finished text");

    assertTrue(successCalled.get());
  }

  @Test
  public void wrapCallback_ignoresProgressAfterCompletion() {
    String reqId = tracker.startRequest("req-progress-test");
    AtomicBoolean progressCalledAfterSuccess = new AtomicBoolean(false);

    TranscriptionCallback callback = new TranscriptionCallback() {
      private boolean succeeded = false;

      @Override
      public void onProgress(String message) {
        if (succeeded) {
          progressCalledAfterSuccess.set(true);
        }
      }

      @Override
      public void onSuccess(String result) {
        succeeded = true;
      }

      @Override
      public void onError(String error) {}
    };

    TranscriptionCallback wrapped = tracker.wrapCallback(callback, reqId);
    wrapped.onSuccess("Finished");
    wrapped.onProgress("50%");

    assertFalse(progressCalledAfterSuccess.get());
  }

  @Test
  public void wrapCallback_ignoresProgressAndLogAfterCancellation() {
    String reqId = tracker.startRequest("req-cancel-progress");
    AtomicBoolean progressCalled = new AtomicBoolean(false);
    AtomicBoolean logCalled = new AtomicBoolean(false);

    TranscriptionCallback callback = new TranscriptionCallback() {
      @Override
      public void onProgress(String message) {
        progressCalled.set(true);
      }

      @Override
      public void onLog(String message) {
        logCalled.set(true);
      }
    };

    TranscriptionCallback wrapped = tracker.wrapCallback(callback, reqId);
    tracker.cancelRequest(reqId);
    wrapped.onProgress("50%");
    wrapped.onLog("Late diagnostic");

    assertFalse(progressCalled.get());
    assertFalse(logCalled.get());
  }

  @Test
  public void release_preservesCancellationState() {
    String reqId = tracker.startRequest("req-release");
    tracker.release();

    assertTrue(tracker.isCancelled(reqId));
    assertTrue(GeminiService.INSTANCE.isCancelled(reqId));
    assertFalse(tracker.isBusy());
  }

  @Test
  public void finishRequest_removesFromCancelledRequestIdsEvenIfNotActive() {
    String reqId = "req-cancelled-only";
    tracker.cancelRequest(reqId);
    assertTrue(tracker.isCancelled(reqId));

    tracker.finishRequest(reqId);
    assertFalse(tracker.isCancelled(reqId));
  }

  @Test
  public void startRequest_clearsPreviouslyCancelledState() {
    String reqId = "req-cancelled-first";
    tracker.cancelRequest(reqId);
    assertTrue(tracker.isCancelled(reqId));

    tracker.startRequest(reqId);
    assertFalse(tracker.isCancelled(reqId));
  }

  @Test
  public void startRequest_afterRelease_resetsReleasedStateAndAllowsNewRequests() {
    String oldReqId = tracker.startRequest("req-old");
    tracker.release();
    assertTrue(tracker.isCancelled(oldReqId));
    assertTrue(GeminiService.INSTANCE.isCancelled(oldReqId));

    String newReqId = tracker.startRequest("req-new");
    assertFalse(tracker.isCancelled(newReqId));
    assertTrue(tracker.isCancelled(oldReqId));
    assertTrue(GeminiService.INSTANCE.isCancelled(oldReqId));
  }
}
