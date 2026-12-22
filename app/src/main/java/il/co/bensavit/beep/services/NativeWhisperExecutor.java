package il.co.bensavit.beep.services;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.os.Process;

import androidx.core.os.HandlerCompat;

import il.co.bensavit.beep.R;
import il.co.bensavit.beep.audio.AudioPreparer;
import il.co.bensavit.beep.bean.WhisperSegment;
import il.co.bensavit.beep.single.LocalWhisper;
import il.co.bensavit.beep.utils.Logger;

import java.io.File;
import java.util.List;
import java.util.function.Consumer;

/**
 * Handles execution of offline Whisper native C++ transcription on background threads.
 *
 * <p><b>Architecture Metadata:</b></p>
 * <ul>
 *   <li><b>Threading Model:</b> Background Thread / Native JNI Inference - Configures OS thread priority</li>
 *   <li><b>Singleton / Scope:</b> Not a Singleton (Task executor instance)</li>
 *   <li><b>Architectural Role:</b> Execution Engine / Native Whisper Task Executor</li>
 *   <li><b>Statefulness:</b> Stateful (Manages AudioPreparer instance and execution handlers)</li>
 * </ul>
 */
public class NativeWhisperExecutor {

  private static final String TAG = "NativeWhisperExecutor";
  private final AudioPreparer audioPreparer;
  private final Consumer<Runnable> mainPoster;
  private final Handler mainHandler;
  private volatile boolean isReleased = false;

  public NativeWhisperExecutor() {
    this(new AudioPreparer(), HandlerCompat.createAsync(Looper.getMainLooper()));
  }

  NativeWhisperExecutor(AudioPreparer audioPreparer, Handler mainHandler) {
    this(audioPreparer, mainHandler != null ? mainHandler : HandlerCompat.createAsync(Looper.getMainLooper()), null);
  }

  NativeWhisperExecutor(AudioPreparer audioPreparer, Consumer<Runnable> mainPoster) {
    this(audioPreparer, null, mainPoster);
  }

  private NativeWhisperExecutor(AudioPreparer audioPreparer, Handler mainHandler, Consumer<Runnable> customPoster) {
    this.audioPreparer = audioPreparer;
    if (customPoster != null) {
      this.mainHandler = mainHandler;
      this.mainPoster = customPoster;
    } else {
      this.mainHandler = mainHandler != null ? mainHandler : HandlerCompat.createAsync(Looper.getMainLooper());
      Handler targetHandler = this.mainHandler;
      this.mainPoster = runnable -> {
        try {
          if (!targetHandler.post(runnable)) {
            Logger.w(TAG, "Failed to post runnable to main thread handler");
          }
        } catch (Throwable t) {
          Logger.w(TAG, "Exception posting runnable to main thread handler: " + t.getMessage());
        }
      };
    }
  }

  public void prepareForNewTask() {
    isReleased = false;
  }

  private void postOnMain(Runnable runnable) {
    if (runnable != null && !isReleased) {
      mainPoster.accept(() -> {
        if (!isReleased) {
          runnable.run();
        }
      });
    }
  }

  private String getStringSafely(Context context, int resId, String fallback) {
    return ServiceUtils.getStringSafely(context, resId, fallback);
  }

  public void executeTranscription(File sampleFile, String language, TranscriptionCallback wrappedCallback, Context context, String requestId, TranscriptionRequestTracker requestTracker) {
    executeTranscription(sampleFile, language, true, wrappedCallback, context, requestId, requestTracker);
  }

  public void executeTranscription(File sampleFile, String language, boolean confidenceColoringEnabled, TranscriptionCallback wrappedCallback, Context context, String requestId, TranscriptionRequestTracker requestTracker) {
    prepareForNewTask();
    if (context == null) {
      Logger.e(TAG, "Cannot initialize LocalWhisper model: Context is null");
      if (wrappedCallback != null) {
        postOnMain(() -> wrappedCallback.onError("Context is required for model initialization"));
      }
      return;
    }

    int originalPriority = Process.THREAD_PRIORITY_DEFAULT;
    boolean priorityCaptured = false;
    try {
      originalPriority = Process.getThreadPriority(Process.myTid());
      Process.setThreadPriority(Process.THREAD_PRIORITY_MORE_FAVORABLE);
      priorityCaptured = true;
    } catch (Throwable t) {
      Logger.w(TAG, "Failed to set thread priority for transcription execution: " + t.getMessage());
    }

    try {
      AudioPreparer.PreparedAudio preparedAudio;
      try {
        preparedAudio = audioPreparer.prepareAudio(sampleFile, context);
      } catch (Exception e) {
        Logger.e(TAG, "transcribeSample: Error preparing audio for transcription", e);
        if (isReleased) {
          return;
        }
        String errorMsg = getStringSafely(context, R.string.error_failed_to_decode, "Failed to decode audio");
        if (wrappedCallback != null) {
          postOnMain(() -> wrappedCallback.onError(errorMsg));
        }
        return;
      }

      File fileToTranscribe = preparedAudio.getFileToTranscribe();
      try {
        if (isReleased) {
          Logger.i(TAG, "transcribeSample: Executor released after audio conversion");
          return;
        }
        if (requestTracker != null && requestTracker.isCancelled(requestId)) {
          Logger.i(TAG, "transcribeSample: Cancelled after audio conversion");
          String cancelledMsg = getStringSafely(context, R.string.transcription_cancelled, "Transcription cancelled");
          if (wrappedCallback != null) {
            postOnMain(() -> wrappedCallback.onError(cancelledMsg));
          }
          return;
        }

        long transcriptionStart = System.currentTimeMillis();
        List<WhisperSegment> transcription;
        try {
          final String selectedModel;
          boolean cancelledPriorToModelInit = false;
          boolean releasedPriorToModelInit = false;
          synchronized (LocalWhisper.INSTANCE) {
            if (isReleased) {
              Logger.i(TAG, "transcribeSample: Executor released prior to model initialization");
              releasedPriorToModelInit = true;
              selectedModel = "unknown";
            } else if (requestTracker != null && requestTracker.isCancelled(requestId)) {
              Logger.i(TAG, "transcribeSample: Cancelled prior to model initialization");
              cancelledPriorToModelInit = true;
              selectedModel = "unknown";
            } else {
              if (!LocalWhisper.INSTANCE.isInitialized()) {
                Logger.i(TAG, "Initializing LocalWhisper model prior to transcription...");
                LocalWhisper.INSTANCE.init(context);
              }
              String modelName = LocalWhisper.INSTANCE.getCurrentModelName();
              selectedModel = (modelName != null && !modelName.isEmpty()) ? modelName : "unknown";
            }
          }

          if (releasedPriorToModelInit) {
            return;
          }

          if (cancelledPriorToModelInit) {
            String cancelledMsg = getStringSafely(context, R.string.transcription_cancelled, "Transcription cancelled");
            if (wrappedCallback != null) {
              postOnMain(() -> wrappedCallback.onError(cancelledMsg));
            }
            return;
          }

          if (wrappedCallback != null) {
            postOnMain(() -> wrappedCallback.onProgress("MODEL_SELECTED:" + selectedModel));
          }

          if (isReleased) {
            Logger.i(TAG, "transcribeSample: Executor released prior to native transcription");
            return;
          }

          if (requestTracker != null && requestTracker.isCancelled(requestId)) {
            Logger.i(TAG, "transcribeSample: Cancelled prior to native transcription");
            String cancelledMsg = getStringSafely(context, R.string.transcription_cancelled, "Transcription cancelled");
            if (wrappedCallback != null) {
              postOnMain(() -> wrappedCallback.onError(cancelledMsg));
            }
            return;
          }
          transcription = LocalWhisper.INSTANCE.transcribeFileWithTime(context, fileToTranscribe, language, progress -> {
            if (!isReleased && (requestTracker == null || !requestTracker.isCancelled(requestId))) {
              if (wrappedCallback != null) {
                postOnMain(() -> wrappedCallback.onProgress(progress + "%"));
              }
            }
          });
        } catch (Throwable t) {
          Logger.e(TAG, "transcription error", t);
          if (isReleased) {
            return;
          }
          if (requestTracker != null && requestTracker.isCancelled(requestId)) {
            String cancelledMsg = getStringSafely(context, R.string.transcription_cancelled, "Transcription cancelled");
            if (wrappedCallback != null) {
              postOnMain(() -> wrappedCallback.onError(cancelledMsg));
            }
            return;
          }
          String errorMsg = t.getMessage();
          if (wrappedCallback != null) {
            if (t instanceof OutOfMemoryError || (t.getCause() instanceof OutOfMemoryError) || (errorMsg != null && errorMsg.contains("OutOfMemory"))) {
              postOnMain(() -> wrappedCallback.onError("OUT_OF_MEMORY"));
            } else {
              String failedMsg = getStringSafely(context, R.string.error_transcription_failed, "Transcription failed");
              postOnMain(() -> wrappedCallback.onError(failedMsg));
            }
          }
          return;
        }

        if (isReleased) {
          Logger.i(TAG, "transcribeSample: Executor released after native transcription");
          return;
        }

        if (requestTracker != null && requestTracker.isCancelled(requestId)) {
          Logger.i(TAG, "transcribeSample: Cancelled after native transcription");
          String cancelledMsg = getStringSafely(context, R.string.transcription_cancelled, "Transcription cancelled");
          if (wrappedCallback != null) {
            postOnMain(() -> wrappedCallback.onError(cancelledMsg));
          }
          return;
        }

        long transcriptionEnd = System.currentTimeMillis();
        if (transcription != null) {
          String tempMsg;
          try {
            tempMsg = confidenceColoringEnabled
                ? TranscriptionResultFormatter.formatColoredSegments(transcription)
                : TranscriptionResultFormatter.formatSegments(transcription);
          } catch (Throwable t) {
            Logger.e(TAG, "Error formatting transcript result segments, falling back to plain text", t);
            tempMsg = TranscriptionResultFormatter.formatSegments(transcription);
          }
          final String finalMsg = tempMsg;
          Logger.i(TAG, "Transcript successful:" + (transcriptionEnd - transcriptionStart) + "ms");
          if (wrappedCallback != null) {
            postOnMain(() -> wrappedCallback.onSuccess(finalMsg));
          }
        } else {
          Logger.i(TAG, "Transcript failed:" + (transcriptionEnd - transcriptionStart) + "ms");
          String failedMsg = getStringSafely(context, R.string.error_transcription_failed, "Transcription failed");
          if (wrappedCallback != null) {
            postOnMain(() -> wrappedCallback.onError(failedMsg));
          }
        }
      } finally {
        preparedAudio.cleanup();
      }
    } catch (Throwable t) {
      Logger.e(TAG, "transcribeSample: Unhandled exception during transcription execution", t);
      if (isReleased) {
        return;
      }
      String failedMsg = getStringSafely(context, R.string.error_transcription_failed, "Transcription failed");
      if (wrappedCallback != null) {
        postOnMain(() -> wrappedCallback.onError(failedMsg));
      }
    } finally {
      if (priorityCaptured) {
        try {
          Process.setThreadPriority(originalPriority);
        } catch (Throwable ignored) {}
      }
    }
  }

  public void release() {
    isReleased = true;
    if (mainHandler != null) {
      mainHandler.removeCallbacksAndMessages(null);
    }
  }
}
