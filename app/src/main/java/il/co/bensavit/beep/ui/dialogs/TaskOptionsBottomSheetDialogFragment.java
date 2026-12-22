package il.co.bensavit.beep.ui.dialogs;

import android.os.Bundle;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import com.google.android.material.bottomsheet.BottomSheetDialogFragment;

import il.co.bensavit.beep.databinding.DialogTaskOptionsBottomSheetBinding;
import il.co.bensavit.beep.ui.adapter.TaskCardUiState;
import il.co.bensavit.beep.utils.FileUtils;

/**
 * Modal BottomSheetDialogFragment presenting contextual options for a task card.
 *
 * <p><b>Architecture Metadata:</b></p>
 * <ul>
 *   <li><b>Threading Model:</b> Main Thread (UI Thread)</li>
 *   <li><b>Singleton / Scope:</b> Not a Singleton (BottomSheetDialogFragment UI instance)</li>
 *   <li><b>Architectural Role:</b> Presentation View / Contextual Menu</li>
 *   <li><b>Statefulness:</b> Stateless view delegate (Receives immutable bundle args, emits events via FragmentResult)</li>
 *   <li><b>SSOT Compliance:</b> Holds zero task/repository domain state. Receives immutable parameters via Bundle arguments.</li>
 *   <li><b>SRP Compliance:</b> Responsible solely for rendering menu options and emitting user click selections. Zero business logic or file I/O.</li>
 *   <li><b>UDF Compliance:</b> Receives state snapshot down via newInstance args -> Emits menu action events up via FragmentResult.</li>
 * </ul>
 */
public class TaskOptionsBottomSheetDialogFragment extends BottomSheetDialogFragment {

    public static final String REQUEST_KEY = "request_key_task_options";
    public static final String RESULT_ACTION = "result_action";

    public static final String ACTION_COPY_TEXT = "action_copy_text";
    public static final String ACTION_PLAY_AUDIO = "action_play_audio";
    public static final String ACTION_TRANSLATE = "action_translate";
    public static final String ACTION_RESEND_TASK = "action_resend_task";
    public static final String ACTION_VIEW_LOG = "action_view_log";
    public static final String ACTION_RENAME_FILE = "action_rename_file";
    public static final String ACTION_REMOVE_TASK = "action_remove_task";

    public static final String ARG_TASK_KEY = "arg_task_key";
    public static final String ARG_FILE_NAME = "arg_file_name";
    public static final String ARG_FILE_PATH = "arg_file_path";
    public static final String ARG_IS_RUNNING = "arg_is_running";
    public static final String ARG_HAS_FILE = "arg_has_file";
    public static final String ARG_HAS_SUCCEEDED_RESULT = "arg_has_succeeded_result";

    private DialogTaskOptionsBottomSheetBinding binding;

    @NonNull
    public static TaskOptionsBottomSheetDialogFragment newInstance(@NonNull TaskCardUiState item) {
        TaskOptionsBottomSheetDialogFragment fragment = new TaskOptionsBottomSheetDialogFragment();
        Bundle args = new Bundle();
        args.putString(ARG_TASK_KEY, item.taskKey);
        args.putString(ARG_FILE_NAME, item.fileName);
        args.putString(ARG_FILE_PATH, item.file != null ? item.file.getAbsolutePath() : null);
        args.putBoolean(ARG_IS_RUNNING, item.isRunning());
        args.putBoolean(ARG_HAS_FILE, item.file != null);
        args.putBoolean(ARG_HAS_SUCCEEDED_RESULT, item.hasSucceededResult());
        fragment.setArguments(args);
        return fragment;
    }

    @Nullable
    @Override
    public View onCreateView(@NonNull LayoutInflater inflater, @Nullable ViewGroup container, @Nullable Bundle savedInstanceState) {
        binding = DialogTaskOptionsBottomSheetBinding.inflate(inflater, container, false);
        return binding.getRoot();
    }

    @Override
    public void onViewCreated(@NonNull View view, @Nullable Bundle savedInstanceState) {
        super.onViewCreated(view, savedInstanceState);

        Bundle args = getArguments();
        if (args != null) {
            String fileName = args.getString(ARG_FILE_NAME);
            if (fileName != null && !fileName.isEmpty()) {
                binding.textTaskSubtitle.setText(fileName);
                binding.textTaskSubtitle.setVisibility(View.VISIBLE);
            }

            boolean hasSucceeded = args.getBoolean(ARG_HAS_SUCCEEDED_RESULT);
            boolean hasFile = args.getBoolean(ARG_HAS_FILE);
            boolean isAudio = FileUtils.isAudioVideoFile(fileName);
            boolean isRunning = args.getBoolean(ARG_IS_RUNNING);

            if (!hasSucceeded) {
                binding.layoutOptionCopy.setVisibility(View.GONE);
                binding.layoutOptionTranslate.setVisibility(View.GONE);
            }
            if (!hasFile) {
                binding.layoutOptionPlay.setVisibility(View.GONE);
                binding.layoutOptionRename.setVisibility(View.GONE);
            } else if (!isAudio) {
                binding.layoutOptionPlay.setVisibility(View.GONE);
            }
            if (isRunning) {
                binding.layoutOptionRename.setVisibility(View.GONE);
                binding.layoutOptionResend.setVisibility(View.GONE);
            }
        }

        binding.layoutOptionCopy.setOnClickListener(v -> sendResultAndDismiss(ACTION_COPY_TEXT));
        binding.layoutOptionPlay.setOnClickListener(v -> sendResultAndDismiss(ACTION_PLAY_AUDIO));
        binding.layoutOptionTranslate.setOnClickListener(v -> sendResultAndDismiss(ACTION_TRANSLATE));
        binding.layoutOptionResend.setOnClickListener(v -> sendResultAndDismiss(ACTION_RESEND_TASK));
        binding.layoutOptionLog.setOnClickListener(v -> sendResultAndDismiss(ACTION_VIEW_LOG));
        binding.layoutOptionRename.setOnClickListener(v -> sendResultAndDismiss(ACTION_RENAME_FILE));
        binding.layoutOptionRemove.setOnClickListener(v -> sendResultAndDismiss(ACTION_REMOVE_TASK));
    }

    private void sendResultAndDismiss(@NonNull String action) {
        Bundle result = new Bundle();
        result.putString(RESULT_ACTION, action);
        Bundle args = getArguments();
        if (args != null) {
            result.putString(ARG_TASK_KEY, args.getString(ARG_TASK_KEY));
            result.putString(ARG_FILE_PATH, args.getString(ARG_FILE_PATH));
            result.putString(ARG_FILE_NAME, args.getString(ARG_FILE_NAME));
            result.putBoolean(ARG_IS_RUNNING, args.getBoolean(ARG_IS_RUNNING));
        }
        getParentFragmentManager().setFragmentResult(REQUEST_KEY, result);
        dismiss();
    }

    @Override
    public void onDestroyView() {
        super.onDestroyView();
        binding = null;
    }
}
