package il.co.bensavit.beep.ui.dialogs;

import android.app.Dialog;
import android.os.Bundle;
import android.view.View;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.fragment.app.DialogFragment;

import com.google.android.material.dialog.MaterialAlertDialogBuilder;

import il.co.bensavit.beep.R;

/**
 * Modal DialogFragment rendering an indeterminate progress indicator during local model loading/switching.
 *
 * <p><b>Architecture Metadata:</b></p>
 * <ul>
 *   <li><b>Threading Model:</b> Main Thread (UI Thread) - Managed by host Activity</li>
 *   <li><b>Singleton / Scope:</b> Not a Singleton (DialogFragment UI instance)</li>
 *   <li><b>Architectural Role:</b> Presentation View / Modal Loading Dialog</li>
 *   <li><b>Statefulness:</b> Stateful (Manages dialog UI state)</li>
 * </ul>
 */
public class ModelLoadingDialogFragment extends DialogFragment {

    private static final String ARG_MODEL_NAME = "model_name";

    public static ModelLoadingDialogFragment newInstance(String modelName) {
        ModelLoadingDialogFragment fragment = new ModelLoadingDialogFragment();
        Bundle args = new Bundle();
        args.putString(ARG_MODEL_NAME, modelName);
        fragment.setArguments(args);
        return fragment;
    }

    @NonNull
    @Override
    public Dialog onCreateDialog(@Nullable Bundle savedInstanceState) {
        setCancelable(false);
        String modelName = getArguments() != null ? getArguments().getString(ARG_MODEL_NAME) : "";

        View view = getLayoutInflater().inflate(R.layout.dialog_model_loading, null);
        TextView tvMessage = view.findViewById(R.id.tv_loading_message);
        if (tvMessage != null) {
            if (modelName != null && !modelName.isEmpty()) {
                tvMessage.setText(getString(R.string.loading_model_into_memory, modelName));
            } else {
                tvMessage.setText(getString(R.string.please_wait_model_loading));
            }
        }

        return new MaterialAlertDialogBuilder(requireContext())
                .setTitle(getString(R.string.dialog_loading_model_title))
                .setView(view)
                .setCancelable(false)
                .create();
    }
}
