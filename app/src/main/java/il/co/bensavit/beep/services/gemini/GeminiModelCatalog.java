package il.co.bensavit.beep.services.gemini;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.regex.Pattern;

/**
 * Defines which discovered Gemini models are offered to users and considered by auto selection.
 */
public final class GeminiModelCatalog {

  public static final GeminiModelCatalog INSTANCE = new GeminiModelCatalog();

  private static final String MODEL_PREFIX = "models/";
  private static final Pattern SELECTABLE_MODEL_PATTERN =
      Pattern.compile("gemini-([0-9]|f).*(latest|flash|lite)", Pattern.CASE_INSENSITIVE);

  private GeminiModelCatalog() {}

  public List<String> getSelectableModelIds(List<String> discoveredModels) {
    if (discoveredModels == null || discoveredModels.isEmpty()) {
      return Collections.emptyList();
    }

    List<String> selectableModels = new ArrayList<>();
    for (String model : discoveredModels) {
      if (model == null) {
        continue;
      }

      String modelId = model.startsWith(MODEL_PREFIX)
          ? model.substring(MODEL_PREFIX.length())
          : model;
      if (!"auto".equalsIgnoreCase(modelId)
          && SELECTABLE_MODEL_PATTERN.matcher(modelId).matches()
          && !selectableModels.contains(modelId)) {
        selectableModels.add(modelId);
      }
    }
    return selectableModels;
  }
}
