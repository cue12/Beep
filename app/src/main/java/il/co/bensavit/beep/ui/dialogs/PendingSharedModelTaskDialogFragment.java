package il.co.bensavit.beep.ui.dialogs;

import android.app.Dialog;
import android.content.Context;
import android.os.Bundle;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.fragment.app.DialogFragment;
import androidx.lifecycle.ViewModelProvider;

import com.google.android.material.dialog.MaterialAlertDialogBuilder;

import java.io.File;

import il.co.bensavit.beep.MainActivity;
import il.co.bensavit.beep.MainViewModel;
import il.co.bensavit.beep.R;
import il.co.bensavit.beep.SettingsViewModel;
import il.co.bensavit.beep.data.ModelRepository;
import il.co.bensavit.beep.single.LocalWhisper;
import il.co.bensavit.beep.ui.ModelPickerAndDownloader;
import il.co.bensavit.beep.utils.FileUtils;

/**
 * DialogFragment for prompting model selection or Gemini online mode when a shared task has a missing model.
 *
 * <p><b>Architecture Metadata:</b></p>
 * <ul>
 *   <li><b>Threading Model:</b> Main Thread (UI Thread)</li>
 *   <li><b>Singleton / Scope:</b> Not a Singleton (DialogFragment UI instance)</li>
 *   <li><b>Architectural Role:</b> Presentation View / Pending Task Dialog</li>
 *   <li><b>Statefulness:</b> Stateful (Manages dialog interaction state surviving configuration changes)</li>
 * </ul>
 */
public class PendingSharedModelTaskDialogFragment extends DialogFragment {

    private static final String ARG_TASK_KEY = "task_key";
    private static final String ARG_FILE_PATH = "file_path";

    public static PendingSharedModelTaskDialogFragment newInstance(@NonNull String taskKey, @NonNull File file) {
        PendingSharedModelTaskDialogFragment fragment = new PendingSharedModelTaskDialogFragment();
        Bundle args = new Bundle();
        args.putString(ARG_TASK_KEY, taskKey);
        args.putString(ARG_FILE_PATH, file.getAbsolutePath());
        fragment.setArguments(args);
        return fragment;
    }

    @NonNull
    @Override
    public Dialog onCreateDialog(@Nullable Bundle savedInstanceState) {
        Bundle args = requireArguments();
        String taskKey = args.getString(ARG_TASK_KEY, "");
        String filePath = args.getString(ARG_FILE_PATH, "");
        File file = new File(filePath);
        String fileName = file.getName();

        MainViewModel viewModel = new ViewModelProvider(requireActivity()).get(MainViewModel.class);
        SettingsViewModel settingsViewModel = new ViewModelProvider(requireActivity()).get(SettingsViewModel.class);

        boolean isNonAudio = FileUtils.isImageFile(fileName) || FileUtils.isTextFile(fileName);

        MaterialAlertDialogBuilder builder = new MaterialAlertDialogBuilder(requireContext())
                .setTitle(R.string.model_not_loaded_title)
                .setMessage(getString(R.string.model_not_loaded_message) + "\n\n" + fileName)
                .setPositiveButton(R.string.button_load_model, (dialog, which) -> {
                    if (isNonAudio) {
                        settingsViewModel.setGeminiSelected(true);
                        String geminiModel = settingsViewModel.getGeminiModelName();
                        if (!settingsViewModel.getGeminiApiKey().trim().isEmpty()) {
                            viewModel.startPendingModelTask(taskKey, file, geminiModel, true);
                        } else {
                            new GeminiConfigDialogFragment().show(getParentFragmentManager(), "GeminiConfig");
                        }
                        return;
                    }

                    if (getActivity() instanceof MainActivity activity) {
                        Context appContext = activity.getApplicationContext();
                        ModelPickerAndDownloader.show(activity, viewModel, settingsViewModel, null, new ModelPickerAndDownloader.OnModelLoadingListener() {
                            @Override
                            public void onLoadingStarted() {}

                            @Override
                            public void onLoadingFinished() {
                                boolean isGemini = settingsViewModel.isGeminiSelectedValue();
                                if (isGemini) {
                                    String geminiModel = settingsViewModel.getGeminiModelName();
                                    if (!settingsViewModel.getGeminiApiKey().trim().isEmpty()) {
                                        viewModel.startPendingModelTask(taskKey, file, geminiModel, true);
                                    } else {
                                        viewModel.showUserMessage(appContext.getString(R.string.gemini_key_required));
                                    }
                                } else {
                                    String currentModel = settingsViewModel.getCurrentModelName();
                                    if (LocalWhisper.INSTANCE.isInitialized() || ModelRepository.verifyModel(appContext, currentModel)) {
                                        viewModel.startPendingModelTask(taskKey, file, currentModel, false);
                                    } else {
                                        viewModel.showUserMessage(appContext.getString(R.string.model_not_loaded_message));
                                    }
                                }
                            }

                            @Override
                            public void onError(String message) {
                                viewModel.showUserMessage(message);
                            }
                        });
                    }
                })
                .setNegativeButton(R.string.button_cancel, null);

        String apiKey = settingsViewModel.getGeminiApiKey();
        if (apiKey != null && !apiKey.trim().isEmpty()) {
            builder.setNeutralButton(R.string.mode_online, (dialog, which) -> {
                settingsViewModel.setGeminiSelected(true);
                String geminiModel = settingsViewModel.getGeminiModelName();
                viewModel.startPendingModelTask(taskKey, file, geminiModel, true);
            });
        }

        return builder.create();
    }
}
