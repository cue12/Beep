package il.co.bensavit.beep.ui.dialogs;

import android.app.Dialog;
import android.os.Bundle;
import android.view.View;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.fragment.app.DialogFragment;
import androidx.lifecycle.ViewModelProvider;

import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.google.android.material.switchmaterial.SwitchMaterial;

import il.co.bensavit.beep.R;
import il.co.bensavit.beep.SettingsViewModel;
import il.co.bensavit.beep.data.SettingsManager;

/**
 * Modal DialogFragment for configuring task options (Summary generation, Vibration, Auto-copy, Task timeout).
 *
 * <p><b>Architecture Metadata:</b></p>
 * <ul>
 *   <li><b>Threading Model:</b> Main Thread (UI Thread)</li>
 *   <li><b>Singleton / Scope:</b> Not a Singleton (DialogFragment UI instance)</li>
 *   <li><b>Architectural Role:</b> Presentation View / Task Options Config Dialog</li>
 *   <li><b>Statefulness:</b> Stateful (Manages SwitchMaterial views and timeout selections)</li>
 * </ul>
 */
public class TranscriptionOptionsDialogFragment extends DialogFragment {

    private static final String KEY_SWITCH_STATE = "switch_summary_state";
    private static final String KEY_SWITCH_VIBRATION_STATE = "switch_vibration_state";
    private static final String KEY_SWITCH_SHIMMER_STATE = "switch_shimmer_state";
    private static final String KEY_SWITCH_AUTO_COPY_STATE = "switch_auto_copy_state";
    private static final String KEY_SWITCH_CONFIDENCE_COLORING_STATE = "switch_confidence_coloring_state";
    private static final String KEY_SELECTED_TIMEOUT = "selected_timeout";
    private static final String KEY_SHOW_TIMEOUT_PICKER = "show_timeout_picker";

    private static final int[] TIMEOUT_OPTIONS = new int[]{5, 10, 15, 30, 60, 0};

    private SettingsViewModel viewModel;
    private SwitchMaterial switchSummary;
    private SwitchMaterial switchVibration;
    private SwitchMaterial switchShimmer;
    private SwitchMaterial switchAutoCopy;
    private SwitchMaterial switchConfidenceColoring;
    private TextView textTimeoutSummary;
    private int selectedTimeoutMinutes;
    private Dialog activeTimeoutPickerDialog;

    @NonNull
    @Override
    public Dialog onCreateDialog(@Nullable Bundle savedInstanceState) {
        viewModel = new ViewModelProvider(requireActivity()).get(SettingsViewModel.class);

        View view = getLayoutInflater().inflate(R.layout.dialog_transcription_options, null);
        switchVibration = view.findViewById(R.id.switch_vibration);
        switchShimmer = view.findViewById(R.id.switch_shimmer);
        switchAutoCopy = view.findViewById(R.id.switch_auto_copy);
        switchConfidenceColoring = view.findViewById(R.id.switch_confidence_coloring);
        switchSummary = view.findViewById(R.id.switch_summary);
        textTimeoutSummary = view.findViewById(R.id.text_timeout_summary);
        View layoutTimeoutOption = view.findViewById(R.id.layout_timeout_option);

        view.findViewById(R.id.text_vibration_summary).setOnClickListener(v -> switchVibration.toggle());
        if (view.findViewById(R.id.text_shimmer_summary) != null && switchShimmer != null) {
            view.findViewById(R.id.text_shimmer_summary).setOnClickListener(v -> switchShimmer.toggle());
        }
        if (view.findViewById(R.id.text_auto_copy_summary) != null) {
            view.findViewById(R.id.text_auto_copy_summary).setOnClickListener(v -> switchAutoCopy.toggle());
        }
        if (view.findViewById(R.id.text_confidence_coloring_summary) != null && switchConfidenceColoring != null) {
            view.findViewById(R.id.text_confidence_coloring_summary).setOnClickListener(v -> switchConfidenceColoring.toggle());
        }
        view.findViewById(R.id.text_summary_summary).setOnClickListener(v -> switchSummary.toggle());

        boolean initialVibrationChecked = (savedInstanceState != null)
                ? savedInstanceState.getBoolean(KEY_SWITCH_VIBRATION_STATE, viewModel.isVibrationEnabled())
                : viewModel.isVibrationEnabled();
        switchVibration.setChecked(initialVibrationChecked);

        boolean initialShimmerChecked = (savedInstanceState != null)
                ? savedInstanceState.getBoolean(KEY_SWITCH_SHIMMER_STATE, viewModel.isShimmerEnabled())
                : viewModel.isShimmerEnabled();
        if (switchShimmer != null) {
            switchShimmer.setChecked(initialShimmerChecked);
        }

        boolean initialAutoCopyChecked = (savedInstanceState != null)
                ? savedInstanceState.getBoolean(KEY_SWITCH_AUTO_COPY_STATE, viewModel.isAutoCopyEnabled())
                : viewModel.isAutoCopyEnabled();
        if (switchAutoCopy != null) {
            switchAutoCopy.setChecked(initialAutoCopyChecked);
        }

        boolean initialConfidenceColoringChecked = (savedInstanceState != null)
                ? savedInstanceState.getBoolean(KEY_SWITCH_CONFIDENCE_COLORING_STATE, viewModel.isConfidenceColoringEnabled())
                : viewModel.isConfidenceColoringEnabled();
        if (switchConfidenceColoring != null) {
            switchConfidenceColoring.setChecked(initialConfidenceColoringChecked);
        }

        boolean initialChecked = (savedInstanceState != null)
                ? savedInstanceState.getBoolean(KEY_SWITCH_STATE, viewModel.isGeminiSummaryEnabled())
                : viewModel.isGeminiSummaryEnabled();
        switchSummary.setChecked(initialChecked);

        selectedTimeoutMinutes = (savedInstanceState != null)
                ? savedInstanceState.getInt(KEY_SELECTED_TIMEOUT, viewModel.getTranscriptionTimeoutMinutes())
                : viewModel.getTranscriptionTimeoutMinutes();

        updateTimeoutSummaryText();

        if (layoutTimeoutOption != null) {
            layoutTimeoutOption.setOnClickListener(v -> showTimeoutPickerDialog());
        }

        if (savedInstanceState != null && savedInstanceState.getBoolean(KEY_SHOW_TIMEOUT_PICKER, false)) {
            showTimeoutPickerDialog();
        }

        return new MaterialAlertDialogBuilder(requireContext())
                .setTitle(R.string.dialog_transcription_options_title)
                .setView(view)
                .setPositiveButton(R.string.button_ok, (dialog, which) -> {
                    viewModel.setGeminiSummaryEnabled(switchSummary.isChecked());
                    viewModel.setVibrationEnabled(switchVibration.isChecked());
                    if (switchShimmer != null) {
                        viewModel.setShimmerEnabled(switchShimmer.isChecked());
                    }
                    if (switchAutoCopy != null) {
                        viewModel.setAutoCopyEnabled(switchAutoCopy.isChecked());
                    }
                    if (switchConfidenceColoring != null) {
                        viewModel.setConfidenceColoringEnabled(switchConfidenceColoring.isChecked());
                    }
                    viewModel.setTranscriptionTimeoutMinutes(selectedTimeoutMinutes);
                })
                .setNegativeButton(R.string.button_cancel, null)
                .create();
    }

    private void updateTimeoutSummaryText() {
        if (textTimeoutSummary == null) return;
        String formattedDuration = formatTimeoutDuration(selectedTimeoutMinutes);
        textTimeoutSummary.setText(getString(R.string.option_timeout_summary, formattedDuration));
    }

    private String formatTimeoutDuration(int minutes) {
        if (minutes <= 0) {
            return getString(R.string.timeout_unlimited);
        } else if (minutes == SettingsManager.DEFAULT_TIMEOUT_MINUTES) {
            return getString(R.string.timeout_minutes_default, SettingsManager.DEFAULT_TIMEOUT_MINUTES);
        } else {
            return getString(R.string.timeout_minutes_format, minutes);
        }
    }

    private void showTimeoutPickerDialog() {
        if (!isAdded() || getContext() == null) return;

        CharSequence[] items = new CharSequence[TIMEOUT_OPTIONS.length];
        int selectedIndex = -1;

        for (int i = 0; i < TIMEOUT_OPTIONS.length; i++) {
            int val = TIMEOUT_OPTIONS[i];
            items[i] = formatTimeoutDuration(val);
            if (val == selectedTimeoutMinutes) {
                selectedIndex = i;
            }
        }

        activeTimeoutPickerDialog = new MaterialAlertDialogBuilder(requireContext())
                .setTitle(R.string.dialog_select_timeout_title)
                .setSingleChoiceItems(items, selectedIndex, (dialog, which) -> {
                    if (which >= 0 && which < TIMEOUT_OPTIONS.length) {
                        selectedTimeoutMinutes = TIMEOUT_OPTIONS[which];
                        updateTimeoutSummaryText();
                    }
                    activeTimeoutPickerDialog = null;
                    dialog.dismiss();
                })
                .setNegativeButton(R.string.button_cancel, (dialog, which) -> activeTimeoutPickerDialog = null)
                .setOnDismissListener(dialog -> activeTimeoutPickerDialog = null)
                .show();
    }

    @Override
    public void onSaveInstanceState(@NonNull Bundle outState) {
        super.onSaveInstanceState(outState);
        if (switchSummary != null) {
            outState.putBoolean(KEY_SWITCH_STATE, switchSummary.isChecked());
        }
        if (switchVibration != null) {
            outState.putBoolean(KEY_SWITCH_VIBRATION_STATE, switchVibration.isChecked());
        }
        if (switchShimmer != null) {
            outState.putBoolean(KEY_SWITCH_SHIMMER_STATE, switchShimmer.isChecked());
        }
        if (switchAutoCopy != null) {
            outState.putBoolean(KEY_SWITCH_AUTO_COPY_STATE, switchAutoCopy.isChecked());
        }
        if (switchConfidenceColoring != null) {
            outState.putBoolean(KEY_SWITCH_CONFIDENCE_COLORING_STATE, switchConfidenceColoring.isChecked());
        }
        outState.putInt(KEY_SELECTED_TIMEOUT, selectedTimeoutMinutes);
        outState.putBoolean(KEY_SHOW_TIMEOUT_PICKER, activeTimeoutPickerDialog != null && activeTimeoutPickerDialog.isShowing());
    }

    @Override
    public void onDestroyView() {
        if (activeTimeoutPickerDialog != null && activeTimeoutPickerDialog.isShowing()) {
            activeTimeoutPickerDialog.dismiss();
            activeTimeoutPickerDialog = null;
        }
        super.onDestroyView();
    }
}
