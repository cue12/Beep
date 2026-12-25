package il.co.bensavit.beep.services.gemini;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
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

  public static String normalizeModelId(String model) {
    if (model == null) {
      return null;
    }
    String trimmed = model.trim();
    return trimmed.startsWith(MODEL_PREFIX)
        ? trimmed.substring(MODEL_PREFIX.length())
        : trimmed;
  }

  public List<String> getSelectableModelIds(List<String> discoveredModels) {
    if (discoveredModels == null || discoveredModels.isEmpty()) {
      return Collections.emptyList();
    }

    Set<String> selectableModels = new LinkedHashSet<>();
    for (String model : discoveredModels) {
      String modelId = normalizeModelId(model);
      if (modelId != null
          && !modelId.isEmpty()
          && !"auto".equalsIgnoreCase(modelId)
          && SELECTABLE_MODEL_PATTERN.matcher(modelId).matches()) {
        selectableModels.add(modelId);
      }
    }
    return Collections.unmodifiableList(new ArrayList<>(selectableModels));
  }
}
