package il.co.bensavit.beep.ui.adapter;

import android.view.View;
import il.co.bensavit.beep.TranscriptionTaskViewModel;
import il.co.bensavit.beep.data.TaskEntry;

/**
 * Interface defining user action callbacks for transcription task cards.
 *
 * <p><b>Architecture Metadata:</b></p>
 * <ul>
 *   <li><b>Threading Model:</b> Main Thread / Thread-Safe Callback Interface</li>
 *   <li><b>Singleton / Scope:</b> N/A (Interface contract)</li>
 *   <li><b>Architectural Role:</b> UI Event Callback Interface</li>
 *   <li><b>Statefulness:</b> Stateless Interface</li>
 * </ul>
 */
public interface TaskActionListener {
    void onTaskOptionsRequested(TaskEntry taskEntry, TranscriptionTaskViewModel taskViewModel);
    void onTaskRemoveRequested(TaskEntry taskEntry, TranscriptionTaskViewModel taskViewModel);
    void onPlayAudioRequested(TaskEntry taskEntry);
    void onShowSnackbar(String message, String actionText, View.OnClickListener actionListener);
    void onToggleAllStateChanged();
    void onMinimizeOtherTasks(String keepTaskKey);
    void onSetAllTasksMinimized(boolean minimize);
}
