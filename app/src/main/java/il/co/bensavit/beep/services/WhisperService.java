package il.co.bensavit.beep.services;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;

import androidx.core.os.HandlerCompat;

import il.co.bensavit.beep.R;
import il.co.bensavit.beep.app.App;
import il.co.bensavit.beep.single.LocalWhisper;
import il.co.bensavit.beep.utils.Logger;

import java.io.File;
import java.util.List;
import java.util.function.Consumer;

/**
 * Singleton execution service for offline Whisper native C++ inference and engine task routing facade.
 *
 * <p>Architectural Role (SSOT & Stateless Execution Facade):
 * Acts as the Single Source of Truth (SSOT) for active native transcription engine execution and runtime task routing.
 * Designed to be strictly stateless with respect to configuration: API keys, model selections, and options
 * are passed explicitly per-request from {@link il.co.bensavit.beep.data.SettingsManager} (the persistent SSOT),
 * eliminating state desynchronization and race conditions across background worker threads.
 *
 * <p>Delegates audio format inspection, preparation, thread tracking, and native execution to focused, single-purpose components.
 * Delegates online Google Gemini AI calls to {@link GeminiService}.</p>
 *
 * <p><b>Architecture Metadata:</b></p>
 * <ul>
 *   <li><b>Threading Model:</b> Multiple Threads / Thread-Safe - Dispatches background inference and notifies UI callbacks</li>
 *   <li><b>Singleton / Scope:</b> Singleton (Static Instance `WhisperService.INSTANCE`)</li>
 *   <li><b>Architectural Role:</b> Domain Service / Central Transcription Routing Facade</li>
 *   <li><b>Statefulness:</b> Stateful (Manages active task routing and native executor references)</li>
 * </ul>
 */
public class WhisperService {

  public static final WhisperService INSTANCE = new WhisperService();
  private static final String TAG = "WhisperService";

  private final TranscriptionRequestTracker requestTracker = new TranscriptionRequestTracker();
  private final NativeWhisperExecutor nativeExecutor = new NativeWhisperExecutor();
  private final Handler mainHandler = HandlerCompat.createAsync(Looper.getMainLooper());

  private WhisperService() {
  }

  public synchronized boolean isBusy() {
    return requestTracker.isBusy();
  }

  public boolean isCancelled(String requestId) {
    return requestTracker.isCancelled(requestId);
  }

  public String transcribeSample(File sampleFile, String language, TranscriptionCallback callback, Context context) {
    return transcribeSample(sampleFile, language, callback, context, null, true);
  }

  public String transcribeSample(File sampleFile, String language, TranscriptionCallback callback, Context context, boolean runAsync) {
    return transcribeSample(sampleFile, language, callback, context, null, runAsync);
  }

  public String transcribeSample(File sampleFile, String language, TranscriptionCallback callback, Context context, String requestId, boolean runAsync) {
    return transcribeSample(sampleFile, language, true, callback, context, requestId, runAsync);
  }

  public String transcribeSample(File sampleFile, String language, boolean confidenceColoringEnabled, TranscriptionCallback callback, Context context, String requestId, boolean runAsync) {
    boolean executeAsync = runAsync;
    if (!executeAsync && Looper.myLooper() == Looper.getMainLooper()) {
      Logger.w(TAG, "transcribeSample: Synchronous execution requested on Main Thread! Forcing runAsync=true to prevent ANR.");
      executeAsync = true;
    }
    final boolean finalExecuteAsync = executeAsync;
    nativeExecutor.prepareForNewTask();
    final String finalRequestId = requestTracker.startRequest(requestId);
    TranscriptionCallback wrappedCallback = requestTracker.wrapCallback(callback, finalRequestId);

    Runnable task = () -> nativeExecutor.executeTranscription(sampleFile, language, confidenceColoringEnabled, wrappedCallback, context, finalRequestId, requestTracker);

    if (finalExecuteAsync) {
      try {
        App.getInstance().getExecutorService().execute(task);
      } catch (Throwable t) {
        Logger.e(TAG, "transcribeSample: Failed to submit transcription task", t);
        final String failedMsg = ServiceUtils.getStringSafely(context, R.string.error_transcription_failed, "Transcription failed");
        mainHandler.post(() -> wrappedCallback.onError(failedMsg));
      }
    } else {
      task.run();
    }
    return finalRequestId;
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
    final String finalRequestId = requestTracker.startRequest(requestId);
    TranscriptionCallback wrappedCallback = requestTracker.wrapCallback(callback, finalRequestId);
    GeminiService.INSTANCE.transcribeWithGemini(sampleFile, apiKey, selectedModel, wrappedCallback, context, finalRequestId);
    return finalRequestId;
  }

  public String transcribeWithGemini(File sampleFile, String apiKey, String selectedModel, boolean includeSummary, TranscriptionCallback callback, Context context, String requestId) {
    final String finalRequestId = requestTracker.startRequest(requestId);
    TranscriptionCallback wrappedCallback = requestTracker.wrapCallback(callback, finalRequestId);
    GeminiService.INSTANCE.transcribeWithGemini(sampleFile, apiKey, selectedModel, includeSummary, wrappedCallback, context, finalRequestId);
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

  public synchronized void release() {
    release(true);
  }

  public synchronized void release(boolean unloadNativeModel) {
    stopCurrentTranscription();
    requestTracker.release();
    nativeExecutor.release();
    if (unloadNativeModel) {
      mainHandler.removeCallbacksAndMessages(null);
    }
    GeminiService.INSTANCE.release();
    if (unloadNativeModel) {
      LocalWhisper.INSTANCE.release();
    }
  }

  public synchronized void cancelRequest(String requestId) {
    requestTracker.cancelRequest(requestId);
  }

  public synchronized void stopCurrentTranscription() {
    requestTracker.stopCurrentTranscription();
  }
}
