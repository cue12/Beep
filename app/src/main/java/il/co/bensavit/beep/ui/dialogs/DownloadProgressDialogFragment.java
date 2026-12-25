package il.co.bensavit.beep.ui.dialogs;

import android.app.Dialog;
import android.content.DialogInterface;
import android.os.Bundle;
import android.view.View;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.fragment.app.DialogFragment;
import androidx.lifecycle.ViewModelProvider;

import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.google.android.material.progressindicator.LinearProgressIndicator;

import il.co.bensavit.beep.MainViewModel;
import il.co.bensavit.beep.R;

/**
 * Modal DialogFragment rendering a progress indicator during model binary download.
 * Supports explicit cancellation or dismissing to run the download in the background.
 *
 * <p><b>Architecture Metadata:</b></p>
 * <ul>
 *   <li><b>Threading Model:</b> Main Thread (UI Thread) - Observes download progress LiveData</li>
 *   <li><b>Singleton / Scope:</b> Not a Singleton (DialogFragment UI instance)</li>
 *   <li><b>Architectural Role:</b> Presentation View / Download Progress Dialog</li>
 *   <li><b>Statefulness:</b> Stateful (Manages LinearProgressIndicator state)</li>
 * </ul>
 */
public class DownloadProgressDialogFragment extends DialogFragment {

    private static final String ARG_MODEL_NAME = "model_name";
    private LinearProgressIndicator progressIndicator;
    @Nullable
    private MainViewModel viewModel;
    private boolean actionHandled = false;

    public static DownloadProgressDialogFragment newInstance(String modelName) {
        DownloadProgressDialogFragment fragment = new DownloadProgressDialogFragment();
        Bundle args = new Bundle();
        args.putString(ARG_MODEL_NAME, modelName);
        fragment.setArguments(args);
        return fragment;
    }

    @Override
    public void onCancel(@NonNull DialogInterface dialog) {
        super.onCancel(dialog);
        if (!actionHandled && viewModel != null) {
            actionHandled = true;
            viewModel.dismissDownloadDialogToBackground();
        }
    }

    @NonNull
    @Override
    public Dialog onCreateDialog(@Nullable Bundle savedInstanceState) {
        setCancelable(true);
        String modelName = getArguments() != null ? getArguments().getString(ARG_MODEL_NAME) : "";
        viewModel = new ViewModelProvider(requireActivity()).get(MainViewModel.class);

        View view = getLayoutInflater().inflate(R.layout.dialog_download_progress, null);
        progressIndicator = view.findViewById(R.id.progress_indicator);

        viewModel.downloadProgress.observe(this, progress -> {
            if (progressIndicator != null && progress != null && progress >= 0) {
                progressIndicator.setProgress(progress);
            } else if (progress != null && progress < 0) {
                dismissAllowingStateLoss();
            }
        });

        viewModel.downloadingModelName.observe(this, downloadingName -> {
            if (downloadingName == null) {
                dismissAllowingStateLoss();
            }
        });

        return new MaterialAlertDialogBuilder(requireContext())
                .setTitle(getString(R.string.dialog_downloading_model_title))
                .setMessage(getString(R.string.downloading_model, modelName))
                .setView(view)
                .setPositiveButton(R.string.button_hide_download, (d, which) -> {
                    if (!actionHandled && viewModel != null) {
                        actionHandled = true;
                        viewModel.dismissDownloadDialogToBackground();
                    }
                })
                .setNegativeButton(R.string.button_cancel, (d, which) -> {
                    if (!actionHandled && viewModel != null) {
                        actionHandled = true;
                        viewModel.cancelDownload();
                    }
                })
                .create();
    }
}
