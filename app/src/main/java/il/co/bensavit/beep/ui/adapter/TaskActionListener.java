package il.co.bensavit.beep.ui.adapter;

import android.view.View;
import il.co.bensavit.beep.TranscriptionTaskViewModel;
import il.co.bensavit.beep.data.TaskEntry;

public interface TaskActionListener {
    void onTaskOptionsRequested(TaskEntry taskEntry, TranscriptionTaskViewModel taskViewModel);
    void onTaskRemoveRequested(TaskEntry taskEntry, TranscriptionTaskViewModel taskViewModel);
    void onShowSnackbar(String message, String actionText, View.OnClickListener actionListener);
    void onToggleAllStateChanged();
    void onMinimizeOtherTasks(String keepTaskKey);
    void onSetAllTasksMinimized(boolean minimize);
}
