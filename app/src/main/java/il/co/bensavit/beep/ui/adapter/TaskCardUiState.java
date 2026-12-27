package il.co.bensavit.beep.ui.adapter;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.io.File;
import java.util.Objects;

import il.co.bensavit.beep.data.TaskStatus;

/**
 * Immutable presentation model representing the complete rendered state of a single
 * transcription task card. Excludes non-visual persistence metadata (such as WorkManager
 * work IDs) so non-UI mutations never trigger RecyclerView diffs or flicker.
 *
 * <p><b>Architecture Metadata:</b></p>
 * <ul>
 *   <li><b>Threading Model:</b> Thread-Safe / Immutable Data Object</li>
 *   <li><b>Singleton / Scope:</b> Not a Singleton (Per-item UI state snapshot)</li>
 *   <li><b>Architectural Role:</b> Presentation UI Model / Value Object</li>
 *   <li><b>Statefulness:</b> Immutable (Read-only value object)</li>
 * </ul>
 */
public final class TaskCardUiState {

    @NonNull
    public final String taskKey;
    @Nullable
    public final File file;
    @NonNull
    public final String fileName;
    @NonNull
    public final TaskStatus status;
    @Nullable
    public final String resolvedModelName;
    @Nullable
    public final String rawResultText;
    @NonNull
    public final TaskResultParser.ParsedTaskResult parsedResult;
    public final long elapsedTimeMs;
    public final long timestamp;
    public final boolean isSummaryExpanded;
    public final boolean isTranscriptionExpanded;
    @NonNull
    public final TaskProgress progress;
    @Nullable
    public final String taskLogs;
    public final long runStartTimeMs;

    public TaskCardUiState(
            @NonNull String taskKey,
            @Nullable File file,
            @NonNull String fileName,
            @NonNull TaskStatus status,
            @Nullable String resolvedModelName,
            @Nullable String rawResultText,
            @NonNull TaskResultParser.ParsedTaskResult parsedResult,
            long elapsedTimeMs,
            long timestamp,
            boolean isSummaryExpanded,
            boolean isTranscriptionExpanded,
            @NonNull TaskProgress progress
    ) {
        this(taskKey, file, fileName, status, resolvedModelName, rawResultText, parsedResult, elapsedTimeMs, timestamp, isSummaryExpanded, isTranscriptionExpanded, progress, null, 0L);
    }

    public TaskCardUiState(
            @NonNull String taskKey,
            @Nullable File file,
            @NonNull String fileName,
            @NonNull TaskStatus status,
            @Nullable String resolvedModelName,
            @Nullable String rawResultText,
            @NonNull TaskResultParser.ParsedTaskResult parsedResult,
            long elapsedTimeMs,
            long timestamp,
            boolean isSummaryExpanded,
            boolean isTranscriptionExpanded,
            @NonNull TaskProgress progress,
            @Nullable String taskLogs
    ) {
        this(taskKey, file, fileName, status, resolvedModelName, rawResultText, parsedResult, elapsedTimeMs, timestamp, isSummaryExpanded, isTranscriptionExpanded, progress, taskLogs, 0L);
    }

    public TaskCardUiState(
            @NonNull String taskKey,
            @Nullable File file,
            @NonNull String fileName,
            @NonNull TaskStatus status,
            @Nullable String resolvedModelName,
            @Nullable String rawResultText,
            @NonNull TaskResultParser.ParsedTaskResult parsedResult,
            long elapsedTimeMs,
            long timestamp,
            boolean isSummaryExpanded,
            boolean isTranscriptionExpanded,
            @NonNull TaskProgress progress,
            @Nullable String taskLogs,
            long runStartTimeMs
    ) {
        this.taskKey = taskKey;
        this.file = file;
        this.fileName = fileName;
        this.status = status;
        this.resolvedModelName = resolvedModelName;
        this.rawResultText = rawResultText;
        this.parsedResult = parsedResult;
        this.elapsedTimeMs = elapsedTimeMs;
        this.timestamp = timestamp;
        this.isSummaryExpanded = isSummaryExpanded;
        this.isTranscriptionExpanded = isTranscriptionExpanded;
        this.progress = progress;
        this.taskLogs = taskLogs;
        this.runStartTimeMs = Math.max(0L, runStartTimeMs);
    }

    public boolean isRunning() {
        return status == TaskStatus.RUNNING;
    }

    public boolean isModelMissing() {
        return status == TaskStatus.MODEL_MISSING;
    }

    public boolean hasSucceededResult() {
        return status == TaskStatus.SUCCEEDED && rawResultText != null && !rawResultText.isEmpty();
    }

    public boolean isCardExpanded() {
        return isSummaryExpanded || isTranscriptionExpanded;
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (o == null || getClass() != o.getClass()) return false;
        TaskCardUiState that = (TaskCardUiState) o;
        return elapsedTimeMs == that.elapsedTimeMs
                && timestamp == that.timestamp
                && runStartTimeMs == that.runStartTimeMs
                && isSummaryExpanded == that.isSummaryExpanded
                && isTranscriptionExpanded == that.isTranscriptionExpanded
                && Objects.equals(taskKey, that.taskKey)
                && Objects.equals(file, that.file)
                && Objects.equals(fileName, that.fileName)
                && status == that.status
                && Objects.equals(resolvedModelName, that.resolvedModelName)
                && Objects.equals(rawResultText, that.rawResultText)
                && Objects.equals(parsedResult, that.parsedResult)
                && Objects.equals(progress, that.progress)
                && Objects.equals(taskLogs, that.taskLogs);
    }

    @Override
    public int hashCode() {
        return Objects.hash(
                taskKey,
                file,
                fileName,
                status,
                resolvedModelName,
                rawResultText,
                parsedResult,
                elapsedTimeMs,
                timestamp,
                isSummaryExpanded,
                isTranscriptionExpanded,
                progress,
                taskLogs,
                runStartTimeMs
        );
    }
}
