package il.co.bensavit.beep.ui.adapter;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

import il.co.bensavit.beep.data.TaskEntry;
import il.co.bensavit.beep.data.TaskStatus;
import il.co.bensavit.beep.utils.TaskProgressProtocol;

/**
 * Pure functional mapper transforming persistent {@link TaskEntry} lists, sort preferences,
 * and progress state into sorted immutable {@link TaskCardUiState} snapshots, plus granular
 * DiffUtil payload classification.
 *
 * <p><b>Architecture Metadata:</b></p>
 * <ul>
 *   <li><b>Threading Model:</b> Thread-Safe / Pure Functional Utility</li>
 *   <li><b>Singleton / Scope:</b> N/A (Utility Class)</li>
 *   <li><b>Architectural Role:</b> Presentation Mapper / UI State Projector</li>
 *   <li><b>Statefulness:</b> Stateless (Pure static functions)</li>
 * </ul>
 */
public final class TaskCardUiStateMapper {

    public static final String PAYLOAD_EXPANSION_CHANGED = "payload_expansion_changed";
    public static final String PAYLOAD_PROGRESS_CHANGED = "payload_progress_changed";
    public static final String PAYLOAD_CONTENT_CHANGED = "payload_content_changed";

    private TaskCardUiStateMapper() {}

    @NonNull
    public static List<TaskCardUiState> mapSortedList(
            @Nullable List<TaskEntry> entries,
            boolean newestFirst,
            @Nullable String defaultModelName
    ) {
        return mapSortedList(entries, newestFirst, null, defaultModelName, null);
    }

    @NonNull
    public static List<TaskCardUiState> mapSortedList(
            @Nullable List<TaskEntry> entries,
            boolean newestFirst,
            @Nullable Map<String, TaskProgress> progressMap,
            @Nullable String defaultModelName
    ) {
        return mapSortedList(entries, newestFirst, progressMap, defaultModelName, null);
    }

    @NonNull
    public static List<TaskCardUiState> mapSortedList(
            @Nullable List<TaskEntry> entries,
            boolean newestFirst,
            @Nullable String defaultModelName,
            @Nullable List<TaskCardUiState> previousItems
    ) {
        return mapSortedList(entries, newestFirst, null, defaultModelName, previousItems);
    }

    @NonNull
    public static List<TaskCardUiState> mapSortedList(
            @Nullable List<TaskEntry> entries,
            boolean newestFirst,
            @Nullable Map<String, TaskProgress> progressMap,
            @Nullable String defaultModelName,
            @Nullable List<TaskCardUiState> previousItems
    ) {
        if (entries == null || entries.isEmpty()) {
            return Collections.emptyList();
        }

        List<TaskEntry> sorted = new ArrayList<>(entries.size());
        for (TaskEntry entry : entries) {
            if (entry != null) {
                sorted.add(entry);
            }
        }
        sorted.sort((e1, e2) -> newestFirst
                ? Long.compare(e2.timestamp, e1.timestamp)
                : Long.compare(e1.timestamp, e2.timestamp));

        Map<String, TaskCardUiState> previousByKey = buildPreviousLookup(previousItems);

        List<TaskCardUiState> uiItems = new ArrayList<>(sorted.size());
        for (TaskEntry entry : sorted) {
            TaskCardUiState previousItem = previousByKey != null ? previousByKey.get(entry.taskKey) : null;
            uiItems.add(mapSingle(entry, progressMap, defaultModelName, previousItem));
        }
        return Collections.unmodifiableList(uiItems);
    }

    @Nullable
    private static Map<String, TaskCardUiState> buildPreviousLookup(
            @Nullable List<TaskCardUiState> previousItems
    ) {
        if (previousItems == null || previousItems.isEmpty()) {
            return null;
        }
        Map<String, TaskCardUiState> previousByKey = new HashMap<>(previousItems.size());
        for (TaskCardUiState prev : previousItems) {
            if (prev != null) {
                previousByKey.put(prev.taskKey, prev);
            }
        }
        return previousByKey;
    }

    @NonNull
    public static TaskCardUiState mapSingle(
            @NonNull TaskEntry entry,
            @Nullable String defaultModelName
    ) {
        return mapSingle(entry, null, defaultModelName, null);
    }

    @NonNull
    public static TaskCardUiState mapSingle(
            @NonNull TaskEntry entry,
            @Nullable Map<String, TaskProgress> progressMap,
            @Nullable String defaultModelName
    ) {
        return mapSingle(entry, progressMap, defaultModelName, null);
    }

    @NonNull
    public static TaskCardUiState mapSingle(
            @NonNull TaskEntry entry,
            @Nullable String defaultModelName,
            @Nullable TaskCardUiState previousItem
    ) {
        return mapSingle(entry, null, defaultModelName, previousItem);
    }

    @NonNull
    public static TaskCardUiState mapSingle(
            @NonNull TaskEntry entry,
            @Nullable Map<String, TaskProgress> progressMap,
            @Nullable String defaultModelName,
            @Nullable TaskCardUiState previousItem
    ) {
        boolean isRunning = entry.status == TaskStatus.RUNNING;
        TaskProgress liveProgress = isRunning && progressMap != null
                ? progressMap.get(entry.taskKey)
                : null;
        TaskProgress previousProgress = previousItem != null ? previousItem.progress : null;
        TaskProgress effectiveProgress = isRunning
                ? (liveProgress != null ? liveProgress : TaskProgressParser.parse(previousProgress, entry.progressMsg, entry.modelName))
                : TaskProgress.starting();

        String resolvedModel = resolveModelName(
                entry.modelName,
                effectiveProgress.selectedModelId,
                defaultModelName
        );

        boolean hasSucceededResult = entry.status == TaskStatus.SUCCEEDED
                && entry.resultText != null
                && !entry.resultText.isEmpty();

        TaskResultParser.ParsedTaskResult parsedResult;
        if (hasSucceededResult) {
            if (previousItem != null
                    && previousItem.status == TaskStatus.SUCCEEDED
                    && Objects.equals(previousItem.rawResultText, entry.resultText)) {
                parsedResult = previousItem.parsedResult;
            } else {
                parsedResult = TaskResultParser.parse(entry.resultText);
            }
        } else {
            parsedResult = TaskResultParser.ParsedTaskResult.EMPTY;
        }

        String fileName = entry.file != null ? entry.file.getName() : "";
        long effectiveElapsedTimeMs = isRunning ? 0L : entry.elapsedTimeMs;
        long effectiveRunStartTimeMs = isRunning ? entry.runStartTimeMs : 0L;
        boolean isSummaryExpanded = hasSucceededResult && entry.isSummaryExpanded;
        boolean isTranscriptionExpanded = hasSucceededResult && entry.isTranscriptionExpanded;

        if (previousItem != null
                && Objects.equals(previousItem.taskKey, entry.taskKey)
                && Objects.equals(previousItem.file, entry.file)
                && Objects.equals(previousItem.fileName, fileName)
                && previousItem.status == entry.status
                && Objects.equals(previousItem.resolvedModelName, resolvedModel)
                && Objects.equals(previousItem.rawResultText, entry.resultText)
                && Objects.equals(previousItem.parsedResult, parsedResult)
                && previousItem.elapsedTimeMs == effectiveElapsedTimeMs
                && previousItem.timestamp == entry.timestamp
                && previousItem.isSummaryExpanded == isSummaryExpanded
                && previousItem.isTranscriptionExpanded == isTranscriptionExpanded
                && Objects.equals(previousItem.progress, effectiveProgress)
                && Objects.equals(previousItem.taskLogs, entry.taskLogs)
                && previousItem.runStartTimeMs == effectiveRunStartTimeMs) {
            return previousItem;
        }

        return new TaskCardUiState(
                entry.taskKey,
                entry.file,
                fileName,
                entry.status,
                resolvedModel,
                entry.resultText,
                parsedResult,
                effectiveElapsedTimeMs,
                entry.timestamp,
                isSummaryExpanded,
                isTranscriptionExpanded,
                effectiveProgress,
                entry.taskLogs,
                effectiveRunStartTimeMs
        );
    }

    @Nullable
    public static String resolveModelName(
            @Nullable String entryModelName,
            @Nullable String liveSelectedModelId,
            @Nullable String defaultModelName
    ) {
        String normalizedLive = TaskProgressProtocol.normalize(liveSelectedModelId);
        String normalizedEntry = TaskProgressProtocol.normalize(entryModelName);
        if (isExplicitModelName(normalizedLive)) {
            return normalizedLive;
        }
        if (isExplicitModelName(normalizedEntry)) {
            return normalizedEntry;
        }
        if (normalizedEntry != null) {
            return "auto";
        }
        String normalizedDefault = TaskProgressProtocol.normalize(defaultModelName);
        if (normalizedDefault != null) {
            return "auto".equalsIgnoreCase(normalizedDefault) ? "auto" : normalizedDefault;
        }
        return normalizedLive != null ? "auto" : null;
    }

    private static boolean isExplicitModelName(@Nullable String name) {
        return name != null && !"auto".equalsIgnoreCase(name);
    }

    /**
     * Classifies the minimal visual update payload between two versions of the same task card.
     */
    @NonNull
    public static Object resolveChangePayload(
            @NonNull TaskCardUiState oldItem,
            @NonNull TaskCardUiState newItem
    ) {
        boolean contentEqual = Objects.equals(oldItem.file, newItem.file)
                && Objects.equals(oldItem.fileName, newItem.fileName)
                && oldItem.status == newItem.status
                && Objects.equals(oldItem.rawResultText, newItem.rawResultText)
                && Objects.equals(oldItem.parsedResult, newItem.parsedResult)
                && oldItem.elapsedTimeMs == newItem.elapsedTimeMs
                && oldItem.timestamp == newItem.timestamp
                && Objects.equals(oldItem.taskLogs, newItem.taskLogs);

        if (contentEqual
                && newItem.hasSucceededResult()
                && Objects.equals(oldItem.resolvedModelName, newItem.resolvedModelName)
                && Objects.equals(oldItem.progress, newItem.progress)
                && (oldItem.isSummaryExpanded != newItem.isSummaryExpanded
                || oldItem.isTranscriptionExpanded != newItem.isTranscriptionExpanded)) {
            return PAYLOAD_EXPANSION_CHANGED;
        }

        if (contentEqual
                && oldItem.status == TaskStatus.RUNNING
                && oldItem.isSummaryExpanded == newItem.isSummaryExpanded
                && oldItem.isTranscriptionExpanded == newItem.isTranscriptionExpanded) {
            return PAYLOAD_PROGRESS_CHANGED;
        }

        return PAYLOAD_CONTENT_CHANGED;
    }
}
