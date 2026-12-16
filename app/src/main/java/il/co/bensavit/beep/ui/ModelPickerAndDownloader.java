package il.co.bensavit.beep.ui;

import android.view.View;

import androidx.appcompat.app.AppCompatActivity;
import androidx.fragment.app.FragmentManager;

import com.google.android.material.dialog.MaterialAlertDialogBuilder;

import java.io.File;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;

import il.co.bensavit.beep.MainViewModel;
import il.co.bensavit.beep.R;
import il.co.bensavit.beep.SettingsViewModel;
import il.co.bensavit.beep.data.ModelRepository;
import il.co.bensavit.beep.ui.dialogs.GeminiConfigDialogFragment;
import il.co.bensavit.beep.utils.ModelUtils;
import il.co.bensavit.beep.utils.StorageUtils;

/**
 * Utility class for displaying and managing model selection and download dialogs.
 *
 * <p><b>Architecture Metadata:</b></p>
 * <ul>
 *   <li><b>Threading Model:</b> Main Thread (UI Thread)</li>
 *   <li><b>Singleton / Scope:</b> Not a Singleton / Utility Class (Static methods)</li>
 *   <li><b>Architectural Role:</b> Presentation View / Material Dialog Controller</li>
 *   <li><b>Statefulness:</b> Stateless Utility</li>
 * </ul>
 */
public final class ModelPickerAndDownloader {

    // Remote models that can be downloaded/selected
    private static final List<String> REMOTE_MODELS = ModelRepository.getRemoteModelNames();

    private ModelPickerAndDownloader() {
        // Utility class
    }

    public interface OnModelLoadingListener {
        void onLoadingStarted();

        void onLoadingFinished();

        void onError(String message);

        default void onSetupCancelled() {}

        default void onGeminiConfigured() {}
    }

    public static void show(
            AppCompatActivity activity,
            MainViewModel viewModel,
            SettingsViewModel settingsViewModel,
            View anchorView,
            OnModelLoadingListener listener
    ) {
        List<String> downloadedModels = getDownloadedModels(activity);

        ModelDownloadListAdapter adapter = new ModelDownloadListAdapter(
                activity, viewModel, REMOTE_MODELS, downloadedModels);

        new MaterialAlertDialogBuilder(activity)
                .setTitle(R.string.dialog_download_model_title)
                .setAdapter(adapter, (dialog, which) -> {
                    String selection = adapter.getItem(which);
                    handleModelSelection(activity, viewModel, settingsViewModel, selection, listener);
                })
                .setNeutralButton(R.string.action_configure_gemini, (dialog, which) -> showGeminiConfig(activity, listener))
                .setNegativeButton(R.string.button_cancel, (dialog, which) -> notifySetupCancelled(listener))
                .setOnCancelListener(dialog -> notifySetupCancelled(listener))
                .show();
    }

    private static List<String> getDownloadedModels(AppCompatActivity activity) {
        File modelsDir = StorageUtils.getModelsDir(activity);
        if (!modelsDir.exists()) {
            return new ArrayList<>();
        }
        String[] localFiles = modelsDir.list();
        return localFiles != null ? new ArrayList<>(Arrays.asList(localFiles)) : new ArrayList<>();
    }

    private static void handleModelSelection(
            AppCompatActivity activity,
            MainViewModel viewModel,
            SettingsViewModel settingsViewModel,
            String selection,
            OnModelLoadingListener listener
    ) {
        String currentLang = settingsViewModel.getLanguage();
        if (ModelUtils.isLanguageConflicting(activity, selection, currentLang)) {
            String modelDisplayName = ModelUtils.formatModelDisplayName(activity, selection);
            String errorMessage = activity.getString(R.string.error_language_model_conflict, modelDisplayName);
            viewModel.showUserMessage(errorMessage);
        }

        settingsViewModel.setGeminiSelected(false);

        boolean isDownloaded = isModelDownloaded(activity, selection);

        if (!isDownloaded && listener != null) {
            listener.onLoadingStarted();
        }

        viewModel.loadLocalModel(selection, () -> {
            if (listener != null) {
                listener.onLoadingFinished();
            }
        });
    }

    private static boolean isModelDownloaded(AppCompatActivity activity, String modelName) {
        return ModelRepository.verifyModel(activity, modelName);
    }

    private static void showGeminiConfig(AppCompatActivity activity, OnModelLoadingListener listener) {
        FragmentManager fragmentManager = activity.getSupportFragmentManager();
        if (listener == null) {
            new GeminiConfigDialogFragment().show(fragmentManager, "GeminiConfig");
            return;
        }

        String requestKey = "model_picker_gemini_config_" + UUID.randomUUID();
        fragmentManager.setFragmentResultListener(requestKey, activity, (key, result) -> {
            fragmentManager.clearFragmentResultListener(requestKey);
            if (result.getBoolean(GeminiConfigDialogFragment.RESULT_SETUP_CONFIGURED)) {
                listener.onGeminiConfigured();
            } else {
                listener.onSetupCancelled();
            }
        });
        GeminiConfigDialogFragment.newInstance(requestKey).show(fragmentManager, "GeminiConfig");
    }

    private static void notifySetupCancelled(OnModelLoadingListener listener) {
        if (listener != null) {
            listener.onSetupCancelled();
        }
    }
}
