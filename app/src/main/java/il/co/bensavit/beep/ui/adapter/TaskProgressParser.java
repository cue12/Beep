package il.co.bensavit.beep.ui.adapter;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.util.Objects;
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
    public static final String GEMINI_STAGE_PREFIX = "GEMINI_STAGE:";
    private static final Pattern PERCENT_PATTERN = Pattern.compile("(\\d+(?:\\.\\d+)?)");

    private TaskProgressParser() {}

    /**
     * Strips any internal protocol prefix (such as {@code GEMINI_STAGE:2/4|}) and returns
     * a clean user-readable message for notifications and per-task logs.
     */
    @Nullable
    public static String extractDisplayMessage(@Nullable String rawMessage) {
        if (rawMessage == null || !rawMessage.startsWith(GEMINI_STAGE_PREFIX)) {
            return rawMessage;
        }
        int pipeIdx = rawMessage.indexOf('|', GEMINI_STAGE_PREFIX.length());
        if (pipeIdx >= 0 && pipeIdx + 1 <= rawMessage.length()) {
            return rawMessage.substring(pipeIdx + 1).trim();
        }
        return rawMessage.substring(GEMINI_STAGE_PREFIX.length()).trim();
    }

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
                        previous.isModelSelectedStatus,
                        previous.attemptIndex,
                        previous.totalAttempts,
                        previous.isFallbackAttempt
                );
            }
            return new TaskProgress(null, TaskProgress.INDETERMINATE_PERCENT, resolvedModel, false);
        }

        if (rawMessage.startsWith(MODEL_SELECTED_PREFIX)) {
            String modelId = rawMessage.substring(MODEL_SELECTED_PREFIX.length()).trim();
            if (!modelId.isEmpty()) {
                resolvedModel = modelId;
            }
            boolean sameModel = previous != null && Objects.equals(previous.selectedModelId, resolvedModel);
            int prevAttempt = sameModel ? previous.attemptIndex : 0;
            int prevTotal = sameModel ? previous.totalAttempts : 0;
            boolean prevFallback = sameModel && previous.isFallbackAttempt;
            return new TaskProgress(
                    null,
                    TaskProgress.INDETERMINATE_PERCENT,
                    resolvedModel,
                    true,
                    prevAttempt,
                    prevTotal,
                    prevFallback
            );
        }

        if (rawMessage.startsWith(GEMINI_STAGE_PREFIX)) {
            return parseGeminiStage(rawMessage, resolvedModel);
        }

        if (rawMessage.endsWith("%")) {
            int parsedPercent = parsePercentage(rawMessage);
            if (parsedPercent >= 0) {
                return new TaskProgress(null, parsedPercent, resolvedModel, false);
            }
        }

        return new TaskProgress(rawMessage, TaskProgress.INDETERMINATE_PERCENT, resolvedModel, false);
    }

    @NonNull
    private static TaskProgress parseGeminiStage(
            @NonNull String rawMessage,
            @Nullable String resolvedModel
    ) {
        int payloadStart = GEMINI_STAGE_PREFIX.length();
        int pipeIdx = rawMessage.indexOf('|', payloadStart);
        if (pipeIdx < 0) {
            String text = rawMessage.substring(payloadStart).trim();
            return new TaskProgress(text, TaskProgress.INDETERMINATE_PERCENT, resolvedModel, false);
        }
        String header = rawMessage.substring(payloadStart, pipeIdx).trim();
        String displayMsg = rawMessage.substring(pipeIdx + 1).trim();
        int slashIdx = header.indexOf('/');
        int attempt = 0;
        int total = 0;
        if (slashIdx > 0 && slashIdx < header.length() - 1) {
            attempt = parsePositiveIntOrZero(header.substring(0, slashIdx).trim());
            total = parsePositiveIntOrZero(header.substring(slashIdx + 1).trim());
        }
        boolean isFallback = attempt > 1;
        if (attempt == 1 && total == 1) {
            attempt = 0;
            total = 0;
        }
        return new TaskProgress(
                displayMsg,
                TaskProgress.INDETERMINATE_PERCENT,
                resolvedModel,
                false,
                attempt,
                total,
                isFallback
        );
    }

    private static int parsePositiveIntOrZero(@NonNull String token) {
        try {
            int value = Integer.parseInt(token);
            return Math.max(0, value);
        } catch (NumberFormatException ignored) {
            return 0;
        }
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
