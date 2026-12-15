package il.co.bensavit.beep.ui.adapter;

import androidx.annotation.NonNull;

/**
 * Unidirectional Data Flow (UDF) callback interface for user gestures originating from
 * transcription task cards. Decoupled from ViewModels and persistence entities.
 *
 * <p><b>Architecture Metadata:</b></p>
 * <ul>
 *   <li><b>Threading Model:</b> Main Thread / UI Event Callback Interface</li>
 *   <li><b>Singleton / Scope:</b> N/A (Interface contract)</li>
 *   <li><b>Architectural Role:</b> Presentation UI Event Callback Interface</li>
 *   <li><b>Statefulness:</b> Stateless Interface</li>
 * </ul>
 */
public interface TaskActionListener {
    void onTaskLongClicked(@NonNull TaskCardUiState item);
    void onPlayAudioRequested(@NonNull TaskCardUiState item);
    void onToggleSummaryRequested(@NonNull String taskKey);
    void onToggleTranscriptionRequested(@NonNull String taskKey);
    void onToggleCardExpandedRequested(@NonNull String taskKey);
    void onMinimizeOtherTasks(@NonNull String keepTaskKey);
    void onSetAllTasksMinimized(boolean minimize);
    void onCopyTextRequested(@NonNull String text);
    default void onPendingModelTaskClicked(@NonNull TaskCardUiState item) {}
}
