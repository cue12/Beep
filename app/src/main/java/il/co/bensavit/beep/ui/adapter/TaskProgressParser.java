package il.co.bensavit.beep.ui.adapter;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Pure functional parser transforming raw WorkManager progress payloads into typed
 * {@link TaskProgress} snapshots with zero Android framework dependencies.
 *
 * <p><b>Architecture Metadata:</b></p>
 * <ul>
 *   <li><b>Threading Model:</b> Thread-Safe / Pure Functional Utility</li>
 *   <li><b>Singleton / Scope:</b> N/A (Utility Class)</li>
 *   <li><b>Architectural Role:</b> Presentation Helper / Progress Payload Parser</li>
 *   <li><b>Statefulness:</b> Stateless (Pure static functions)</li>
 * </ul>
 */
public final class TaskProgressParser {

    public static final String MODEL_SELECTED_PREFIX = "MODEL_SELECTED:";
    private static final Pattern PERCENT_PATTERN = Pattern.compile("(\\d+(?:\\.\\d+)?)");

    private TaskProgressParser() {}

    /**
     * Produces the next immutable {@link TaskProgress} from a raw progress message and optional model name.
     */
    @NonNull
    public static TaskProgress parse(
            @Nullable TaskProgress previous,
            @Nullable String rawMessage,
            @Nullable String progressModelName
    ) {
        String resolvedModel = (progressModelName != null && !progressModelName.isEmpty())
                ? progressModelName
                : (previous != null ? previous.selectedModelId : null);

        if (rawMessage == null || rawMessage.isEmpty()) {
            if (previous != null) {
                return new TaskProgress(
                        previous.message,
                        previous.percent,
                        resolvedModel,
                        previous.isModelSelectedStatus
                );
            }
            return new TaskProgress(null, TaskProgress.INDETERMINATE_PERCENT, resolvedModel, false);
        }

        if (rawMessage.startsWith(MODEL_SELECTED_PREFIX)) {
            String modelId = rawMessage.substring(MODEL_SELECTED_PREFIX.length()).trim();
            if (!modelId.isEmpty()) {
                resolvedModel = modelId;
            }
            return new TaskProgress(null, TaskProgress.INDETERMINATE_PERCENT, resolvedModel, true);
        }

        if (rawMessage.endsWith("%")) {
            int parsedPercent = parsePercentage(rawMessage);
            if (parsedPercent >= 0) {
                return new TaskProgress(null, parsedPercent, resolvedModel, false);
            }
        }

        return new TaskProgress(rawMessage, TaskProgress.INDETERMINATE_PERCENT, resolvedModel, false);
    }

    private static int parsePercentage(@NonNull String rawPercentText) {
        try {
            String numericPart = rawPercentText.replace("%", "").trim();
            Matcher matcher = PERCENT_PATTERN.matcher(numericPart);
            if (matcher.find()) {
                String group = matcher.group(1);
                if (group != null) {
                    double value = Double.parseDouble(group);
                    return Math.min(100, Math.max(0, (int) Math.round(value)));
                }
            }
        } catch (NumberFormatException ignored) {
            // Fall through to indeterminate raw text display
        }
        return TaskProgress.INDETERMINATE_PERCENT;
    }
}
