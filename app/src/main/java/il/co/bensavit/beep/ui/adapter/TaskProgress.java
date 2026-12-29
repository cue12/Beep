package il.co.bensavit.beep.ui.adapter;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.util.Objects;

/**
 * Immutable transient progress snapshot for an actively running transcription task.
 * Kept strictly in memory so live progress updates never mutate persistent task storage.
 *
 * <p><b>Architecture Metadata:</b></p>
 * <ul>
 *   <li><b>Threading Model:</b> Thread-Safe / Immutable Data Object</li>
 *   <li><b>Singleton / Scope:</b> Not a Singleton (Per-task immutable snapshot)</li>
 *   <li><b>Architectural Role:</b> Presentation UI Model / Transient Progress Value Object</li>
 *   <li><b>Statefulness:</b> Immutable (Read-only value object)</li>
 * </ul>
 */
public final class TaskProgress {

    public static final int INDETERMINATE_PERCENT = -1;

    private static final TaskProgress STARTING =
            new TaskProgress(null, INDETERMINATE_PERCENT, null, false, 0, 0, false, false);

    @Nullable
    public final String message;
    public final int percent;
    @Nullable
    public final String selectedModelId;
    public final boolean isModelSelectedStatus;
    public final int attemptIndex;
    public final int totalAttempts;
    public final boolean isFallbackAttempt;
    public final boolean isFetchingModels;

    public TaskProgress(
            @Nullable String message,
            int percent,
            @Nullable String selectedModelId,
            boolean isModelSelectedStatus
    ) {
        this(message, percent, selectedModelId, isModelSelectedStatus, 0, 0, false, false);
    }

    public TaskProgress(
            @Nullable String message,
            int percent,
            @Nullable String selectedModelId,
            boolean isModelSelectedStatus,
            int attemptIndex,
            int totalAttempts,
            boolean isFallbackAttempt,
            boolean isFetchingModels
    ) {
        this.message = message;
        this.percent = percent;
        this.selectedModelId = selectedModelId;
        this.isModelSelectedStatus = isModelSelectedStatus;
        this.attemptIndex = Math.max(0, attemptIndex);
        this.totalAttempts = Math.max(0, totalAttempts);
        this.isFallbackAttempt = isFallbackAttempt;
        this.isFetchingModels = isFetchingModels;
    }

    @NonNull
    public static TaskProgress starting() {
        return STARTING;
    }

    public boolean isIndeterminate() {
        return percent < 0;
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (o == null || getClass() != o.getClass()) return false;
        TaskProgress that = (TaskProgress) o;
        return percent == that.percent
                && isModelSelectedStatus == that.isModelSelectedStatus
                && attemptIndex == that.attemptIndex
                && totalAttempts == that.totalAttempts
                && isFallbackAttempt == that.isFallbackAttempt
                && isFetchingModels == that.isFetchingModels
                && Objects.equals(message, that.message)
                && Objects.equals(selectedModelId, that.selectedModelId);
    }

    @Override
    public int hashCode() {
        return Objects.hash(
                message,
                percent,
                selectedModelId,
                isModelSelectedStatus,
                attemptIndex,
                totalAttempts,
                isFallbackAttempt,
                isFetchingModels
        );
    }
}
