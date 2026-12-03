package il.co.bensavit.beep.services;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.os.Process;

import androidx.core.os.HandlerCompat;

import il.co.bensavit.beep.R;
import il.co.bensavit.beep.app.App;
import il.co.bensavit.beep.bean.WhisperSegment;
import il.co.bensavit.beep.data.SettingsManager;
import il.co.bensavit.beep.single.LocalWhisper;
import il.co.bensavit.beep.utils.AudioConverter;
import il.co.bensavit.beep.utils.Logger;

import java.io.File;
import java.io.RandomAccessFile;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.Collections;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Consumer;

/**
 * Singleton execution service for offline Whisper native C++ inference and engine task routing facade.
 *
 * <p>Architectural Role (SSOT & Stateless Execution):
 * Acts as the Single Source of Truth (SSOT) for active native transcription engine execution and runtime task routing.
 * Designed to be strictly stateless with respect to configuration: API keys, model selections, and options
 * are passed explicitly per-request from {@link il.co.bensavit.beep.data.SettingsManager} (the persistent SSOT),
 * eliminating state desynchronization and race conditions across background worker threads.
 *
 * <p>Delegates online Google Gemini AI calls to {@link GeminiService}.
 */
public class WhisperService {

  private class ActiveTrackingCallback implements TranscriptionCallback {
    private final TranscriptionCallback delegate;
    private final String requestId;
    private boolean completed = false;

    public ActiveTrackingCallback(TranscriptionCallback delegate, String requestId) {
      this.delegate = delegate;
      this.requestId = requestId;
    }

    @Override
    public void onProgress(String message) {
      if (delegate != null) delegate.onProgress(message);
    }

    @Override
    public synchronized void onSuccess(String result) {
      if (!completed) {
        completed = true;
        finishRequest(requestId);
        if (delegate != null) delegate.onSuccess(result);
      }
    }

    @Override
    public synchronized void onError(String error) {
      if (!completed) {
        completed = true;
        finishRequest(requestId);
        if (delegate != null) delegate.onError(error);
      }
    }
  }

  public static final WhisperService INSTANCE = new WhisperService();
  private static final String TAG = "WhisperService";
  private Handler mainHandler;
  private final Set<String> activeRequestIds = Collections.newSetFromMap(new ConcurrentHashMap<>());
  private final Set<String> cancelledRequestIds = Collections.newSetFromMap(new ConcurrentHashMap<>());
  private int activeTranscriptions = 0;
  private volatile boolean nativeTranscriptionCancelled = false;

  private Handler getMainHandler() {
    if (mainHandler == null) {
      mainHandler = HandlerCompat.createAsync(Looper.getMainLooper());
    }
    return mainHandler;
  }

  public synchronized boolean isBusy() {
    return activeTranscriptions > 0 || GeminiService.INSTANCE.isBusy();
  }

  private synchronized String startRequest() {
    return startRequest(null);
  }

  private synchronized String startRequest(String requestId) {
    if (requestId == null) {
      requestId = UUID.randomUUID().toString();
    }
    activeRequestIds.add(requestId);
    nativeTranscriptionCancelled = false;
    activeTranscriptions++;
    return requestId;
  }

  private synchronized void finishRequest(String requestId) {
    if (requestId != null) {
      activeRequestIds.remove(requestId);
      cancelledRequestIds.remove(requestId);
    }
    activeTranscriptions = Math.max(0, activeTranscriptions - 1);
  }

  public boolean isCancelled(String requestId) {
    return (requestId != null && cancelledRequestIds.contains(requestId))
        || nativeTranscriptionCancelled
        || GeminiService.INSTANCE.isCancelled(requestId);
  }

  private boolean is16kHzMonoWav(File file) {
    if (file == null || !file.exists() || !file.getName().toLowerCase().endsWith(".wav")) {
      return false;
    }
    try (RandomAccessFile raf = new RandomAccessFile(file, "r")) {
      if (raf.length() < 44) return false;
      byte[] header = new byte[12];
      raf.readFully(header);
      ByteBuffer bb = ByteBuffer.wrap(header).order(ByteOrder.LITTLE_ENDIAN);
      if (bb.getInt(0) != 0x46464952 || bb.getInt(8) != 0x45564157) {
        return false;
      }
      boolean validFmt = false;
      boolean validData = false;
      long pos = 12;
      while (pos + 8 <= raf.length()) {
        raf.seek(pos);
        int chunkId = Integer.reverseBytes(raf.readInt());
        int chunkSize = Integer.reverseBytes(raf.readInt());
        if (chunkSize < 0) return false;
        if (chunkId == 0x20746d66) { // "fmt "
          if (chunkSize < 16) return false;
          short audioFormat = Short.reverseBytes(raf.readShort());
          short numChannels = Short.reverseBytes(raf.readShort());
          int sampleRate = Integer.reverseBytes(raf.readInt());
          raf.skipBytes(6);
          short bitsPerSample = Short.reverseBytes(raf.readShort());
          int formatCode = audioFormat & 0xFFFF;
          if (formatCode == 1 && numChannels == 1 && sampleRate == 16000 && bitsPerSample == 16) {
            validFmt = true;
          } else {
            return false;
          }
        } else if (chunkId == 0x61746164) { // "data"
          if (chunkSize > 0) {
            validData = true;
          }
        }
        if (validFmt && validData) {
          return true;
        }
        long nextPos = pos + 8L + (long) chunkSize + (long) (chunkSize & 1);
        if (nextPos <= pos) break;
        pos = nextPos;
      }
      return false;
    } catch (Exception e) {
      return false;
    }
  }

  public String transcribeSample(File sampleFile, String language, TranscriptionCallback callback, Context context) {
    return transcribeSample(sampleFile, language, callback, context, null, true);
  }

  public String transcribeSample(File sampleFile, String language, TranscriptionCallback callback, Context context, boolean runAsync) {
    return transcribeSample(sampleFile, language, callback, context, null, runAsync);
  }

  public String transcribeSample(File sampleFile, String language, TranscriptionCallback callback, Context context, String requestId, boolean runAsync) {
    if (!runAsync && Looper.myLooper() == Looper.getMainLooper()) {
      Logger.w(TAG, "transcribeSample: Synchronous execution requested on Main Thread! Forcing runAsync=true to prevent ANR.");
      runAsync = true;
    }
    final boolean executeAsync = runAsync;
    final String finalRequestId = startRequest(requestId);
    TranscriptionCallback wrappedCallback = new ActiveTrackingCallback(callback, finalRequestId);

    Runnable task = () -> executeTranscriptionInternal(sampleFile, language, wrappedCallback, context, finalRequestId);

    if (executeAsync) {
      try {
        App.getInstance().getExecutorService().execute(task);
      } catch (Throwable t) {
        Logger.e(TAG, "transcribeSample: Failed to submit transcription task", t);
        getMainHandler().post(() -> wrappedCallback.onError(context.getString(R.string.error_transcription_failed)));
      }
    } else {
      task.run();
    }
    return finalRequestId;
  }

  private void executeTranscriptionInternal(File sampleFile, String language, TranscriptionCallback wrappedCallback, Context context, String requestId) {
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
      if (!sampleFile.exists()) {
        Logger.e(TAG, "transcribeSample: Audio file does not exist: " + sampleFile.getAbsolutePath());
        getMainHandler().post(() -> wrappedCallback.onError(context.getString(R.string.error_failed_to_decode)));
        return;
      }

      File fileToTranscribe = sampleFile;
      File tempWavFile = null;
      try {
        if (!is16kHzMonoWav(sampleFile)) {
          try {
            Logger.i(TAG, "Converting non-16kHz/non-mono audio file to 16kHz mono WAV...");
            tempWavFile = File.createTempFile("converted_16k_", ".wav", context.getCacheDir());
            fileToTranscribe = AudioConverter.convertToWav(sampleFile, tempWavFile);
          } catch (Exception e) {
            Logger.e(TAG, "transcribeSample: Error converting audio to 16kHz WAV", e);
            getMainHandler().post(() -> wrappedCallback.onError(context.getString(R.string.error_failed_to_decode)));
            return;
          }
        }

        if (isCancelled(requestId)) {
          Logger.i(TAG, "transcribeSample: Cancelled after audio conversion");
          getMainHandler().post(() -> wrappedCallback.onError(context.getString(R.string.transcription_cancelled)));
          return;
        }

        String modelName = LocalWhisper.INSTANCE.getCurrentModelName();
        if (modelName == null || modelName.isEmpty()) {
          SettingsManager settingsManager = new SettingsManager(context);
          modelName = settingsManager.getModelName();
        }
        final String selectedModel = modelName;
        getMainHandler().post(() -> wrappedCallback.onProgress("MODEL_SELECTED:" + selectedModel));

        long transcriptionStart = System.currentTimeMillis();
        List<WhisperSegment> transcription;
        try {
          if (!LocalWhisper.INSTANCE.isInitialized()) {
            Logger.i(TAG, "Initializing LocalWhisper model prior to transcription...");
            LocalWhisper.INSTANCE.init(context);
          }
          if (isCancelled(requestId)) {
            Logger.i(TAG, "transcribeSample: Cancelled prior to native transcription");
            getMainHandler().post(() -> wrappedCallback.onError(context.getString(R.string.transcription_cancelled)));
            return;
          }
          transcription = LocalWhisper.INSTANCE.transcribeFileWithTime(context, fileToTranscribe, language, progress -> {
            if (!isCancelled(requestId)) {
              getMainHandler().post(() -> wrappedCallback.onProgress(progress + "%"));
            }
          });
        } catch (Throwable t) {
          Logger.e(TAG, "transcription error", t);
          if (isCancelled(requestId)) {
            getMainHandler().post(() -> wrappedCallback.onError(context.getString(R.string.transcription_cancelled)));
            return;
          }
          String errorMsg = t.getMessage();
          if (t instanceof OutOfMemoryError || (t != null && t.getCause() instanceof OutOfMemoryError) || (errorMsg != null && errorMsg.contains("OutOfMemory"))) {
            getMainHandler().post(() -> wrappedCallback.onError("OUT_OF_MEMORY"));
          } else {
            getMainHandler().post(() -> wrappedCallback.onError(context.getString(R.string.error_transcription_failed)));
          }
          return;
        }

        if (isCancelled(requestId)) {
          Logger.i(TAG, "transcribeSample: Cancelled after native transcription");
          getMainHandler().post(() -> wrappedCallback.onError(context.getString(R.string.transcription_cancelled)));
          return;
        }

        long transcriptionEnd = System.currentTimeMillis();
        if (transcription != null) {
          StringBuilder sb = new StringBuilder();
          for (WhisperSegment segment : transcription) {
            sb.append(segment.getSentence());
          }
          String finalMsg1 = sb.toString();
          logOnly("Transcript successful:" + (transcriptionEnd - transcriptionStart) + "ms");
          getMainHandler().post(() -> wrappedCallback.onSuccess(finalMsg1));
        } else {
          logOnly("Transcript failed:" + (transcriptionEnd - transcriptionStart) + "ms");
          getMainHandler().post(() -> wrappedCallback.onError(context.getString(R.string.error_transcription_failed)));
        }
      } finally {
        if (tempWavFile != null && tempWavFile.exists()) {
          if (!tempWavFile.delete()) {
            Logger.w(TAG, "Failed to delete temp WAV file: " + tempWavFile.getAbsolutePath());
          }
        }
      }
    } catch (Throwable t) {
      Logger.e(TAG, "transcribeSample: Unhandled exception during transcription execution", t);
      getMainHandler().post(() -> wrappedCallback.onError(context.getString(R.string.error_transcription_failed)));
    } finally {
      if (priorityCaptured) {
        try {
          Process.setThreadPriority(originalPriority);
        } catch (Throwable ignored) {}
      }
    }
  }

  public void checkModelAvailability(String modelId, String apiKey, TranscriptionCallback callback) {
    GeminiService.INSTANCE.checkModelAvailability(modelId, apiKey, callback);
  }

  public void testApiKey(Context context, String apiKey, Consumer<String> onSuccess, Consumer<String> onError) {
    GeminiService.INSTANCE.testApiKey(context, apiKey, onSuccess, onError);
  }

  public String transcribeWithGemini(File sampleFile, String apiKey, String selectedModel, TranscriptionCallback callback, Context context) {
    return transcribeWithGemini(sampleFile, apiKey, selectedModel, callback, context, null);
  }

  /**
   * @deprecated Execution is now strictly asynchronous. Use {@link #transcribeWithGemini(File, String, String, TranscriptionCallback, Context)} instead.
   */
  @Deprecated
  public String transcribeWithGemini(File sampleFile, String apiKey, String selectedModel, TranscriptionCallback callback, Context context, boolean runAsync) {
    return transcribeWithGemini(sampleFile, apiKey, selectedModel, callback, context, null);
  }

  public String transcribeWithGemini(File sampleFile, String apiKey, String selectedModel, TranscriptionCallback callback, Context context, String requestId) {
    final String finalRequestId = startRequest(requestId);
    TranscriptionCallback wrappedCallback = new ActiveTrackingCallback(callback, finalRequestId);
    GeminiService.INSTANCE.transcribeWithGemini(sampleFile, apiKey, selectedModel, wrappedCallback, context, finalRequestId);
    return finalRequestId;
  }

  /**
   * @deprecated Execution is now strictly asynchronous. Use {@link #transcribeWithGemini(File, String, String, TranscriptionCallback, Context, String)} instead.
   */
  @Deprecated
  public String transcribeWithGemini(File sampleFile, String apiKey, String selectedModel, TranscriptionCallback callback, Context context, String requestId, boolean runAsync) {
    return transcribeWithGemini(sampleFile, apiKey, selectedModel, callback, context, requestId);
  }

  public void fetchGeminiModels(String apiKey, Consumer<List<String>> onSuccess, Consumer<String> onError) {
    GeminiService.INSTANCE.fetchGeminiModels(apiKey, onSuccess, onError);
  }

  private void logOnly(String msg) {
    Logger.i(TAG, msg);
  }

  public synchronized void release() {
    release(true);
  }

  public synchronized void release(boolean unloadNativeModel) {
    stopCurrentTranscription();
    if (unloadNativeModel && mainHandler != null) {
      mainHandler.removeCallbacksAndMessages(null);
    }
    activeTranscriptions = 0;
    activeRequestIds.clear();
    cancelledRequestIds.clear();
    GeminiService.INSTANCE.release();
    if (unloadNativeModel) {
      LocalWhisper.INSTANCE.release();
    }
  }

  public synchronized void cancelRequest(String requestId) {
    if (requestId != null) {
      cancelledRequestIds.add(requestId);
      GeminiService.INSTANCE.cancelRequest(requestId);
    }
  }

  public synchronized void stopCurrentTranscription() {
    nativeTranscriptionCancelled = true;
    cancelledRequestIds.addAll(activeRequestIds);
    GeminiService.INSTANCE.stopCurrentTranscription();
  }
}
