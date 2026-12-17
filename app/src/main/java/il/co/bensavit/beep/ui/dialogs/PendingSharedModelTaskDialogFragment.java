package il.co.bensavit.beep.ui.dialogs;

import android.app.Dialog;
import android.content.Context;
import android.os.Bundle;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.fragment.app.DialogFragment;
import androidx.fragment.app.FragmentActivity;
import androidx.fragment.app.FragmentManager;
import androidx.lifecycle.ViewModelProvider;

import com.google.android.material.dialog.MaterialAlertDialogBuilder;

import java.io.File;
import java.util.UUID;

import il.co.bensavit.beep.MainActivity;
import il.co.bensavit.beep.MainViewModel;
import il.co.bensavit.beep.R;
import il.co.bensavit.beep.SettingsViewModel;
import il.co.bensavit.beep.data.ModelRepository;
import il.co.bensavit.beep.single.LocalWhisper;
import il.co.bensavit.beep.ui.ModelPickerAndDownloader;
import il.co.bensavit.beep.utils.FileUtils;

/**
 * DialogFragment for prompting card-scoped model selection or Gemini online mode when a shared
 * task has a missing model. Never mutates global mode/model defaults in {@link SettingsViewModel}.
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

        FragmentActivity hostActivity = requireActivity();
        MainViewModel viewModel = new ViewModelProvider(hostActivity).get(MainViewModel.class);
        SettingsViewModel settingsViewModel = new ViewModelProvider(hostActivity).get(SettingsViewModel.class);

        boolean isNonAudio = FileUtils.isImageFile(fileName) || FileUtils.isTextFile(fileName);

        MaterialAlertDialogBuilder builder = new MaterialAlertDialogBuilder(requireContext())
                .setTitle(R.string.model_not_loaded_title)
                .setMessage(getString(R.string.model_not_loaded_message) + "\n\n" + fileName)
                .setPositiveButton(R.string.button_load_model, (dialog, which) -> {
                    if (isNonAudio) {
                        String geminiModel = settingsViewModel.getGeminiModelName();
                        if (!settingsViewModel.getGeminiApiKey().trim().isEmpty()) {
                            viewModel.startPendingModelTask(taskKey, file, geminiModel, true);
                        } else {
                            FragmentManager fragmentManager = getParentFragmentManager();
                            String requestKey = "pending_non_audio_gemini_" + UUID.randomUUID();
                            fragmentManager.setFragmentResultListener(requestKey, hostActivity, (key, result) -> {
                                fragmentManager.clearFragmentResultListener(requestKey);
                                if (result.getBoolean(GeminiConfigDialogFragment.RESULT_SETUP_CONFIGURED)
                                        && !settingsViewModel.getGeminiApiKey().trim().isEmpty()) {
                                    viewModel.startPendingModelTask(taskKey, file, settingsViewModel.getGeminiModelName(), true);
                                }
                            });
                            GeminiConfigDialogFragment.newInstance(requestKey, false)
                                    .show(fragmentManager, "GeminiConfig");
                        }
                        return;
                    }

                    if (hostActivity instanceof MainActivity activity) {
                        Context appContext = activity.getApplicationContext();
                        ModelPickerAndDownloader.show(
                                activity,
                                viewModel,
                                settingsViewModel,
                                null,
                                false,
                                new ModelPickerAndDownloader.OnModelLoadingListener() {
                                    @Override
                                    public void onLoadingStarted() {}

                                    @Override
                                    public void onLoadingFinished() {}

                                    @Override
                                    public void onModelReady(@NonNull String selectedModelName) {
                                        if (ModelRepository.verifyModel(appContext, selectedModelName)
                                                || (LocalWhisper.INSTANCE.isInitialized()
                                                    && LocalWhisper.INSTANCE.getCurrentModelName() != null
                                                    && LocalWhisper.INSTANCE.getCurrentModelName().endsWith(selectedModelName))) {
                                            viewModel.startPendingModelTask(taskKey, file, selectedModelName, false);
                                        } else {
                                            viewModel.showUserMessage(appContext.getString(R.string.model_not_loaded_message));
                                        }
                                    }

                                    @Override
                                    public void onGeminiConfigured() {
                                        if (!settingsViewModel.getGeminiApiKey().trim().isEmpty()) {
                                            viewModel.startPendingModelTask(taskKey, file, settingsViewModel.getGeminiModelName(), true);
                                        } else {
                                            viewModel.showUserMessage(appContext.getString(R.string.gemini_key_required));
                                        }
                                    }

                                    @Override
                                    public void onError(String message) {
                                        viewModel.showUserMessage(message);
                                    }
                                }
                        );
                    }
                })
                .setNegativeButton(R.string.button_cancel, null);

        String apiKey = settingsViewModel.getGeminiApiKey();
        if (apiKey != null && !apiKey.trim().isEmpty()) {
            builder.setNeutralButton(R.string.mode_online, (dialog, which) -> {
                String geminiModel = settingsViewModel.getGeminiModelName();
                viewModel.startPendingModelTask(taskKey, file, geminiModel, true);
            });
        }

        return builder.create();
    }
}
