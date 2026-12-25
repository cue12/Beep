package il.co.bensavit.beep.services;

import android.content.Context;

import com.google.errorprone.annotations.InlineMe;

import java.io.File;
import java.util.List;
import java.util.function.Consumer;

import il.co.bensavit.beep.services.gemini.GeminiApiClient;
import il.co.bensavit.beep.services.gemini.GeminiModelFallbackPolicy;
import il.co.bensavit.beep.services.gemini.GeminiRequestManager;
import il.co.bensavit.beep.services.gemini.TranscribeWithGeminiUseCase;

/**
 * High-level facade for online Google Gemini AI model fetching, API key testing,
 * request lifecycle tracking, and cloud audio transcription.
 * Delegates specific responsibilities to focused sub-components.
 *
 * <p><b>Architecture Metadata:</b></p>
 * <ul>
 *   <li><b>Threading Model:</b> Multiple Threads / Thread-Safe - Delegates async tasks to sub-components</li>
 *   <li><b>Singleton / Scope:</b> Singleton (Static Instance `GeminiService.INSTANCE`)</li>
 *   <li><b>Architectural Role:</b> Domain Service / Cloud Gemini AI Facade</li>
 *   <li><b>Statefulness:</b> Stateful (Delegates to sub-component singletons)</li>
 * </ul>
 */
public class GeminiService {

  public static final GeminiService INSTANCE = new GeminiService();

  public boolean isBusy() {
    return GeminiRequestManager.INSTANCE.isBusy();
  }

  public String startRequest() {
    return GeminiRequestManager.INSTANCE.startRequest();
  }

  public String startRequest(String requestId) {
    return GeminiRequestManager.INSTANCE.startRequest(requestId);
  }

  public void finishRequest(String requestId) {
    GeminiRequestManager.INSTANCE.finishRequest(requestId);
  }

  public boolean isCancelled(String requestId) {
    return GeminiRequestManager.INSTANCE.isCancelled(requestId);
  }

  public void cancelRequest(String requestId) {
    GeminiRequestManager.INSTANCE.cancelRequest(requestId);
  }

  public void stopCurrentTranscription() {
    GeminiRequestManager.INSTANCE.stopCurrentTranscription();
  }

  public void release() {
    GeminiRequestManager.INSTANCE.release();
  }

  public void checkModelAvailability(String modelId, String apiKey, TranscriptionCallback callback) {
    GeminiApiClient.INSTANCE.checkModelAvailability(modelId, apiKey, callback);
  }

  public void testApiKey(Context context, String apiKey, Consumer<String> onSuccess, Consumer<String> onError) {
    GeminiApiClient.INSTANCE.testApiKey(context, apiKey, onSuccess, onError);
  }

  public void fetchGeminiModels(String apiKey, Consumer<List<String>> onSuccess, Consumer<String> onError) {
    GeminiApiClient.INSTANCE.fetchGeminiModels(apiKey, onSuccess, onError);
  }

  public List<String> getPrioritizedModels(List<String> models) {
    return GeminiModelFallbackPolicy.INSTANCE.getPrioritizedModels(models);
  }

  public void transcribeWithGemini(File sampleFile, String apiKey, String selectedModel, TranscriptionCallback callback, Context context) {
    TranscribeWithGeminiUseCase.INSTANCE.execute(sampleFile, apiKey, selectedModel, callback, context, null);
  }

  public void transcribeWithGemini(File sampleFile, String apiKey, String selectedModel, TranscriptionCallback callback, Context context, String requestId) {
    TranscribeWithGeminiUseCase.INSTANCE.execute(sampleFile, apiKey, selectedModel, callback, context, requestId);
  }

  public void transcribeWithGemini(File sampleFile, String apiKey, String selectedModel, boolean includeSummary, TranscriptionCallback callback, Context context, String requestId) {
    TranscribeWithGeminiUseCase.INSTANCE.execute(sampleFile, apiKey, selectedModel, includeSummary, callback, context, requestId);
  }

  /**
   * @deprecated Execution is now strictly asynchronous. Use {@link #transcribeWithGemini(File, String, String, TranscriptionCallback, Context, String)} instead.
   */
  @Deprecated
  @InlineMe(replacement = "this.transcribeWithGemini(sampleFile, apiKey, selectedModel, callback, context, requestId)")
  public final void transcribeWithGemini(File sampleFile, String apiKey, String selectedModel, TranscriptionCallback callback, Context context, String requestId, boolean runAsync) {
    transcribeWithGemini(sampleFile, apiKey, selectedModel, callback, context, requestId);
  }
}
