package il.co.bensavit.beep.utils;

import androidx.annotation.Nullable;

/**
 * Shared Single Source of Truth for structured task progress wire-protocol prefixes, tokens,
 * and stateless parsing helpers exchanged between background transcription producers and
 * UI/notification consumers.
 *
 * <p><b>Architecture Metadata:</b></p>
 * <ul>
 *   <li><b>Threading Model:</b> Thread-Safe / Immutable Constants &amp; Pure Static Helpers</li>
 *   <li><b>Singleton / Scope:</b> N/A (Static Utility)</li>
 *   <li><b>Architectural Role:</b> Utility / Progress Wire Protocol</li>
 *   <li><b>Statefulness:</b> Stateless</li>
 * </ul>
 */
public final class TaskProgressProtocol {

    public static final String MODEL_SELECTED_PREFIX = "MODEL_SELECTED:";
    public static final String GEMINI_STAGE_PREFIX = "GEMINI_STAGE:";
    public static final String FETCHING_MODELS_PREFIX = "FETCHING_MODELS:";
    public static final String FETCHING_MODELS_TOKEN = "FETCHING_MODELS";

    private TaskProgressProtocol() {}

    /**
     * Trims a raw progress payload and normalizes empty or whitespace-only values to {@code null}.
     */
    @Nullable
    public static String normalize(@Nullable String rawMessage) {
        if (rawMessage == null) {
            return null;
        }
        String trimmed = rawMessage.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }

    /**
     * Returns {@code true} when {@code rawMessage} is a structured model-fetching progress payload.
     */
    public static boolean isFetchingModelsPayload(@Nullable String rawMessage) {
        String normalized = normalize(rawMessage);
        return normalized != null
                && (normalized.equals(FETCHING_MODELS_TOKEN)
                        || normalized.startsWith(FETCHING_MODELS_PREFIX));
    }

    /**
     * Returns {@code true} when {@code rawMessage} is a structured model-selection progress payload.
     */
    public static boolean isModelSelectedPayload(@Nullable String rawMessage) {
        String normalized = normalize(rawMessage);
        return normalized != null && normalized.startsWith(MODEL_SELECTED_PREFIX);
    }

    /**
     * Extracts the model identifier from a {@code MODEL_SELECTED:<modelId>} or
     * {@code MODEL_SELECTED:<modelId>|<attempt>/<total>} progress payload.
     */
    @Nullable
    public static String extractSelectedModelId(@Nullable String rawMessage) {
        String normalized = normalize(rawMessage);
        if (normalized == null || !normalized.startsWith(MODEL_SELECTED_PREFIX)) {
            return null;
        }
        int payloadStart = MODEL_SELECTED_PREFIX.length();
        int pipeIdx = normalized.indexOf('|', payloadStart);
        String modelId = (pipeIdx >= 0
                ? normalized.substring(payloadStart, pipeIdx)
                : normalized.substring(payloadStart)).trim();
        return modelId.isEmpty() ? null : modelId;
    }

    /**
     * Strips any internal protocol prefix (such as {@code GEMINI_STAGE:2/4|} or
     * {@code FETCHING_MODELS:}) and returns a clean user-readable message for notifications
     * and per-task logs.
     */
    @Nullable
    public static String extractDisplayMessage(@Nullable String rawMessage) {
        String normalized = normalize(rawMessage);
        if (normalized == null) {
            return null;
        }
        if (normalized.startsWith(MODEL_SELECTED_PREFIX)) {
            String modelId = extractSelectedModelId(normalized);
            return modelId != null ? MODEL_SELECTED_PREFIX + modelId : null;
        }
        if (isFetchingModelsPayload(normalized)) {
            if (normalized.startsWith(FETCHING_MODELS_PREFIX)) {
                String display = normalized.substring(FETCHING_MODELS_PREFIX.length()).trim();
                return display.isEmpty() ? null : display;
            }
            return null;
        }
        if (!normalized.startsWith(GEMINI_STAGE_PREFIX)) {
            return normalized;
        }
        int pipeIdx = normalized.indexOf('|', GEMINI_STAGE_PREFIX.length());
        String display = (pipeIdx >= 0
                ? normalized.substring(pipeIdx + 1)
                : normalized.substring(GEMINI_STAGE_PREFIX.length())).trim();
        return display.isEmpty() ? null : display;
    }
}
