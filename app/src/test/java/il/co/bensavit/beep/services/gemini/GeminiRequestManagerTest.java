package il.co.bensavit.beep.services.gemini;

import com.google.common.util.concurrent.SettableFuture;

import org.junit.After;
import org.junit.Test;

import java.net.HttpURLConnection;
import java.net.MalformedURLException;
import java.net.URL;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class GeminiRequestManagerTest {

  @After
  public void tearDown() {
    GeminiRequestManager.INSTANCE.release();
  }

  @Test
  public void cancellation_isPreservedOnExistingRequestHandleUntilFinished() {
    String reqId = GeminiRequestManager.INSTANCE.startRequest("test-request-101");
    GeminiRequestManager.RequestHandle handle = GeminiRequestManager.INSTANCE.getOrStartRequest(reqId);
    GeminiRequestManager.INSTANCE.cancelRequest(reqId);
    assertTrue("The use case must observe request cancellation", handle.isCancelled());

    GeminiRequestManager.INSTANCE.finishRequest(handle);
    GeminiRequestManager.INSTANCE.startRequest(reqId);
    assertFalse("A new lifecycle after finish should start active", GeminiRequestManager.INSTANCE.isCancelled(reqId));
  }

  @Test
  public void finishRequest_reportsCancellationWhenCancellationWins() throws Exception {
    GeminiRequestManager.RequestHandle handle = GeminiRequestManager.INSTANCE.getOrStartRequest("test-request-104");
    ExecutorService executor = Executors.newFixedThreadPool(2);
    CountDownLatch cancellationComplete = new CountDownLatch(1);
    try {
      Future<Boolean> completion = executor.submit(() -> {
        assertTrue(cancellationComplete.await(5, TimeUnit.SECONDS));
        return GeminiRequestManager.INSTANCE.finishRequest(handle);
      });
      Future<?> cancellation = executor.submit(() -> {
        GeminiRequestManager.INSTANCE.cancelRequest(handle);
        cancellationComplete.countDown();
      });

      assertTrue(completion.get(5, TimeUnit.SECONDS));
      cancellation.get(5, TimeUnit.SECONDS);
    } finally {
      executor.shutdownNow();
    }
  }

  @Test
  public void finishRequest_winsOverLaterCancellation() throws Exception {
    GeminiRequestManager.RequestHandle handle = GeminiRequestManager.INSTANCE.getOrStartRequest("test-request-105");
    ExecutorService executor = Executors.newFixedThreadPool(2);
    CountDownLatch completionComplete = new CountDownLatch(1);
    AtomicInteger cancellationCount = new AtomicInteger();
    GeminiRequestManager.INSTANCE.addCancellationCallback(handle, cancellationCount::incrementAndGet);
    try {
      Future<Boolean> completion = executor.submit(() -> {
        boolean wasCancelled = GeminiRequestManager.INSTANCE.finishRequest(handle);
        completionComplete.countDown();
        return wasCancelled;
      });
      Future<?> cancellation = executor.submit(() -> {
        assertTrue(completionComplete.await(5, TimeUnit.SECONDS));
        GeminiRequestManager.INSTANCE.cancelRequest(handle);
        return null;
      });

      assertFalse(completion.get(5, TimeUnit.SECONDS));
      cancellation.get(5, TimeUnit.SECONDS);
      assertEquals("Completion should prevent later cancellation callbacks", 0, cancellationCount.get());
    } finally {
      executor.shutdownNow();
    }
  }

  @Test
  public void cancelRequest_disconnectsTrackedConnectionAndNotifiesOnce() throws Exception {
    String reqId = GeminiRequestManager.INSTANCE.startRequest("test-request-102");
    TestConnection connection = new TestConnection();
    AtomicInteger cancellationCount = new AtomicInteger();
    GeminiRequestManager.INSTANCE.addCancellationCallback(reqId, cancellationCount::incrementAndGet);

    assertTrue(GeminiRequestManager.INSTANCE.trackConnection(reqId, connection));
    GeminiRequestManager.INSTANCE.cancelRequest(reqId);
    GeminiRequestManager.INSTANCE.cancelRequest(reqId);

    assertTrue(connection.disconnected);
    assertEquals("Cancellation callback should run once", 1, cancellationCount.get());
    assertFalse("Cancelled requests should not count as busy", GeminiRequestManager.INSTANCE.isBusy());
  }

  @Test
  public void cancelRequest_cancelsTrackedFutureAndExecutorTask() {
    String reqId = GeminiRequestManager.INSTANCE.startRequest("test-request-103");
    SettableFuture<String> future = SettableFuture.create();
    TestFuture task = new TestFuture();
    GeminiRequestManager.INSTANCE.trackFuture(reqId, future);
    GeminiRequestManager.INSTANCE.trackTask(reqId, task);

    GeminiRequestManager.INSTANCE.cancelRequest(reqId);

    assertTrue(future.isCancelled());
    assertTrue(task.isCancelled());
  }

  @Test
  public void cancelRequest_removesRequestHandleFromMapPreventingMemoryLeak() {
    String reqId = GeminiRequestManager.INSTANCE.startRequest("test-request-leak-check");
    assertTrue(GeminiRequestManager.INSTANCE.isBusy());

    GeminiRequestManager.INSTANCE.cancelRequest(reqId);

    assertFalse("Cancelled request handle must be removed from map so manager is no longer busy", GeminiRequestManager.INSTANCE.isBusy());
  }

  private static final class TestConnection extends HttpURLConnection {
    private boolean disconnected;

    TestConnection() throws MalformedURLException {
      super(new URL("http://localhost"));
    }

    @Override
    public void disconnect() {
      disconnected = true;
    }

    @Override
    public boolean usingProxy() {
      return false;
    }

    @Override
    public void connect() {
    }
  }

  private static final class TestFuture implements Future<Object> {
    private boolean cancelled;

    @Override
    public boolean cancel(boolean mayInterruptIfRunning) {
      cancelled = true;
      return true;
    }

    @Override
    public boolean isCancelled() {
      return cancelled;
    }

    @Override
    public boolean isDone() {
      return cancelled;
    }

    @Override
    public Object get() {
      return null;
    }

    @Override
    public Object get(long timeout, java.util.concurrent.TimeUnit unit) {
      return null;
    }
  }
}
