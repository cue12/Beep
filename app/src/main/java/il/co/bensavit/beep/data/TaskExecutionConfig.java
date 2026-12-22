package il.co.bensavit.beep.data;

import androidx.annotation.Keep;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import org.json.JSONException;
import org.json.JSONObject;

import java.util.Objects;

/**
 * Immutable value object holding every execution and completion parameter required for a
 * {@link TaskEntry} to run and finish independently of global {@link SettingsManager} state.
 *
 * <p><b>Architecture Metadata:</b></p>
 * <ul>
 *   <li><b>Threading Model:</b> Thread-Safe / Immutable Value Object</li>
 *   <li><b>Singleton / Scope:</b> Not a Singleton (Per-Task Snapshot)</li>
 *   <li><b>Architectural Role:</b> Data Layer / Self-Contained Task Configuration</li>
 *   <li><b>Statefulness:</b> Stateless (All fields final)</li>
 * </ul>
 */
@Keep
public final class TaskExecutionConfig {
    public static final String DEFAULT_LANGUAGE = "auto";
    public static final int DEFAULT_TIMEOUT_MINUTES = 10;

    public final boolean useGemini;
    @Nullable
    public final String requestedModelName;
    @NonNull
    public final String language;
    @Nullable
    public final String geminiApiKey;
    public final boolean includeSummary;
    public final int timeoutMinutes;
    public final boolean vibrateOnCompletion;
    public final boolean autoCopyOnCompletion;
    public final boolean confidenceColoringEnabled;

    public TaskExecutionConfig(
            boolean useGemini,
            @Nullable String requestedModelName,
            @Nullable String language,
            @Nullable String geminiApiKey,
            boolean includeSummary,
            int timeoutMinutes,
            boolean vibrateOnCompletion,
            boolean autoCopyOnCompletion
    ) {
        this(
                useGemini,
                requestedModelName,
                language,
                geminiApiKey,
                includeSummary,
                timeoutMinutes,
                vibrateOnCompletion,
                autoCopyOnCompletion,
                true
        );
    }

    public TaskExecutionConfig(
            boolean useGemini,
            @Nullable String requestedModelName,
            @Nullable String language,
            @Nullable String geminiApiKey,
            boolean includeSummary,
            int timeoutMinutes,
            boolean vibrateOnCompletion,
            boolean autoCopyOnCompletion,
            boolean confidenceColoringEnabled
    ) {
        this.useGemini = useGemini;
        this.requestedModelName = (requestedModelName != null && !requestedModelName.trim().isEmpty())
                ? requestedModelName.trim()
                : null;
        this.language = (language != null && !language.trim().isEmpty())
                ? language.trim()
                : DEFAULT_LANGUAGE;
        if (useGemini && geminiApiKey != null && !geminiApiKey.trim().isEmpty()) {
            this.geminiApiKey = geminiApiKey.trim();
        } else {
            this.geminiApiKey = null;
        }
        this.includeSummary = includeSummary;
        this.timeoutMinutes = Math.max(0, timeoutMinutes);
        this.vibrateOnCompletion = vibrateOnCompletion;
        this.autoCopyOnCompletion = autoCopyOnCompletion;
        this.confidenceColoringEnabled = confidenceColoringEnabled;
    }

    @NonNull
    public static TaskExecutionConfig fromSettings(
            @NonNull SettingsManager settings,
            boolean useGemini,
            @Nullable String modelOverride
    ) {
        String effectiveModel = (modelOverride != null && !modelOverride.trim().isEmpty())
                ? modelOverride.trim()
                : (useGemini ? settings.getGeminiModelName() : settings.getModelName());
        String apiKey = useGemini ? settings.getGeminiApiKey() : null;
        return new TaskExecutionConfig(
                useGemini,
                effectiveModel,
                settings.getLanguage(),
                apiKey,
                settings.isGeminiSummaryEnabled(),
                settings.getTranscriptionTimeoutMinutes(),
                settings.isVibrationEnabled(),
                settings.isAutoCopyEnabled(),
                settings.isConfidenceColoringEnabled()
        );
    }

    @NonNull
    public TaskExecutionConfig withoutApiKey() {
        if (this.geminiApiKey == null) {
            return this;
        }
        return new TaskExecutionConfig(
                useGemini,
                requestedModelName,
                language,
                null,
                includeSummary,
                timeoutMinutes,
                vibrateOnCompletion,
                autoCopyOnCompletion,
                confidenceColoringEnabled
        );
    }

    @NonNull
    public JSONObject toJson(boolean includeApiKey) throws JSONException {
        JSONObject obj = new JSONObject();
        obj.put("useGemini", useGemini);
        if (requestedModelName != null) {
            obj.put("requestedModelName", requestedModelName);
        }
        obj.put("language", language);
        if (includeApiKey && geminiApiKey != null && !geminiApiKey.isEmpty()) {
            obj.put("geminiApiKey", geminiApiKey);
        }
        obj.put("includeSummary", includeSummary);
        obj.put("timeoutMinutes", timeoutMinutes);
        obj.put("vibrateOnCompletion", vibrateOnCompletion);
        obj.put("autoCopyOnCompletion", autoCopyOnCompletion);
        obj.put("confidenceColoringEnabled", confidenceColoringEnabled);
        return obj;
    }

    @Nullable
    public static TaskExecutionConfig fromJson(@Nullable JSONObject json, @Nullable String fallbackModelName) {
        if (json == null) {
            return null;
        }
        boolean useGemini = json.optBoolean("useGemini", false);
        String requestedModel = json.has("requestedModelName") && !json.isNull("requestedModelName")
                ? json.optString("requestedModelName", null)
                : fallbackModelName;
        String language = json.has("language") && !json.isNull("language")
                ? json.optString("language", DEFAULT_LANGUAGE)
                : DEFAULT_LANGUAGE;
        String apiKey = json.has("geminiApiKey") && !json.isNull("geminiApiKey")
                ? json.optString("geminiApiKey", null)
                : null;
        boolean includeSummary = json.optBoolean("includeSummary", true);
        int timeoutMinutes = json.optInt("timeoutMinutes", SettingsManager.DEFAULT_TIMEOUT_MINUTES);
        boolean vibrateOnCompletion = json.optBoolean("vibrateOnCompletion", true);
        boolean autoCopyOnCompletion = json.optBoolean("autoCopyOnCompletion", false);
        boolean confidenceColoringEnabled = json.optBoolean("confidenceColoringEnabled", true);
        return new TaskExecutionConfig(
                useGemini,
                requestedModel,
                language,
                apiKey,
                includeSummary,
                timeoutMinutes,
                vibrateOnCompletion,
                autoCopyOnCompletion,
                confidenceColoringEnabled
        );
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (o == null || getClass() != o.getClass()) return false;
        TaskExecutionConfig that = (TaskExecutionConfig) o;
        return useGemini == that.useGemini
                && includeSummary == that.includeSummary
                && timeoutMinutes == that.timeoutMinutes
                && vibrateOnCompletion == that.vibrateOnCompletion
                && autoCopyOnCompletion == that.autoCopyOnCompletion
                && confidenceColoringEnabled == that.confidenceColoringEnabled
                && Objects.equals(requestedModelName, that.requestedModelName)
                && Objects.equals(language, that.language)
                && Objects.equals(geminiApiKey, that.geminiApiKey);
    }

    @Override
    public int hashCode() {
        return Objects.hash(
                useGemini,
                requestedModelName,
                language,
                geminiApiKey,
                includeSummary,
                timeoutMinutes,
                vibrateOnCompletion,
                autoCopyOnCompletion,
                confidenceColoringEnabled
        );
    }

    @NonNull
    @Override
    public String toString() {
        return "TaskExecutionConfig{"
                + "useGemini=" + useGemini
                + ", requestedModelName='" + requestedModelName + '\''
                + ", language='" + language + '\''
                + ", geminiApiKey=" + (geminiApiKey != null ? "[REDACTED]" : "null")
                + ", includeSummary=" + includeSummary
                + ", timeoutMinutes=" + timeoutMinutes
                + ", vibrateOnCompletion=" + vibrateOnCompletion
                + ", autoCopyOnCompletion=" + autoCopyOnCompletion
                + ", confidenceColoringEnabled=" + confidenceColoringEnabled
                + '}';
    }
}
