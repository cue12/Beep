package il.co.bensavit.beep.ui.dialogs;

import android.app.Dialog;
import android.os.Bundle;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.fragment.app.DialogFragment;
import androidx.lifecycle.ViewModelProvider;

import com.google.android.material.dialog.MaterialAlertDialogBuilder;

import java.util.List;

import il.co.bensavit.beep.MainViewModel;
import il.co.bensavit.beep.R;
import il.co.bensavit.beep.SettingsViewModel;
import il.co.bensavit.beep.utils.AppLocaleManager;

/**
 * Modal DialogFragment allowing selection of application UI display language (App Locale).
 *
 * <p>Single Responsibility (SRP): Renders the single-choice dialog listing available UI languages
 * (System Default, English, Spanish, Hebrew, German, Dutch) and updates the {@link SettingsViewModel} on user selection.</p>
 */
public class UiLanguagePickerDialogFragment extends DialogFragment {

    public static final String TAG = "UiLanguagePickerDialog";

    @NonNull
    @Override
    public Dialog onCreateDialog(@Nullable Bundle savedInstanceState) {
        SettingsViewModel viewModel = new ViewModelProvider(requireActivity()).get(SettingsViewModel.class);
        MainViewModel mainViewModel = new ViewModelProvider(requireActivity()).get(MainViewModel.class);
        List<AppLocaleManager.AppLocale> supportedLocales = viewModel.getSupportedUiLocales(requireContext());

        String currentTag = viewModel.getUiLanguage();

        CharSequence[] items = new CharSequence[supportedLocales.size()];
        int selectedIndex = -1;

        for (int i = 0; i < supportedLocales.size(); i++) {
            AppLocaleManager.AppLocale locale = supportedLocales.get(i);
            items[i] = locale.getDisplayName();
            if (AppLocaleManager.matchesSelectableOption(locale.getTag(), currentTag)) {
                selectedIndex = i;
            }
        }

        return new MaterialAlertDialogBuilder(requireContext())
                .setTitle(R.string.dialog_ui_language_title)
                .setSingleChoiceItems(items, selectedIndex, (dialog, which) -> {
                    if (mainViewModel.isExecutionBusy() || viewModel.isConfigurationLocked()) {
                        mainViewModel.showUserMessage(getString(R.string.cannot_change_settings_while_transcribing));
                        dismiss();
                        return;
                    }
                    if (isAdded() && which >= 0 && which < supportedLocales.size()) {
                        AppLocaleManager.AppLocale selectedLocale = supportedLocales.get(which);
                        if (!AppLocaleManager.matchesSelectableOption(selectedLocale.getTag(), currentTag)) {
                            viewModel.setUiLanguage(selectedLocale.getTag());
                        }
                    }
                    dismiss();
                })
                .setNegativeButton(R.string.button_cancel, null)
                .create();
    }
}
