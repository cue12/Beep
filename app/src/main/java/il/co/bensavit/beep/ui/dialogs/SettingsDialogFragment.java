package il.co.bensavit.beep.ui.dialogs;

import android.app.Dialog;
import android.content.Context;
import android.os.Bundle;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.accessibility.AccessibilityEvent;

import android.widget.Switch;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.view.AccessibilityDelegateCompat;
import androidx.core.view.ViewCompat;
import androidx.core.view.accessibility.AccessibilityNodeInfoCompat;
import androidx.fragment.app.DialogFragment;
import androidx.fragment.app.FragmentManager;
import androidx.lifecycle.ViewModelProvider;

import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.google.android.material.materialswitch.MaterialSwitch;

import java.util.List;
import java.util.Objects;

import il.co.bensavit.beep.BuildConfig;
import il.co.bensavit.beep.MainViewModel;
import il.co.bensavit.beep.R;
import il.co.bensavit.beep.SettingsViewModel;
import il.co.bensavit.beep.data.ModelRepository;
import il.co.bensavit.beep.data.SettingsManager;
import il.co.bensavit.beep.databinding.DialogSettingsBinding;
import il.co.bensavit.beep.single.LocalWhisper;
import il.co.bensavit.beep.utils.AppLocaleManager;
import il.co.bensavit.beep.utils.ModelUtils;

/**
 * Full-screen Material 3 Settings Hub consolidating engine/model configuration,
 * transcription and output preferences, app appearance/language, and diagnostics/info.
 *
 * <p><b>Architecture Metadata:</b></p>
 * <ul>
 *   <li><b>Threading Model:</b> Main Thread (UI Thread)</li>
 *   <li><b>Singleton / Scope:</b> Not a Singleton (DialogFragment UI instance)</li>
 *   <li><b>Architectural Role:</b> Presentation View / Unified Settings Hub</li>
 *   <li><b>Statefulness:</b> Stateful (Observes SettingsViewModel &amp; MainViewModel SSOT LiveData)</li>
 * </ul>
 */
public class SettingsDialogFragment extends DialogFragment {

    public static final String TAG = "SettingsHub";

    private static final String KEY_SHOW_TIMEOUT_PICKER = "show_timeout_picker";
    private static final int[] TIMEOUT_OPTIONS = new int[]{5, 10, 15, 30, 60, 0};
    private static final float DISABLED_ROW_ALPHA = 0.45f;
    private static final float ENABLED_ROW_ALPHA = 1.0f;

    /**
     * Optional host callbacks delegated to {@link il.co.bensavit.beep.MainActivity} for flows
     * that require Activity-owned controllers (model picker with OpenDocument launcher, mode
     * switch orchestration, audio language dialog, tutorial prompt, and log window).
     */
    public interface SettingsHost {
        void onModeSwitchRequestedFromSettings(boolean isGemini);

        void onOfflineModelsRequestedFromSettings();

        void onAudioLanguageRequestedFromSettings();

        void onViewLogsRequestedFromSettings();

        void onStartTutorialRequestedFromSettings();
    }

    @Nullable
    private DialogSettingsBinding binding;
    private SettingsViewModel settingsViewModel;
    private MainViewModel mainViewModel;
    @Nullable
    private Dialog activeTimeoutPickerDialog;
    private boolean isUpdatingUi = false;
    private boolean pendingRestoreTimeoutPicker = false;

    @Override
    public void onCreate(@Nullable Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setStyle(DialogFragment.STYLE_NORMAL, R.style.ThemeOverlay_Beep_FullScreenDialog);
    }

    @Nullable
    @Override
    public View onCreateView(
            @NonNull LayoutInflater inflater,
            @Nullable ViewGroup container,
            @Nullable Bundle savedInstanceState
    ) {
        binding = DialogSettingsBinding.inflate(inflater, container, false);
        return binding.getRoot();
    }

    @Override
    public void onViewCreated(@NonNull View view, @Nullable Bundle savedInstanceState) {
        super.onViewCreated(view, savedInstanceState);
        if (binding == null) {
            return;
        }

        settingsViewModel = new ViewModelProvider(requireActivity()).get(SettingsViewModel.class);
        mainViewModel = new ViewModelProvider(requireActivity()).get(MainViewModel.class);

        binding.toolbarSettings.setNavigationOnClickListener(v -> dismissAllowingStateLoss());
        binding.textAboutSummary.setText(getString(R.string.settings_version_format, BuildConfig.VERSION_NAME));

        pendingRestoreTimeoutPicker = savedInstanceState != null
                && savedInstanceState.getBoolean(KEY_SHOW_TIMEOUT_PICKER, false);
    }

    @Override
    public void onViewStateRestored(@Nullable Bundle savedInstanceState) {
        super.onViewStateRestored(savedInstanceState);
        if (binding == null) {
            return;
        }
        setupClickListeners();
        setupSwitchListeners();
        observeViewModels();
    }

    @Override
    public void onStart() {
        super.onStart();
        Dialog dialog = getDialog();
        if (dialog != null) {
            Window window = dialog.getWindow();
            if (window != null) {
                window.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT);
            }
        }
        if (pendingRestoreTimeoutPicker) {
            pendingRestoreTimeoutPicker = false;
            showTimeoutPickerDialog();
        }
    }

    @Override
    public void onResume() {
        super.onResume();
        refreshDynamicSummaries();
    }

    private void setupClickListeners() {
        if (binding == null) return;

        binding.engineSection.toggleModeGroup.addOnButtonCheckedListener((group, checkedId, isChecked) -> {
            if (!isChecked || isUpdatingUi) {
                return;
            }
            boolean isOnline = checkedId == R.id.button_mode_online;
            if (settingsViewModel.isGeminiSelectedValue() == isOnline) {
                return;
            }
            SettingsHost host = getSettingsHost();
            if (host != null) {
                host.onModeSwitchRequestedFromSettings(isOnline);
            } else {
                settingsViewModel.setGeminiSelected(isOnline);
            }
        });

        binding.engineSection.rowOfflineModel.setOnClickListener(v -> {
            SettingsHost host = getSettingsHost();
            if (host != null) {
                host.onOfflineModelsRequestedFromSettings();
            }
        });

        binding.engineSection.rowAudioLanguage.setOnClickListener(v -> {
            SettingsHost host = getSettingsHost();
            if (host != null) {
                host.onAudioLanguageRequestedFromSettings();
            }
        });

        binding.engineSection.rowGeminiApiKey.setOnClickListener(v -> {
            GeminiConfigDialogFragment dialog = new GeminiConfigDialogFragment();
            Bundle args = new Bundle();
            args.putBoolean(GeminiConfigDialogFragment.ARG_SWITCH_TO_GEMINI_MODE, false);
            dialog.setArguments(args);
            showChildDialog(dialog, "GeminiConfig");
        });

        binding.engineSection.rowGeminiModel.setOnClickListener(v ->
                showChildDialog(new ChooseGeminiModelDialogFragment(), "ChooseGeminiModel"));

        binding.layoutTimeoutOption.setOnClickListener(v -> showTimeoutPickerDialog());

        binding.rowAppLanguage.setOnClickListener(v -> {
            if (mainViewModel.isExecutionBusy() || settingsViewModel.isConfigurationLocked()) {
                mainViewModel.showUserMessage(getString(R.string.cannot_change_settings_while_transcribing));
                return;
            }
            showChildDialog(new UiLanguagePickerDialogFragment(), UiLanguagePickerDialogFragment.TAG);
        });

        binding.rowViewLogs.setOnClickListener(v -> {
            SettingsHost host = getSettingsHost();
            if (host != null) {
                host.onViewLogsRequestedFromSettings();
            } else {
                showChildDialog(new LogWindowDialogFragment(), "Logs");
            }
        });

        binding.rowAppTutorial.setOnClickListener(v -> {
            if (mainViewModel.isExecutionBusy() || settingsViewModel.isConfigurationLocked()) {
                mainViewModel.showUserMessage(getString(R.string.cannot_change_settings_while_transcribing));
                return;
            }
            SettingsHost host = getSettingsHost();
            dismissAllowingStateLoss();
            if (host != null) {
                host.onStartTutorialRequestedFromSettings();
            } else {
                settingsViewModel.setTutorialShown(false);
            }
        });

        binding.rowAbout.setOnClickListener(v ->
                showChildDialog(new AboutDialogFragment(), "About"));
    }

    private void showChildDialog(@NonNull DialogFragment dialog, @NonNull String tag) {
        if (!isAdded()) {
            return;
        }
        FragmentManager fm = getParentFragmentManager();
        if (fm.isStateSaved()) {
            return;
        }
        fm.executePendingTransactions();
        if (!isAdded() || fm.isStateSaved() || fm.findFragmentByTag(tag) != null) {
            return;
        }
        dialog.showNow(fm, tag);
    }

    private void setupSwitchListeners() {
        final DialogSettingsBinding b = binding;
        if (b == null) return;

        bindSwitchRowAccessibility(b.engineSection.rowSummary, b.engineSection.switchSummary);
        b.engineSection.rowSummary.setOnClickListener(v -> b.engineSection.switchSummary.toggle());
        b.engineSection.switchSummary.setOnCheckedChangeListener((buttonView, checked) -> {
            if (!isUpdatingUi) {
                settingsViewModel.setGeminiSummaryEnabled(checked);
            }
        });

        bindSwitchRowAccessibility(b.rowAutoCopy, b.switchAutoCopy);
        b.rowAutoCopy.setOnClickListener(v -> b.switchAutoCopy.toggle());
        b.switchAutoCopy.setOnCheckedChangeListener((buttonView, checked) -> {
            if (!isUpdatingUi) {
                settingsViewModel.setAutoCopyEnabled(checked);
            }
        });

        bindSwitchRowAccessibility(b.rowVibration, b.switchVibration);
        b.rowVibration.setOnClickListener(v -> b.switchVibration.toggle());
        b.switchVibration.setOnCheckedChangeListener((buttonView, checked) -> {
            if (!isUpdatingUi) {
                settingsViewModel.setVibrationEnabled(checked);
            }
        });

        bindSwitchRowAccessibility(b.rowConfidenceColoring, b.switchConfidenceColoring);
        b.rowConfidenceColoring.setOnClickListener(v -> b.switchConfidenceColoring.toggle());
        b.switchConfidenceColoring.setOnCheckedChangeListener((buttonView, checked) -> {
            if (!isUpdatingUi) {
                settingsViewModel.setConfidenceColoringEnabled(checked);
            }
        });

        bindSwitchRowAccessibility(b.rowShimmer, b.switchShimmer);
        b.rowShimmer.setOnClickListener(v -> b.switchShimmer.toggle());
        b.switchShimmer.setOnCheckedChangeListener((buttonView, checked) -> {
            if (!isUpdatingUi) {
                settingsViewModel.setShimmerEnabled(checked);
            }
        });
    }

    private void bindSwitchRowAccessibility(@NonNull View row, @NonNull MaterialSwitch sw) {
        ViewCompat.setAccessibilityDelegate(row, new AccessibilityDelegateCompat() {
            @Override
            public void onInitializeAccessibilityNodeInfo(
                    @NonNull View host,
                    @NonNull AccessibilityNodeInfoCompat info
            ) {
                super.onInitializeAccessibilityNodeInfo(host, info);
                info.setClassName(Switch.class.getName());
                info.setCheckable(true);
                info.setChecked(sw.isChecked());
            }

            @Override
            public void onInitializeAccessibilityEvent(
                    @NonNull View host,
                    @NonNull AccessibilityEvent event
            ) {
                super.onInitializeAccessibilityEvent(host, event);
                event.setClassName(Switch.class.getName());
                event.setChecked(sw.isChecked());
            }
        });
    }

    private void observeViewModels() {
        settingsViewModel.isGeminiSelected.observe(getViewLifecycleOwner(), selected -> {
            updateModeToggleUi(Boolean.TRUE.equals(selected));
            updateOfflineModelSummary();
        });

        settingsViewModel.currentModelName.observe(getViewLifecycleOwner(), modelName -> updateOfflineModelSummary());
        settingsViewModel.isBareState.observe(getViewLifecycleOwner(), isBare -> {
            updateOfflineModelSummary();
            updateGeminiApiKeySummary();
        });
        settingsViewModel.isGeminiKeyConfigured.observe(getViewLifecycleOwner(), configured -> updateGeminiApiKeySummary());
        settingsViewModel.geminiModelName.observe(getViewLifecycleOwner(), modelName -> updateGeminiModelSummary());
        settingsViewModel.language.observe(getViewLifecycleOwner(), languageCode -> updateAudioLanguageSummary());
        settingsViewModel.uiLanguage.observe(getViewLifecycleOwner(), uiLang -> updateAppLanguageSummary());

        settingsViewModel.isGeminiSummaryEnabled.observe(getViewLifecycleOwner(), enabled -> {
            if (binding == null) return;
            setSwitchCheckedQuietly(binding.engineSection.switchSummary, Boolean.TRUE.equals(enabled));
        });

        settingsViewModel.isAutoCopyEnabledLiveData.observe(getViewLifecycleOwner(), enabled -> {
            if (binding == null) return;
            setSwitchCheckedQuietly(binding.switchAutoCopy, Boolean.TRUE.equals(enabled));
        });

        settingsViewModel.isVibrationEnabledLiveData.observe(getViewLifecycleOwner(), enabled -> {
            if (binding == null) return;
            setSwitchCheckedQuietly(binding.switchVibration, Boolean.TRUE.equals(enabled));
        });

        settingsViewModel.isConfidenceColoringEnabledLiveData.observe(getViewLifecycleOwner(), enabled -> {
            if (binding == null) return;
            setSwitchCheckedQuietly(binding.switchConfidenceColoring, Boolean.TRUE.equals(enabled));
        });

        settingsViewModel.isShimmerEnabledLiveData.observe(getViewLifecycleOwner(), enabled -> {
            if (binding == null) return;
            setSwitchCheckedQuietly(binding.switchShimmer, Boolean.TRUE.equals(enabled));
        });

        settingsViewModel.transcriptionTimeoutMinutes.observe(getViewLifecycleOwner(), minutes ->
                updateTimeoutSummary(minutes != null ? minutes : SettingsManager.DEFAULT_TIMEOUT_MINUTES));

        mainViewModel.isExecutionBusy.observe(getViewLifecycleOwner(), busy ->
                updateBusyLockedRows(Boolean.TRUE.equals(busy)));
    }

    private void refreshDynamicSummaries() {
        if (binding == null || settingsViewModel == null || mainViewModel == null) {
            return;
        }
        updateModeToggleUi(settingsViewModel.isGeminiSelectedValue());
        updateOfflineModelSummary();
        updateAudioLanguageSummary();
        updateGeminiApiKeySummary();
        updateGeminiModelSummary();
        updateTimeoutSummary(settingsViewModel.getTranscriptionTimeoutMinutes());
        updateAppLanguageSummary();
        updateBusyLockedRows(mainViewModel.isExecutionBusy());
    }

    private void setSwitchCheckedQuietly(@NonNull MaterialSwitch sw, boolean checked) {
        if (sw.isChecked() == checked) {
            return;
        }
        isUpdatingUi = true;
        try {
            sw.setChecked(checked);
        } finally {
            isUpdatingUi = false;
        }
    }

    private void updateModeToggleUi(boolean isOnline) {
        if (binding == null) return;
        int targetId = isOnline ? R.id.button_mode_online : R.id.button_mode_offline;
        if (binding.engineSection.toggleModeGroup.getCheckedButtonId() != targetId) {
            isUpdatingUi = true;
            try {
                binding.engineSection.toggleModeGroup.check(targetId);
            } finally {
                isUpdatingUi = false;
            }
        }
        binding.engineSection.textModeSummary.setText(
                isOnline ? R.string.settings_mode_online_summary : R.string.settings_mode_offline_summary
        );
    }

    private void updateOfflineModelSummary() {
        if (binding == null || !isAdded()) return;
        Context context = requireContext();
        String rawModelName = settingsViewModel.getCurrentModelName();
        String displayName = ModelUtils.formatModelDisplayName(context, rawModelName);
        if (displayName.isEmpty()) {
            binding.engineSection.textOfflineModelSummary.setText(R.string.model_none_loaded);
            return;
        }
        boolean verifiedOnDisk = rawModelName != null
                && !rawModelName.trim().isEmpty()
                && ModelRepository.verifyModel(context, rawModelName);
        String loadedNativeModel = LocalWhisper.INSTANCE.getCurrentModelName();
        boolean loadedInNative = LocalWhisper.INSTANCE.isInitialized()
                && (rawModelName == null || (loadedNativeModel != null && loadedNativeModel.endsWith(rawModelName)));
        boolean isReady = verifiedOnDisk || loadedInNative;
        String status = getString(isReady ? R.string.model_status_loaded : R.string.model_status_not_loaded);
        binding.engineSection.textOfflineModelSummary.setText(
                getString(R.string.model_status_with_size, displayName, status)
        );
    }

    private void updateAudioLanguageSummary() {
        if (binding == null || !isAdded()) return;
        String[] languages = getResources().getStringArray(R.array.languages);
        if (languages.length > 0) {
            languages[0] = getString(R.string.default_language);
        }
        String[] languageCodes = getResources().getStringArray(R.array.language_codes);
        String rawCode = settingsViewModel.getLanguage();
        String currentCode = (rawCode == null || rawCode.trim().isEmpty()) ? "auto" : rawCode;
        String resolvedName = getString(R.string.default_language);
        for (int i = 0; i < languageCodes.length && i < languages.length; i++) {
            if (languageCodes[i].equalsIgnoreCase(currentCode)) {
                resolvedName = languages[i];
                break;
            }
        }
        binding.engineSection.textAudioLanguageSummary.setText(resolvedName);
    }

    private void updateGeminiApiKeySummary() {
        if (binding == null || !isAdded()) return;
        boolean hasKey = !settingsViewModel.getGeminiApiKey().trim().isEmpty();
        binding.engineSection.textGeminiApiKeySummary.setText(
                hasKey ? R.string.model_status_configured : R.string.model_status_not_configured
        );
    }

    private void updateGeminiModelSummary() {
        if (binding == null || !isAdded()) return;
        String currentModel = settingsViewModel.getGeminiModelName();
        if (currentModel == null || currentModel.trim().isEmpty() || "auto".equalsIgnoreCase(currentModel.trim())) {
            binding.engineSection.textGeminiModelSummary.setText(R.string.gemini_auto);
        } else {
            String normalized = currentModel.startsWith("models/")
                    ? currentModel.substring("models/".length())
                    : currentModel;
            binding.engineSection.textGeminiModelSummary.setText(normalized);
        }
    }

    private void updateTimeoutSummary(int minutes) {
        if (binding == null || !isAdded()) return;
        String formattedDuration = formatTimeoutDuration(minutes);
        binding.textTimeoutSummary.setText(getString(R.string.option_timeout_summary, formattedDuration));
    }

    private void updateAppLanguageSummary() {
        if (binding == null || !isAdded()) return;
        Context context = requireContext();
        String currentTag = settingsViewModel.getUiLanguage();
        List<AppLocaleManager.AppLocale> locales = settingsViewModel.getSupportedUiLocales(context);
        String resolvedLabel = getString(R.string.ui_language_system_default);
        for (AppLocaleManager.AppLocale locale : locales) {
            if (AppLocaleManager.matchesSelectableOption(locale.getTag(), currentTag)) {
                resolvedLabel = locale.getDisplayName();
                break;
            }
        }
        binding.textAppLanguageSummary.setText(resolvedLabel);
    }

    private void updateBusyLockedRows(boolean busy) {
        if (binding == null) return;
        float alpha = busy ? DISABLED_ROW_ALPHA : ENABLED_ROW_ALPHA;
        binding.rowAppLanguage.setEnabled(!busy);
        binding.rowAppLanguage.setAlpha(alpha);
        binding.rowAppTutorial.setEnabled(!busy);
        binding.rowAppTutorial.setAlpha(alpha);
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
        if (activeTimeoutPickerDialog != null && activeTimeoutPickerDialog.isShowing()) {
            return;
        }

        int currentMinutes = settingsViewModel.getTranscriptionTimeoutMinutes();
        CharSequence[] items = new CharSequence[TIMEOUT_OPTIONS.length];
        int selectedIndex = -1;

        for (int i = 0; i < TIMEOUT_OPTIONS.length; i++) {
            int val = TIMEOUT_OPTIONS[i];
            items[i] = formatTimeoutDuration(val);
            if (val == currentMinutes) {
                selectedIndex = i;
            }
        }

        activeTimeoutPickerDialog = new MaterialAlertDialogBuilder(requireContext())
                .setTitle(R.string.dialog_select_timeout_title)
                .setSingleChoiceItems(items, selectedIndex, (dialog, which) -> {
                    if (which >= 0 && which < TIMEOUT_OPTIONS.length) {
                        settingsViewModel.setTranscriptionTimeoutMinutes(TIMEOUT_OPTIONS[which]);
                    }
                    if (Objects.equals(activeTimeoutPickerDialog, dialog)) {
                        activeTimeoutPickerDialog = null;
                    }
                    dialog.dismiss();
                })
                .setNegativeButton(R.string.button_cancel, null)
                .setOnDismissListener(dialog -> {
                    if (Objects.equals(activeTimeoutPickerDialog, dialog)) {
                        activeTimeoutPickerDialog = null;
                    }
                })
                .show();
    }

    @Nullable
    private SettingsHost getSettingsHost() {
        if (getActivity() instanceof SettingsHost host) {
            return host;
        }
        return null;
    }

    @Override
    public void onSaveInstanceState(@NonNull Bundle outState) {
        super.onSaveInstanceState(outState);
        boolean showPicker = pendingRestoreTimeoutPicker
                || (activeTimeoutPickerDialog != null && activeTimeoutPickerDialog.isShowing());
        outState.putBoolean(KEY_SHOW_TIMEOUT_PICKER, showPicker);
    }

    @Override
    public void onDestroyView() {
        if (activeTimeoutPickerDialog != null && activeTimeoutPickerDialog.isShowing()) {
            activeTimeoutPickerDialog.dismiss();
            activeTimeoutPickerDialog = null;
        }
        binding = null;
        super.onDestroyView();
    }
}
