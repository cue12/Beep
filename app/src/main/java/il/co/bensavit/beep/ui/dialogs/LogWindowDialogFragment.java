package il.co.bensavit.beep.ui.dialogs;

import android.app.Dialog;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.View;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.fragment.app.DialogFragment;

import com.google.android.material.dialog.MaterialAlertDialogBuilder;

import il.co.bensavit.beep.R;
import il.co.bensavit.beep.data.TaskEntry;
import il.co.bensavit.beep.data.TaskRepository;
import il.co.bensavit.beep.utils.Logger;

/**
 * Modal DialogFragment displaying real-time system logs or task logs with clipboard copy and log clearing options.
 *
 * <p><b>Architecture Metadata:</b></p>
 * <ul>
 *   <li><b>Threading Model:</b> Main Thread (UI Thread)</li>
 *   <li><b>Singleton / Scope:</b> Not a Singleton (DialogFragment UI instance)</li>
 *   <li><b>Architectural Role:</b> Presentation View / System Log Window Dialog</li>
 *   <li><b>Statefulness:</b> Stateful (Manages TextView log display and clear listener)</li>
 * </ul>
 */
public class LogWindowDialogFragment extends DialogFragment {

    private static final String ARG_TASK_KEY = "arg_task_key";
    private static final String ARG_TASK_FILE_NAME = "arg_task_file_name";
    private static final String ARG_LOG_CONTENT = "arg_log_content";

    public interface OnLogClearedListener {
        void onLogCleared();
    }

    private OnLogClearedListener listener;
    private TextView textView;
    private String taskKey;
    private boolean isShowingNoLogsPlaceholder;

    private Logger.LogListener systemLogListener;
    private Logger.TaskLogListener taskLogListener;
    private final Handler mainHandler = new Handler(Looper.getMainLooper());

    public void setOnLogClearedListener(OnLogClearedListener listener) {
        this.listener = listener;
    }

    @NonNull
    public static LogWindowDialogFragment newInstanceForTask(
            @NonNull String taskKey,
            @NonNull String taskFileName,
            @Nullable String logContent
    ) {
        LogWindowDialogFragment fragment = new LogWindowDialogFragment();
        Bundle args = new Bundle();
        args.putString(ARG_TASK_KEY, taskKey);
        args.putString(ARG_TASK_FILE_NAME, taskFileName);
        args.putString(ARG_LOG_CONTENT, logContent);
        fragment.setArguments(args);
        return fragment;
    }

    @NonNull
    @Override
    public Dialog onCreateDialog(@Nullable Bundle savedInstanceState) {
        View view = getLayoutInflater().inflate(R.layout.dialog_log_window, null);
        textView = view.findViewById(R.id.text_logs);

        Bundle args = getArguments();
        taskKey = args != null ? args.getString(ARG_TASK_KEY) : null;
        String taskFileName = args != null ? args.getString(ARG_TASK_FILE_NAME) : null;
        String logContent = args != null ? args.getString(ARG_LOG_CONTENT) : null;

        String logsToDisplay;
        String title;
        if (taskKey != null && !taskKey.isEmpty()) {
            title = getString(R.string.dialog_task_log_title, taskFileName != null ? taskFileName : taskKey);
            TaskRepository repository = TaskRepository.getInstance(requireContext());
            TaskEntry taskEntry = repository.getTask(taskKey);
            String repoLogs = taskEntry != null ? taskEntry.taskLogs : null;
            String effectiveLogs = (repoLogs != null && !repoLogs.trim().isEmpty()) ? repoLogs : logContent;
            logsToDisplay = (effectiveLogs != null && !effectiveLogs.trim().isEmpty())
                    ? effectiveLogs
                    : getString(R.string.no_task_logs);
            isShowingNoLogsPlaceholder = logsToDisplay.equals(getString(R.string.no_task_logs));
        } else {
            title = getString(R.string.dialog_logs_title);
            logsToDisplay = Logger.getLogs();
            isShowingNoLogsPlaceholder = false;
        }

        if (textView != null) {
            textView.setText(logsToDisplay);
        }

        setupLiveLogListeners();

        return new MaterialAlertDialogBuilder(requireContext())
                .setTitle(title)
                .setView(view)
                .setPositiveButton(R.string.button_close, null)
                .setNeutralButton(R.string.button_clear, (dialog, which) -> {
                    if (taskKey != null && !taskKey.isEmpty()) {
                        TaskRepository.getInstance(requireContext()).clearTaskLog(taskKey);
                        isShowingNoLogsPlaceholder = true;
                        if (textView != null) {
                            textView.setText(R.string.no_task_logs);
                        }
                    } else {
                        Logger.clear();
                        isShowingNoLogsPlaceholder = false;
                        if (textView != null) {
                            textView.setText("");
                        }
                    }
                    if (listener != null) {
                        listener.onLogCleared();
                    }
                })
                .create();
    }

    private void setupLiveLogListeners() {
        if (taskKey != null && !taskKey.isEmpty()) {
            taskLogListener = (key, logLine) -> {
                if (taskKey.equals(key) && textView != null) {
                    mainHandler.post(() -> appendLogLine(logLine));
                }
            };
            Logger.addTaskLogListener(taskLogListener);
        } else {
            systemLogListener = logLine -> {
                if (textView != null) {
                    mainHandler.post(() -> appendLogLine(logLine));
                }
            };
            Logger.addListener(systemLogListener);
        }
    }

    private void appendLogLine(String logLine) {
        if (textView == null || logLine == null || !isAdded()) return;
        if (isShowingNoLogsPlaceholder) {
            textView.setText(logLine);
            isShowingNoLogsPlaceholder = false;
        } else {
            textView.append(logLine);
        }
    }

    @Override
    public void onDestroyView() {
        if (taskLogListener != null) {
            Logger.removeTaskLogListener(taskLogListener);
            taskLogListener = null;
        }
        if (systemLogListener != null) {
            Logger.removeListener(systemLogListener);
            systemLogListener = null;
        }
        textView = null;
        super.onDestroyView();
    }
}
