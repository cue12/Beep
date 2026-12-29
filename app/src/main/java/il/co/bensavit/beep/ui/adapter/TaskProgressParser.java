package il.co.bensavit.beep.ui.adapter;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.util.Objects;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import il.co.bensavit.beep.utils.TaskProgressProtocol;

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
        String normalizedModelName = TaskProgressProtocol.normalize(progressModelName);
        String resolvedModel = normalizedModelName != null
                ? normalizedModelName
                : (previous != null ? previous.selectedModelId : null);

        String normalizedMessage = TaskProgressProtocol.normalize(rawMessage);
        if (normalizedMessage == null) {
            if (previous != null) {
                return new TaskProgress(
                        previous.message,
                        previous.percent,
                        resolvedModel,
                        previous.isModelSelectedStatus,
                        previous.attemptIndex,
                        previous.totalAttempts,
                        previous.isFallbackAttempt,
                        previous.isFetchingModels
                );
            }
            return new TaskProgress(null, TaskProgress.INDETERMINATE_PERCENT, resolvedModel, false);
        }

        if (TaskProgressProtocol.isFetchingModelsPayload(normalizedMessage)) {
            String displayMsg = TaskProgressProtocol.extractDisplayMessage(normalizedMessage);
            return new TaskProgress(
                    displayMsg,
                    TaskProgress.INDETERMINATE_PERCENT,
                    resolvedModel,
                    false,
                    0,
                    0,
                    false,
                    true
            );
        }

        if (normalizedMessage.startsWith(TaskProgressProtocol.MODEL_SELECTED_PREFIX)) {
            int payloadStart = TaskProgressProtocol.MODEL_SELECTED_PREFIX.length();
            int pipeIdx = normalizedMessage.indexOf('|', payloadStart);
            String modelId = TaskProgressProtocol.extractSelectedModelId(normalizedMessage);
            if (modelId != null) {
                resolvedModel = modelId;
            }
            if (pipeIdx >= 0) {
                String attemptHeader = normalizedMessage.substring(pipeIdx + 1).trim();
                int[] attemptInfo = parseAttemptHeader(attemptHeader);
                int attempt = attemptInfo[0];
                int total = attemptInfo[1];
                boolean isFallback = attempt > 1 && total > 1;
                String preservedMessage = (isFallback && previous != null && !previous.isFetchingModels)
                        ? previous.message
                        : null;
                boolean isModelSelectedStatus =
                        !isFallback || preservedMessage == null || preservedMessage.isEmpty();
                return new TaskProgress(
                        preservedMessage,
                        TaskProgress.INDETERMINATE_PERCENT,
                        resolvedModel,
                        isModelSelectedStatus,
                        attempt,
                        total,
                        isFallback,
                        false
                );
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
                    prevFallback,
                    false
            );
        }

        if (normalizedMessage.startsWith(TaskProgressProtocol.GEMINI_STAGE_PREFIX)) {
            return parseGeminiStage(normalizedMessage, resolvedModel);
        }

        String displayMsg = TaskProgressProtocol.extractDisplayMessage(normalizedMessage);
        if (displayMsg != null && displayMsg.endsWith("%")) {
            int parsedPercent = parsePercentage(displayMsg);
            if (parsedPercent >= 0) {
                return new TaskProgress(null, parsedPercent, resolvedModel, false);
            }
        }

        return new TaskProgress(displayMsg, TaskProgress.INDETERMINATE_PERCENT, resolvedModel, false);
    }

    @NonNull
    private static TaskProgress parseGeminiStage(
            @NonNull String rawMessage,
            @Nullable String resolvedModel
    ) {
        int payloadStart = TaskProgressProtocol.GEMINI_STAGE_PREFIX.length();
        int pipeIdx = rawMessage.indexOf('|', payloadStart);
        String displayMsg = TaskProgressProtocol.extractDisplayMessage(rawMessage);
        if (pipeIdx < 0) {
            return new TaskProgress(displayMsg, TaskProgress.INDETERMINATE_PERCENT, resolvedModel, false);
        }
        String header = rawMessage.substring(payloadStart, pipeIdx).trim();
        int[] attemptInfo = parseAttemptHeader(header);
        int attempt = attemptInfo[0];
        int total = attemptInfo[1];
        boolean isFallback = attempt > 1 && total > 1;
        return new TaskProgress(
                displayMsg,
                TaskProgress.INDETERMINATE_PERCENT,
                resolvedModel,
                false,
                attempt,
                total,
                isFallback,
                false
        );
    }

    @NonNull
    private static int[] parseAttemptHeader(@NonNull String header) {
        int slashIdx = header.indexOf('/');
        int attempt = 0;
        int total = 0;
        if (slashIdx > 0 && slashIdx < header.length() - 1) {
            attempt = parsePositiveIntOrZero(header.substring(0, slashIdx).trim());
            total = parsePositiveIntOrZero(header.substring(slashIdx + 1).trim());
        }
        if (total > 0 && attempt > total) {
            total = attempt;
        }
        if (attempt <= 0 || total <= 1) {
            return new int[]{0, 0};
        }
        return new int[]{attempt, total};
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
