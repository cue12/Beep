package com.whispercpp.java.whisper;

import android.os.Build;
import android.util.Log;

import androidx.annotation.RequiresApi;

import il.co.bensavit.beep.bean.WhisperSegment;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.TimeUnit;

public class WhisperContext {

  private static final String LOG_TAG = "LibWhisper";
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
      @RequiresApi(api = Build.VERSION_CODES.O)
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
        final StringBuffer accumulatedText = new StringBuffer();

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
          long end = WhisperLib.getTextSegmentT1(currentPtr, i);
          segments.add(new WhisperSegment(start, end, sentence));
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
      @RequiresApi(api = Build.VERSION_CODES.O)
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
        final StringBuffer accumulatedText = new StringBuffer();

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
          long end = WhisperLib.getTextSegmentT1(currentPtr, i);
          segments.add(new WhisperSegment(start, end, sentence));
        }
        return segments;
      }
    }).get();
  }

  @RequiresApi(api = Build.VERSION_CODES.O)
  public void release() {
    long currentPtr;
    synchronized (this) {
      if (ptr == 0L || executorService.isShutdown()) {
        return;
      }
      currentPtr = ptr;
      ptr = 0L;
    }
    try {
      executorService.submit(() -> {
        if (currentPtr != 0L) {
          WhisperLib.freeContext(currentPtr);
        }
      }).get();
    } catch (InterruptedException e) {
      Log.e(LOG_TAG, "Interrupted while releasing native Whisper context", e);
      Thread.currentThread().interrupt();
      executorService.shutdown();
      spawnCleanupThread(currentPtr);
    } catch (ExecutionException e) {
      Log.e(LOG_TAG, "Error executing native Whisper context release", e);
      executorService.shutdown();
      spawnCleanupThread(currentPtr);
    } catch (RejectedExecutionException e) {
      Log.w(LOG_TAG, "Executor rejected release task, awaiting worker shutdown before freeing context", e);
      executorService.shutdown();
      try {
        if (!executorService.awaitTermination(30, TimeUnit.SECONDS)) {
          executorService.shutdownNow();
          Log.e(LOG_TAG, "Worker thread did not terminate within timeout; spawning background cleanup for native context");
          spawnCleanupThread(currentPtr);
        } else if (currentPtr != 0L) {
          WhisperLib.freeContext(currentPtr);
        }
      } catch (InterruptedException ie) {
        Log.e(LOG_TAG, "Interrupted while awaiting executor shutdown for native Whisper context release", ie);
        Thread.currentThread().interrupt();
        executorService.shutdownNow();
        spawnCleanupThread(currentPtr);
      }
    } catch (Throwable e) {
      Log.e(LOG_TAG, "Error releasing native Whisper context", e);
    } finally {
      executorService.shutdown();
    }
  }

  private void spawnCleanupThread(long contextPtr) {
    if (contextPtr == 0L) {
      return;
    }
    new Thread(() -> {
      try {
        while (!executorService.awaitTermination(60, TimeUnit.SECONDS)) {
          Log.w(LOG_TAG, "Awaiting worker executor termination before freeing native context...");
        }
        WhisperLib.freeContext(contextPtr);
      } catch (InterruptedException ignored) {
        Thread.currentThread().interrupt();
        WhisperLib.freeContext(contextPtr);
      }
    }, "WhisperContext-Cleanup").start();
  }

  @RequiresApi(api = Build.VERSION_CODES.O)
  public static WhisperContext createContextFromFile(String filePath) {
    // Initializes native context via JNI
    long ptr = WhisperLib.initContext(filePath);
    if (ptr == 0L) {
      throw new RuntimeException("Couldn't create context with path " + filePath);
    }
    return new WhisperContext(ptr);
  }
}
