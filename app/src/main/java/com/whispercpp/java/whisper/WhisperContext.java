package com.whispercpp.java.whisper;

import android.util.Log;

import il.co.bensavit.beep.bean.WhisperSegment;
import il.co.bensavit.beep.bean.WhisperToken;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.TimeUnit;

import java.util.concurrent.TimeoutException;

/**
 * Java wrapper holding a native C memory pointer (`long ptr`) to the C++ `whisper_context`.
 * Manages native inference execution using a single-thread ExecutorService.
 *
 * <p><b>Architecture Metadata:</b></p>
 * <ul>
 *   <li><b>Threading Model:</b> Multiple Threads / Thread-Safe - Synchronizes native pointer access and executes native calls on dedicated SingleThreadExecutor</li>
 *   <li><b>Singleton / Scope:</b> Not a Singleton (Context instance managing native C memory pointer)</li>
 *   <li><b>Architectural Role:</b> Native JNI Bridge / Native C++ Memory Pointer Wrapper</li>
 *   <li><b>Statefulness:</b> Stateful (Holds native C memory pointer handle and single-thread executor)</li>
 * </ul>
 */
public class WhisperContext implements AutoCloseable {

  private static final String LOG_TAG = "LibWhisper";
  private static final Object NATIVE_LOCK = new Object();
  private volatile long ptr; // Native memory pointer (struct whisper_context *) to the C/C++ whisper context instance.
  private final ExecutorService executorService;

  private WhisperContext(long ptr) {
    this.ptr = ptr;
    this.executorService = Executors.newSingleThreadExecutor();
  }

  public interface TranscriptionProgressListener {
    void onProgress(int progress);
    default void onNewSegment(String text) {}
    default void onProgress(String text) {}
  }

  public List<WhisperSegment> transcribeDataWithTime(float[] data, String language, TranscriptionProgressListener listener) throws ExecutionException, InterruptedException {
    synchronized (this) {
      if (ptr == 0L || executorService.isShutdown()) {
        throw new IllegalStateException("WhisperContext is released or shutting down");
      }
    }
    // Relying on JNI for transcription and segment retrieval via WhisperLib
    return executorService.submit(new Callable<List<WhisperSegment>>() {
      @Override
      public List<WhisperSegment> call() throws Exception {
        long currentPtr;
        synchronized (WhisperContext.this) {
          currentPtr = ptr;
        }
        if (currentPtr == 0L) {
          throw new IllegalStateException("WhisperContext is released or shutting down");
        }
        int numThreads = WhisperCpuConfig.getPreferredThreadCount();
        Log.d(LOG_TAG, "Selecting " + numThreads + " threads");

        List<WhisperSegment> segments = new ArrayList<>();
        final StringBuilder accumulatedText = new StringBuilder();

        WhisperLib.fullTranscribe(currentPtr, numThreads, language, data, new WhisperLib.TranscriptionCallback() {
          @Override
          public void onNewSegment(String text) {
            if (listener != null) {
              accumulatedText.append(text);
              listener.onNewSegment(text);
              listener.onProgress(accumulatedText.toString());
            }
          }

          @Override
          public void onProgress(int progress) {
            Log.d(LOG_TAG, "Transcription progress: " + progress + "%");
            if (listener != null) {
              listener.onProgress(progress);
            }
          }
        });
        synchronized (WhisperContext.this) {
          if (ptr == 0L) {
            throw new IllegalStateException("Context was released during transcription");
          }
        }
        int textCount = WhisperLib.getTextSegmentCount(currentPtr);
        for (int i = 0; i < textCount; i++) {
          long start = WhisperLib.getTextSegmentT0(currentPtr, i);
          String sentence = WhisperLib.getTextSegment(currentPtr, i);
          WhisperToken[] tokenArray = null;
          try {
            tokenArray = WhisperLib.getTextSegmentTokens(currentPtr, i);
          } catch (Throwable t) {
            Log.w(LOG_TAG, "Failed to retrieve segment tokens from JNI", t);
          }
          List<WhisperToken> tokens = (tokenArray != null) ? Arrays.asList(tokenArray) : Collections.emptyList();
          long end = WhisperLib.getTextSegmentT1(currentPtr, i);
          segments.add(new WhisperSegment(start, end, sentence, tokens));
        }
        return segments;
      }
    }).get();
  }

  public List<WhisperSegment> transcribeFileWithTime(String filePath, String language, TranscriptionProgressListener listener) throws ExecutionException, InterruptedException {
    synchronized (this) {
      if (ptr == 0L || executorService.isShutdown()) {
        throw new IllegalStateException("WhisperContext is released or shutting down");
      }
    }
    return executorService.submit(new Callable<List<WhisperSegment>>() {
      @Override
      public List<WhisperSegment> call() throws Exception {
        long currentPtr;
        synchronized (WhisperContext.this) {
          currentPtr = ptr;
        }
        if (currentPtr == 0L) {
          throw new IllegalStateException("WhisperContext is released or shutting down");
        }
        int numThreads = WhisperCpuConfig.getPreferredThreadCount();
        Log.d(LOG_TAG, "Selecting " + numThreads + " threads for file transcription");

        List<WhisperSegment> segments = new ArrayList<>();
        final StringBuilder accumulatedText = new StringBuilder();

        int result = WhisperLib.fullTranscribeFile(currentPtr, numThreads, language, filePath, new WhisperLib.TranscriptionCallback() {
          @Override
          public void onNewSegment(String text) {
            if (listener != null) {
              accumulatedText.append(text);
              listener.onNewSegment(text);
              listener.onProgress(accumulatedText.toString());
            }
          }

          @Override
          public void onProgress(int progress) {
            Log.d(LOG_TAG, "Transcription progress: " + progress + "%");
            if (listener != null) {
              listener.onProgress(progress);
            }
          }
        });
        if (result != 0) {
          if (result == -2) {
            throw new OutOfMemoryError("Native memory allocation failed with error code: " + result);
          }
          throw new RuntimeException("Native transcription failed with error code: " + result);
        }
        synchronized (WhisperContext.this) {
          if (ptr == 0L) {
            throw new IllegalStateException("Context was released during transcription");
          }
        }
        int textCount = WhisperLib.getTextSegmentCount(currentPtr);
        for (int i = 0; i < textCount; i++) {
          long start = WhisperLib.getTextSegmentT0(currentPtr, i);
          String sentence = WhisperLib.getTextSegment(currentPtr, i);
          WhisperToken[] tokenArray = null;
          try {
            tokenArray = WhisperLib.getTextSegmentTokens(currentPtr, i);
          } catch (Throwable t) {
            Log.w(LOG_TAG, "Failed to retrieve segment tokens from JNI", t);
          }
          List<WhisperToken> tokens = (tokenArray != null) ? Arrays.asList(tokenArray) : Collections.emptyList();
          long end = WhisperLib.getTextSegmentT1(currentPtr, i);
          segments.add(new WhisperSegment(start, end, sentence, tokens));
        }
        return segments;
      }
    }).get();
  }

  public void release() {
    long currentPtr;
    synchronized (this) {
      if (ptr == 0L) {
        return;
      }
      currentPtr = ptr;
      ptr = 0L;
    }
    try {
      Future<?> future = executorService.submit(() -> {
        synchronized (NATIVE_LOCK) {
          if (currentPtr != 0L) {
            WhisperLib.freeContext(currentPtr);
          }
        }
      });
      future.get(10, TimeUnit.SECONDS);
    } catch (TimeoutException e) {
      Log.w(LOG_TAG, "Timed out waiting for native context release; executor shutdown will complete cleanup asynchronously", e);
    } catch (RejectedExecutionException e) {
      Log.w(LOG_TAG, "Executor rejected release task, spawning background cleanup for native context", e);
      spawnCleanupThread(currentPtr);
    } catch (InterruptedException e) {
      Log.w(LOG_TAG, "Interrupted while waiting for native context release", e);
      Thread.currentThread().interrupt();
    } catch (Throwable e) {
      Log.e(LOG_TAG, "Error releasing native Whisper context", e);
    } finally {
      executorService.shutdown();
    }
  }

  @Override
  public void close() {
    release();
  }

  private void spawnCleanupThread(long contextPtr) {
    if (contextPtr == 0L) {
      return;
    }
    new Thread(() -> {
      boolean terminated = false;
      while (!terminated) {
        try {
          terminated = executorService.awaitTermination(60, TimeUnit.SECONDS);
          if (!terminated) {
            Log.w(LOG_TAG, "Awaiting worker executor termination before freeing native context...");
          }
        } catch (InterruptedException e) {
          Log.w(LOG_TAG, "Cleanup thread interrupted while awaiting executor termination", e);
          Thread.currentThread().interrupt();
        }
      }
      synchronized (NATIVE_LOCK) {
        WhisperLib.freeContext(contextPtr);
      }
    }, "WhisperContext-Cleanup").start();
  }

  public static WhisperContext createContextFromFile(String filePath) {
    synchronized (NATIVE_LOCK) {
      // Initializes native context via JNI
      long ptr = WhisperLib.initContext(filePath);
      if (ptr == 0L) {
        throw new RuntimeException("Couldn't create context with path " + filePath);
      }
      return new WhisperContext(ptr);
    }
  }

  @androidx.annotation.VisibleForTesting
  public static WhisperContext createForTesting(long ptr) {
    return new WhisperContext(ptr);
  }
}
