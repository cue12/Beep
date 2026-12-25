package il.co.bensavit.beep.services.gemini;

import android.content.Context;

import com.google.common.io.CharStreams;

import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;

import il.co.bensavit.beep.utils.Logger;

/**
 * Single Source of Truth for reading and supplying Gemini prompt templates from assets.
 *
 * <p><b>Architecture Metadata:</b></p>
 * <ul>
 *   <li><b>Threading Model:</b> Thread-Safe / Asset Reader</li>
 *   <li><b>Singleton / Scope:</b> Singleton (Static Instance `GeminiPromptRepository.INSTANCE`)</li>
 *   <li><b>Architectural Role:</b> Domain Service / Prompt Asset Repository</li>
 *   <li><b>Statefulness:</b> Stateful (In-memory cached prompt text templates)</li>
 * </ul>
 */
public class GeminiPromptRepository {

  public static final GeminiPromptRepository INSTANCE = new GeminiPromptRepository();
  private static final String TAG = "GeminiPromptRepository";

  public String getTranscriptionPrompt(Context context) {
    return readAssetTextFile(context, "gemini_prompt.txt");
  }

  public String getSummaryPrompt(Context context) {
    String summaryPrompt = readAssetTextFile(context, "gemini_summary_prompt.txt");
    if (summaryPrompt.isEmpty()) {
      return "Create a concise summary of the aforementioned transcription in the language of the transcription.";
    }
    return summaryPrompt;
  }

  public String getImageDescriptionPrompt(Context context) {
    String prompt = readAssetTextFile(context, "gemini_image_prompt.txt");
    if (prompt.isEmpty()) {
      return "Provide a detailed description of this image.";
    }
    return prompt;
  }

  public String getTextSummaryPrompt(Context context) {
    String prompt = readAssetTextFile(context, "gemini_text_prompt.txt");
    if (prompt.isEmpty()) {
      return "Provide a clear and concise summary of the following text.";
    }
    return prompt;
  }

  private String readAssetTextFile(Context context, String fileName) {
    if (context == null) return "";
    try (InputStream is = context.getAssets().open(fileName);
         InputStreamReader reader = new InputStreamReader(is, StandardCharsets.UTF_8)) {
      return CharStreams.toString(reader);
    } catch (IOException e) {
      Logger.e(TAG, "Error reading asset file: " + fileName, e);
      return "";
    }
  }
}
