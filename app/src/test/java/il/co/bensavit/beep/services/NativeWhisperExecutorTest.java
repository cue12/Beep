package il.co.bensavit.beep.services;

import android.content.Context;
import android.content.ContextWrapper;
import android.os.Handler;

import org.junit.Before;
import org.junit.Test;

import java.io.File;
import java.io.IOException;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;

import il.co.bensavit.beep.audio.AudioPreparer;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

public class NativeWhisperExecutorTest {

  private NativeWhisperExecutor executor;

  @Before
  public void setUp() {
    // Pass synchronous Consumer<Runnable> to execute posted tasks immediately on the test thread
    executor = new NativeWhisperExecutor(new AudioPreparer(), Runnable::run);
  }

  @Test
  public void executeTranscription_nullContext_invokesOnErrorImmediately() throws InterruptedException {
    CountDownLatch latch = new CountDownLatch(1);
    AtomicReference<String> errorRef = new AtomicReference<>();

    TranscriptionCallback callback = new TranscriptionCallback() {
      @Override
      public void onProgress(String message) {}

      @Override
      public void onSuccess(String result) {}

      @Override
      public void onError(String error) {
        errorRef.set(error);
        latch.countDown();
      }
    };

    File dummyFile = new File("non_existent_file.wav");
    executor.executeTranscription(dummyFile, "en", true, callback, null, "req-1", new TranscriptionRequestTracker());

    boolean completed = latch.await(2, TimeUnit.SECONDS);
    assertTrue("Callback should be invoked for null context", completed);
    assertEquals("Context is required for model initialization", errorRef.get());
  }

  @Test
  public void executeTranscription_nullCallbackAndNullRequestTracker_doesNotThrowNpe() {
    File dummyFile = new File("non_existent_file.wav");
    executor.executeTranscription(dummyFile, "en", true, null, null, "req-2", null);
  }

  @Test
  public void constructor_nullPosterConsumer_initializesMainHandlerAndCleansUpOnRelease() {
    NativeWhisperExecutor nullPosterExecutor = new NativeWhisperExecutor(new AudioPreparer(), (Consumer<Runnable>) null);
    assertNotNull("Executor instance should be created when Consumer<Runnable> poster is null", nullPosterExecutor);
    nullPosterExecutor.release();
  }

  @Test
  public void constructor_nullHandler_initializesMainHandlerAndCleansUpOnRelease() {
    NativeWhisperExecutor handlerExecutor = new NativeWhisperExecutor(new AudioPreparer(), (Handler) null);
    assertNotNull("Executor instance should be created when Handler is null", handlerExecutor);
    handlerExecutor.release();
  }

  @Test
  public void executeTranscription_customPoster_deliversErrorCallback() {
    AtomicReference<Runnable> postedRunnable = new AtomicReference<>();
    NativeWhisperExecutor customPosterExecutor = new NativeWhisperExecutor(new AudioPreparer(), postedRunnable::set);

    AtomicReference<String> errorRef = new AtomicReference<>();
    TranscriptionCallback callback = new TranscriptionCallback() {
      @Override
      public void onProgress(String message) {}

      @Override
      public void onSuccess(String result) {}

      @Override
      public void onError(String error) {
        errorRef.set(error);
      }
    };

    File dummyFile = new File("non_existent_file.wav");
    customPosterExecutor.executeTranscription(dummyFile, "en", true, callback, null, "req-custom-poster", new TranscriptionRequestTracker());

    assertNotNull("Callback task should be posted to mainPoster", postedRunnable.get());
    postedRunnable.get().run();
    assertEquals("Context is required for model initialization", errorRef.get());
  }

  @Test
  public void executeTranscription_nullPosterConsumer_safelyHandlesExecution() {
    NativeWhisperExecutor nullPosterExecutor = new NativeWhisperExecutor(new AudioPreparer(), (Consumer<Runnable>) null);
    File dummyFile = new File("non_existent_file.wav");
    nullPosterExecutor.executeTranscription(dummyFile, "en", true, null, null, "req-null-poster", new TranscriptionRequestTracker());
    nullPosterExecutor.release();
  }

  @Test
  public void executeTranscription_nullHandler_safelyHandlesExecution() {
    NativeWhisperExecutor nullHandlerExecutor = new NativeWhisperExecutor(new AudioPreparer(), (Handler) null);
    File dummyFile = new File("non_existent_file.wav");
    nullHandlerExecutor.executeTranscription(dummyFile, "en", true, null, null, "req-null-handler", new TranscriptionRequestTracker());
    nullHandlerExecutor.release();
  }

  @Test
  public void executeTranscription_afterRelease_suppressesCallbacks() {
    AtomicReference<Runnable> postedRunnable = new AtomicReference<>();
    NativeWhisperExecutor releasedExecutor = new NativeWhisperExecutor(new AudioPreparer(), postedRunnable::set);

    AtomicReference<String> errorRef = new AtomicReference<>();
    TranscriptionCallback callback = new TranscriptionCallback() {
      @Override
      public void onError(String error) {
        errorRef.set(error);
      }
    };

    File dummyFile = new File("non_existent_file.wav");
    releasedExecutor.executeTranscription(dummyFile, "en", true, callback, null, "req-released", new TranscriptionRequestTracker());
    assertNotNull("Callback task should have been posted", postedRunnable.get());

    releasedExecutor.release();
    postedRunnable.get().run();
    assertNull("Callback should not be executed after release", errorRef.get());
  }

  @Test
  public void executeTranscription_invokedAfterRelease_returnsImmediatelyWithoutPosting() {
    AtomicReference<Runnable> postedRunnable = new AtomicReference<>();
    NativeWhisperExecutor releasedExecutor = new NativeWhisperExecutor(new AudioPreparer(), postedRunnable::set);
    releasedExecutor.release();

    File dummyFile = new File("non_existent_file.wav");
    releasedExecutor.executeTranscription(dummyFile, "en", true, null, null, "req-post-release", new TranscriptionRequestTracker());
    assertNull("No task should be posted when invoked on a released executor", postedRunnable.get());
  }

  @Test
  public void executeTranscription_audioPreparerFailsWhenReleased_suppressesCallbacks() {
    AtomicReference<Runnable> postedRunnable = new AtomicReference<>();
    AtomicReference<NativeWhisperExecutor> executorRef = new AtomicReference<>();

    AudioPreparer releasingAudioPreparer = new AudioPreparer() {
      @Override
      public PreparedAudio prepareAudio(File file, Context context) throws IOException {
        if (executorRef.get() != null) {
          executorRef.get().release();
        }
        throw new IOException("Audio decoding failed");
      }
    };

    NativeWhisperExecutor testExecutor = new NativeWhisperExecutor(releasingAudioPreparer, postedRunnable::set);
    executorRef.set(testExecutor);

    File dummyFile = new File("non_existent_file.wav");
    testExecutor.executeTranscription(dummyFile, "en", true, new TranscriptionCallback() {}, new ContextWrapper(null), "req-audio-prep-fail", new TranscriptionRequestTracker());

    assertNull("No callback task should be posted when released during audio prep exception", postedRunnable.get());
  }

  @Test
  public void executeTranscription_unhandledExceptionWhenReleased_suppressesCallbacks() {
    AtomicReference<Runnable> postedRunnable = new AtomicReference<>();
    AtomicReference<NativeWhisperExecutor> executorRef = new AtomicReference<>();

    AudioPreparer throwingAudioPreparer = new AudioPreparer() {
      @Override
      public PreparedAudio prepareAudio(File file, Context context) {
        if (executorRef.get() != null) {
          executorRef.get().release();
        }
        throw new Error("Unexpected unhandled error");
      }
    };

    NativeWhisperExecutor testExecutor = new NativeWhisperExecutor(throwingAudioPreparer, postedRunnable::set);
    executorRef.set(testExecutor);

    File dummyFile = new File("non_existent_file.wav");
    testExecutor.executeTranscription(dummyFile, "en", true, new TranscriptionCallback() {}, new ContextWrapper(null), "req-unhandled-fail", new TranscriptionRequestTracker());

    assertNull("No callback task should be posted when released during unhandled exception", postedRunnable.get());
  }

  @Test
  public void prepareForNewTask_reArmsExecutorAfterRelease() {
    AtomicReference<String> errorRef = new AtomicReference<>();
    TranscriptionCallback callback = new TranscriptionCallback() {
      @Override
      public void onError(String error) {
        errorRef.set(error);
      }
    };

    executor.release();
    executor.prepareForNewTask();

    File dummyFile = new File("non_existent_file.wav");
    executor.executeTranscription(dummyFile, "en", true, callback, null, "req-rearm", new TranscriptionRequestTracker());

    assertEquals("Context is required for model initialization", errorRef.get());
  }

  @Test
  public void executeTranscription_sequentialExecutions_succeedsConsistently() {
    for (int i = 1; i <= 3; i++) {
      AtomicReference<String> errorRef = new AtomicReference<>();
      TranscriptionCallback callback = new TranscriptionCallback() {
        @Override
        public void onError(String error) {
          errorRef.set(error);
        }
      };
      File dummyFile = new File("non_existent_file_" + i + ".wav");
      executor.executeTranscription(dummyFile, "en", true, callback, null, "req-seq-" + i, new TranscriptionRequestTracker());
      assertEquals("Context is required for model initialization", errorRef.get());
    }
  }
}
