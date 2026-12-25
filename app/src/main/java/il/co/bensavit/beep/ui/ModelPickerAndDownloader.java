package il.co.bensavit.beep.ui;

import android.view.View;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.app.AppCompatActivity;
import androidx.fragment.app.FragmentManager;

import com.google.android.material.dialog.MaterialAlertDialogBuilder;

import java.io.File;
import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

import il.co.bensavit.beep.MainActivity;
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

    public static final String ACTION_IMPORT_LOCAL_MODEL = "action_import_local_model";

    // Remote models that can be downloaded/selected
    private static final List<String> REMOTE_MODELS = ModelRepository.getRemoteModelNames();

    @Nullable
    private static WeakReference<AlertDialog> activeDialogRef;
    @Nullable
    private static WeakReference<AppCompatActivity> activeDialogActivityRef;

    private ModelPickerAndDownloader() {
        // Utility class
    }

    public static boolean isShowing(@Nullable AppCompatActivity activity) {
        AlertDialog dialog = activeDialogRef != null ? activeDialogRef.get() : null;
        AppCompatActivity dialogActivity = activeDialogActivityRef != null ? activeDialogActivityRef.get() : null;
        if (dialog == null || dialogActivity == null || dialogActivity.isFinishing() || dialogActivity.isDestroyed()) {
            return false;
        }
        if (activity != null && !dialogActivity.equals(activity)) {
            return false;
        }
        return dialog.isShowing();
    }

    public interface OnModelLoadingListener {
        void onLoadingStarted();

        void onLoadingFinished();

        void onError(String message);

        default void onModelReady(@NonNull String selectedModelName) {}

        default void onSetupCancelled() {}

        default void onGeminiConfigured() {}

        default void onImportLocalModelRequested() {}
    }

    public static void show(
            @NonNull AppCompatActivity activity,
            @NonNull MainViewModel viewModel,
            @NonNull SettingsViewModel settingsViewModel,
            @Nullable View anchorView,
            @Nullable OnModelLoadingListener listener
    ) {
        show(activity, viewModel, settingsViewModel, anchorView, true, listener);
    }

    public static void show(
            @NonNull AppCompatActivity activity,
            @NonNull MainViewModel viewModel,
            @NonNull SettingsViewModel settingsViewModel,
            @Nullable View anchorView,
            boolean applyToGlobalSettings,
            @Nullable OnModelLoadingListener listener
    ) {
        List<String> downloadedModels = getDownloadedModels(activity);

        ModelDownloadListAdapter adapter = new ModelDownloadListAdapter(
                activity, viewModel, REMOTE_MODELS, downloadedModels);

        final boolean[] actionHandled = new boolean[]{false};
        AlertDialog dialog = new MaterialAlertDialogBuilder(activity)
                .setTitle(R.string.dialog_download_model_title)
                .setAdapter(adapter, (d, which) -> {
                    if (actionHandled[0]) return;
                    actionHandled[0] = true;
                    String selection = adapter.getItem(which);
                    handleModelSelection(activity, viewModel, settingsViewModel, selection, applyToGlobalSettings, listener);
                })
                .setNeutralButton(R.string.action_configure_gemini, (d, which) -> {
                    if (actionHandled[0]) return;
                    actionHandled[0] = true;
                    showGeminiConfig(activity, applyToGlobalSettings, listener);
                })
                .setNegativeButton(R.string.button_cancel, (d, which) -> {
                    if (actionHandled[0]) return;
                    actionHandled[0] = true;
                    notifySetupCancelled(listener);
                })
                .setOnCancelListener(d -> {
                    if (actionHandled[0]) return;
                    actionHandled[0] = true;
                    notifySetupCancelled(listener);
                })
                .create();
        dialog.setOnDismissListener(d -> {
            if (activeDialogRef != null && Objects.equals(activeDialogRef.get(), dialog)) {
                activeDialogRef = null;
                activeDialogActivityRef = null;
            }
        });
        activeDialogRef = new WeakReference<>(dialog);
        activeDialogActivityRef = new WeakReference<>(activity);
        dialog.show();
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
            @NonNull AppCompatActivity activity,
            @NonNull MainViewModel viewModel,
            @NonNull SettingsViewModel settingsViewModel,
            String selection,
            boolean applyToGlobalSettings,
            @Nullable OnModelLoadingListener listener
    ) {
        if (applyToGlobalSettings
                && (viewModel.isOfflineTransactionOrShareEventActive() || settingsViewModel.isOfflineModelChangeLocked())) {
            viewModel.showUserMessage(activity.getString(R.string.cannot_change_offline_model_while_active));
            notifySetupCancelled(listener);
            return;
        }

        if (ACTION_IMPORT_LOCAL_MODEL.equals(selection)) {
            if (listener != null) {
                listener.onImportLocalModelRequested();
            }
            if (activity instanceof MainActivity mainActivity) {
                mainActivity.launchLocalModelPicker(applyToGlobalSettings, selectedModelName -> {
                    if (listener != null) {
                        listener.onModelReady(selectedModelName);
                    }
                });
            }
            return;
        }
        String currentLang = settingsViewModel.getLanguage();
        if (ModelUtils.isLanguageConflicting(activity, selection, currentLang)) {
            String modelDisplayName = ModelUtils.formatModelDisplayName(activity, selection);
            String errorMessage = activity.getString(R.string.error_language_model_conflict, modelDisplayName);
            viewModel.showUserMessage(errorMessage);
        }

        if (applyToGlobalSettings) {
            settingsViewModel.setGeminiSelected(false);
        }

        boolean isDownloaded = isModelDownloaded(activity, selection);

        if (!isDownloaded && listener != null) {
            listener.onLoadingStarted();
        }

        viewModel.loadLocalModel(selection, applyToGlobalSettings, (Boolean success) -> {
            if (listener != null) {
                if (Boolean.TRUE.equals(success) && selection != null) {
                    listener.onModelReady(selection);
                } else {
                    String modelName = selection != null ? selection : "";
                    listener.onError(activity.getString(R.string.error_loading_model, modelName));
                }
                listener.onLoadingFinished();
            }
        });
    }

    private static boolean isModelDownloaded(AppCompatActivity activity, String modelName) {
        return ModelRepository.verifyModel(activity, modelName);
    }

    private static void showGeminiConfig(
            @NonNull AppCompatActivity activity,
            boolean applyToGlobalSettings,
            @Nullable OnModelLoadingListener listener
    ) {
        FragmentManager fragmentManager = activity.getSupportFragmentManager();
        if (listener == null) {
            if (applyToGlobalSettings) {
                new GeminiConfigDialogFragment().show(fragmentManager, "GeminiConfig");
            } else {
                GeminiConfigDialogFragment.newInstance("model_picker_gemini_config_" + UUID.randomUUID(), false)
                        .show(fragmentManager, "GeminiConfig");
            }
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
        GeminiConfigDialogFragment.newInstance(requestKey, applyToGlobalSettings).show(fragmentManager, "GeminiConfig");
    }

    private static void notifySetupCancelled(OnModelLoadingListener listener) {
        if (listener != null) {
            listener.onSetupCancelled();
        }
    }
}
