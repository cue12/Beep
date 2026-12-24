package il.co.bensavit.beep.single;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.widget.Toast;

import androidx.core.os.HandlerCompat;

import il.co.bensavit.beep.bean.WhisperSegment;
import il.co.bensavit.beep.utils.AssetUtils;
import il.co.bensavit.beep.utils.Logger;
import il.co.bensavit.beep.utils.StorageUtils;
import com.whispercpp.java.whisper.WhisperContext;

import java.io.File;
import java.util.List;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;


/**
 * Host component managing the lifecycle of the native Whisper context (WhisperContext).
 * Holds native C++ pointer handles and provides thread-safe initialization, idle resource unloading,
 * and transcription calls.
 *
 * <p><b>Architecture Metadata:</b></p>
 * <ul>
 *   <li><b>Threading Model:</b> Multiple Threads / Thread-Safe - Synchronizes native context pointer initialization</li>
 *   <li><b>Singleton / Scope:</b> Singleton (Static Instance `LocalWhisper.INSTANCE`)</li>
 *   <li><b>Architectural Role:</b> Execution Engine / Native Whisper Context Host</li>
 *   <li><b>Statefulness:</b> Stateful (Holds native WhisperContext pointer handle, active model path, and idle unload timer)</li>
 * </ul>
 */
public class LocalWhisper {
  public static final LocalWhisper INSTANCE = new LocalWhisper();

  public static final long DEFAULT_IDLE_TIMEOUT_MS = 180_000L; // 3 minutes

  private volatile String currentModelPath = "models/ggml-base.bin";
  private volatile WhisperContext whisperContext;
  private Handler mainHandler;

  private long idleTimeoutMs = DEFAULT_IDLE_TIMEOUT_MS;
  private int activeTaskCount = 0;
  private ScheduledExecutorService idleExecutor;
  private ScheduledFuture<?> idleFuture;

  private synchronized Handler getMainHandler() {
    if (mainHandler == null) {
      Looper mainLooper = Looper.getMainLooper();
      if (mainLooper != null) {
        mainHandler = HandlerCompat.createAsync(mainLooper);
      }
    }
    return mainHandler;
  }

  private synchronized ScheduledExecutorService getIdleExecutor() {
    if (idleExecutor == null || idleExecutor.isShutdown()) {
      idleExecutor = Executors.newSingleThreadScheduledExecutor(r -> {
        Thread t = new Thread(r, "LocalWhisper-IdleUnloader");
        t.setDaemon(true);
        return t;
      });
    }
    return idleExecutor;
  }

  private LocalWhisper() {
  }

  void setWhisperContextForTesting(WhisperContext whisperContext) {
    this.whisperContext = whisperContext;
  }

  public synchronized void setIdleTimeoutMs(long timeoutMs) {
    this.idleTimeoutMs = Math.max(0, timeoutMs);
  }

  public synchronized long getIdleTimeoutMs() {
    return idleTimeoutMs;
  }

  public synchronized int getActiveTaskCount() {
    return activeTaskCount;
  }

  public synchronized void notifyTaskStarted() {
    activeTaskCount++;
    cancelIdleUnload();
  }

  public synchronized void notifyTaskFinished() {
    if (activeTaskCount > 0) {
      activeTaskCount--;
    }
    if (activeTaskCount == 0) {
      scheduleIdleUnload();
    }
  }

  public synchronized void cancelIdleUnload() {
    if (idleFuture != null) {
      idleFuture.cancel(false);
      idleFuture = null;
    }
  }

  public synchronized void scheduleIdleUnload() {
    scheduleIdleUnload(idleTimeoutMs);
  }

  public synchronized void scheduleIdleUnload(long delayMs) {
    cancelIdleUnload();
    if (activeTaskCount > 0 || whisperContext == null) {
      return;
    }
    if (delayMs <= 0) {
      Logger.i("LocalWhisper", "Immediate idle unload executed.");
      release();
      return;
    }
    Logger.i("LocalWhisper", "Scheduling idle auto-unload in " + delayMs + " ms");
    idleFuture = getIdleExecutor().schedule(() -> {
      synchronized (LocalWhisper.this) {
        if (activeTaskCount <= 0 && whisperContext != null) {
          Logger.i("LocalWhisper", "Idle timeout reached (" + delayMs + " ms); auto-unloading native Whisper model context.");
          release();
        }
      }
    }, delayMs, TimeUnit.MILLISECONDS);
  }

  public synchronized void setModelPath(String modelPath) {
    if (!modelPath.equals(currentModelPath)) {
      if (activeTaskCount > 0) {
        Logger.w("LocalWhisper", "Cannot switch model path while transcription tasks are active (" + activeTaskCount + " active)");
        return;
      }
      Logger.i("LocalWhisper", "Switching model from " + currentModelPath + " to " + modelPath);
      currentModelPath = modelPath;
      release();
    }
  }

  public String getCurrentModelName() {
    if (currentModelPath == null || currentModelPath.isEmpty()) {
      return "";
    }
    return new File(currentModelPath).getName();
  }

  public boolean isInitialized() {
    return whisperContext != null;
  }

  public synchronized void init(Context context) {
    if (whisperContext == null) {
      Logger.i("LocalWhisper", "Initializing native Whisper context for: " + currentModelPath);
      Context appCtx = context.getApplicationContext();
      File modelsDir = StorageUtils.getModelsDir(appCtx);
      File modelFile = AssetUtils.copyFileIfNotExists(appCtx, modelsDir, currentModelPath);

      if (!modelFile.exists()) {
        Logger.e("LocalWhisper", "Model file does not exist: " + modelFile.getAbsolutePath());
        throw new IllegalStateException("Model file does not exist: " + modelFile.getName());
      }

      if (modelFile.length() == 0) {
        Logger.e("LocalWhisper", "Model file is empty: " + modelFile.getAbsolutePath());
        // Clean up empty file so it can be re-downloaded/copied
        modelFile.delete();
        throw new IllegalStateException("Model file is empty: " + modelFile.getName());
      }

      String realModelFilePath = modelFile.getAbsolutePath();
      Logger.i("LocalWhisper", "Loading model from: " + realModelFilePath + " (size: " + modelFile.length() + " bytes)");

      try {
        // Initialize WhisperContext which triggers JNI model loading
        whisperContext = WhisperContext.createContextFromFile(realModelFilePath);
        Logger.i("LocalWhisper", "Native Whisper context successfully initialized for: " + realModelFilePath);
        if (activeTaskCount == 0) {
          scheduleIdleUnload();
        }
      } catch (Throwable e) {
        Logger.e("LocalWhisper", "Failed to create Whisper context from file: " + realModelFilePath + " (size: " + modelFile.length() + " bytes)", e);
        throw e;
      }
    } else {
      Logger.i("LocalWhisper", "Model already initialized, skipping.");
    }
  }

  public synchronized void release() {
    if (activeTaskCount > 0) {
      Logger.w("LocalWhisper", "Cannot release whisperContext while active tasks are running (" + activeTaskCount + " active)");
      return;
    }
    cancelIdleUnload();
    if (whisperContext != null) {
      try {
        whisperContext.release();
      } catch (Exception e) {
        Logger.e("LocalWhisper", "Error releasing model context", e);
      }
      whisperContext = null;
    }
  }

  private void toastModelLoading(Context context) {
    Handler handler = getMainHandler();
    if (handler != null && context != null) {
      handler.post(() -> Toast.makeText(context.getApplicationContext(), il.co.bensavit.beep.R.string.please_wait_model_loading, Toast.LENGTH_SHORT).show());
    }
  }

  public List<WhisperSegment> transcribeDataWithTime(Context context, float[] audioData, String language, WhisperContext.TranscriptionProgressListener listener) throws ExecutionException, InterruptedException {
    WhisperContext ctx;
    synchronized (this) {
      notifyTaskStarted();
      if (whisperContext == null && context != null) {
        try {
          init(context);
        } catch (Exception e) {
          Logger.e("LocalWhisper", "Auto-init failed in transcribeDataWithTime", e);
        }
      }
      ctx = whisperContext;
    }
    try {
      if (ctx == null) {
        toastModelLoading(context);
        return null;
      } else {
        // Calls WhisperContext which uses JNI for transcription with timestamps
        return ctx.transcribeDataWithTime(audioData, language, listener);
      }
    } finally {
      synchronized (this) {
        notifyTaskFinished();
      }
    }
  }

  public List<WhisperSegment> transcribeFileWithTime(Context context, File audioFile, String language, WhisperContext.TranscriptionProgressListener listener) throws ExecutionException, InterruptedException {
    WhisperContext ctx;
    synchronized (this) {
      notifyTaskStarted();
      if (whisperContext == null && context != null) {
        try {
          init(context);
        } catch (Exception e) {
          Logger.e("LocalWhisper", "Auto-init failed in transcribeFileWithTime", e);
        }
      }
      ctx = whisperContext;
    }
    try {
      if (ctx == null) {
        toastModelLoading(context);
        return null;
      } else {
        return ctx.transcribeFileWithTime(audioFile.getAbsolutePath(), language, listener);
      }
    } finally {
      synchronized (this) {
        notifyTaskFinished();
      }
    }
  }
}
