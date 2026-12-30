package il.co.bensavit.beep.ui.dialogs;

import android.app.Dialog;
import android.content.DialogInterface;
import android.os.Bundle;
import android.os.Looper;
import android.view.View;
import android.view.ViewParent;
import android.view.accessibility.AccessibilityEvent;
import android.widget.EditText;
import android.widget.ListView;
import android.widget.Switch;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.view.AccessibilityDelegateCompat;
import androidx.core.view.ViewCompat;
import androidx.core.view.accessibility.AccessibilityNodeInfoCompat;
import androidx.fragment.app.Fragment;
import androidx.fragment.app.FragmentManager;
import androidx.lifecycle.ViewModelProvider;

import com.google.android.material.button.MaterialButtonToggleGroup;
import com.google.android.material.materialswitch.MaterialSwitch;
import com.google.android.material.snackbar.Snackbar;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.Shadows;
import org.robolectric.android.controller.ActivityController;
import org.robolectric.annotation.Config;
import org.robolectric.shadows.ShadowDialog;

import java.lang.reflect.Field;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

import il.co.bensavit.beep.BuildConfig;
import il.co.bensavit.beep.MainActivity;
import il.co.bensavit.beep.MainViewModel;
import il.co.bensavit.beep.R;
import il.co.bensavit.beep.app.RobolectricTestApp;
import il.co.bensavit.beep.data.SettingsManager;
import il.co.bensavit.beep.data.TaskRepository;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNotSame;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

@RunWith(RobolectricTestRunner.class)
@Config(application = RobolectricTestApp.class)
public class SettingsDialogFragmentTest {

    public static class HostActivity extends AppCompatActivity implements SettingsDialogFragment.SettingsHost {
        final AtomicBoolean lastRequestedMode = new AtomicBoolean(false);
        final AtomicInteger modeSwitchCalls = new AtomicInteger(0);
        final AtomicInteger offlineModelsCalls = new AtomicInteger(0);
        final AtomicInteger audioLanguageCalls = new AtomicInteger(0);
        final AtomicInteger viewLogsCalls = new AtomicInteger(0);
        final AtomicInteger tutorialCalls = new AtomicInteger(0);

        @Override
        protected void onCreate(@Nullable Bundle savedInstanceState) {
            setTheme(R.style.Theme_Whisperandroidjava);
            super.onCreate(savedInstanceState);
        }

        @Override
        public void onModeSwitchRequestedFromSettings(boolean isGemini) {
            lastRequestedMode.set(isGemini);
            modeSwitchCalls.incrementAndGet();
        }

        @Override
        public void onOfflineModelsRequestedFromSettings() {
            offlineModelsCalls.incrementAndGet();
        }

        @Override
        public void onAudioLanguageRequestedFromSettings() {
            audioLanguageCalls.incrementAndGet();
        }

        @Override
        public void onViewLogsRequestedFromSettings() {
            viewLogsCalls.incrementAndGet();
        }

        @Override
        public void onStartTutorialRequestedFromSettings() {
            tutorialCalls.incrementAndGet();
        }
    }

    private SettingsManager settingsManager;
    private TaskRepository taskRepository;
    @Nullable
    private ActivityController<?> controller;

    @Before
    public void setUp() {
        RobolectricTestApp app = (RobolectricTestApp) RuntimeEnvironment.getApplication();
        settingsManager = app.getSettingsManager();
        settingsManager.setTutorialShown(true);
        settingsManager.setGeminiSelected(false);
        settingsManager.setModelName("ggml-base.bin");
        settingsManager.setLanguage("auto");
        settingsManager.setGeminiApiKey("");
        settingsManager.setGeminiModelName("auto");
        settingsManager.setGeminiSummaryEnabled(true);
        settingsManager.setAutoCopyEnabled(false);
        settingsManager.setVibrationEnabled(true);
        settingsManager.setConfidenceColoringEnabled(true);
        settingsManager.setShimmerEnabled(true);
        settingsManager.setTranscriptionTimeoutMinutes(SettingsManager.DEFAULT_TIMEOUT_MINUTES);
        taskRepository = TaskRepository.getInstance(app);
        ShadowDialog.reset();
    }

    @After
    public void tearDown() {
        if (controller != null) {
            controller.destroy();
            controller = null;
        }
        taskRepository.clearAllTasks();
        ShadowDialog.reset();
    }

    @NonNull
    private HostActivity createHostActivity() {
        ActivityController<HostActivity> activityController = Robolectric.buildActivity(HostActivity.class).setup();
        controller = activityController;
        Shadows.shadowOf(Looper.getMainLooper()).idle();
        return activityController.get();
    }

    private static boolean isDescendantOf(@NonNull View view, @NonNull View potentialAncestor) {
        for (ViewParent current = view.getParent(); current != null; current = current.getParent()) {
            if (potentialAncestor.equals(current)) {
                return true;
            }
        }
        return false;
    }

    @Nullable
    private static Snackbar getActiveSnackbar(@NonNull MainActivity activity) throws Exception {
        Field field = MainActivity.class.getDeclaredField("activeSnackbar");
        field.setAccessible(true);
        return (Snackbar) field.get(activity);
    }

    private static int countFragmentsWithTag(@NonNull FragmentManager fm, @NonNull String tag) {
        int count = 0;
        for (Fragment fragment : fm.getFragments()) {
            if (tag.equals(fragment.getTag())) {
                count++;
            }
        }
        return count;
    }

    @Test
    public void settingsHub_displaysLiveSummariesAndReactsToSettingsChanges() {
        HostActivity activity = createHostActivity();
        FragmentManager fm = activity.getSupportFragmentManager();

        SettingsDialogFragment dialog = new SettingsDialogFragment();
        dialog.show(fm, SettingsDialogFragment.TAG);
        fm.executePendingTransactions();
        Shadows.shadowOf(Looper.getMainLooper()).idle();

        View root = dialog.requireView();
        TextView modeSummary = root.findViewById(R.id.text_mode_summary);
        TextView offlineModelSummary = root.findViewById(R.id.text_offline_model_summary);
        TextView audioLangSummary = root.findViewById(R.id.text_audio_language_summary);
        TextView geminiKeySummary = root.findViewById(R.id.text_gemini_api_key_summary);
        TextView geminiModelSummary = root.findViewById(R.id.text_gemini_model_summary);
        TextView aboutSummary = root.findViewById(R.id.text_about_summary);

        assertEquals(activity.getString(R.string.settings_mode_offline_summary), modeSummary.getText().toString());
        assertTrue(offlineModelSummary.getText().toString().contains("Base"));
        assertEquals(activity.getString(R.string.default_language), audioLangSummary.getText().toString());
        assertEquals(activity.getString(R.string.model_status_not_configured), geminiKeySummary.getText().toString());
        assertEquals(activity.getString(R.string.gemini_auto), geminiModelSummary.getText().toString());
        assertEquals(activity.getString(R.string.settings_version_format, BuildConfig.VERSION_NAME), aboutSummary.getText().toString());

        // Update SSOT values and verify reactive UI summaries update immediately
        settingsManager.setGeminiSelected(true);
        settingsManager.setGeminiApiKey("AIzaTestKey123");
        settingsManager.setGeminiModelName("models/gemini-2.5-flash");
        settingsManager.setLanguage("en");
        Shadows.shadowOf(Looper.getMainLooper()).idle();

        assertEquals(activity.getString(R.string.settings_mode_online_summary), modeSummary.getText().toString());
        assertEquals(activity.getString(R.string.model_status_configured), geminiKeySummary.getText().toString());
        assertEquals("gemini-2.5-flash", geminiModelSummary.getText().toString());
        assertEquals("English", audioLangSummary.getText().toString());
    }

    @Test
    public void settingsHub_persistsAllSwitchesImmediatelyAndDelegatesHostActions() {
        HostActivity activity = createHostActivity();
        FragmentManager fm = activity.getSupportFragmentManager();

        SettingsDialogFragment dialog = new SettingsDialogFragment();
        dialog.show(fm, SettingsDialogFragment.TAG);
        fm.executePendingTransactions();
        Shadows.shadowOf(Looper.getMainLooper()).idle();

        View root = dialog.requireView();

        // Switches persist immediately without needing an OK confirmation button
        MaterialSwitch summarySwitch = root.findViewById(R.id.switch_summary);
        MaterialSwitch autoCopySwitch = root.findViewById(R.id.switch_auto_copy);
        MaterialSwitch vibrationSwitch = root.findViewById(R.id.switch_vibration);
        MaterialSwitch confidenceSwitch = root.findViewById(R.id.switch_confidence_coloring);
        MaterialSwitch shimmerSwitch = root.findViewById(R.id.switch_shimmer);

        assertNotNull(summarySwitch);
        assertNotNull(autoCopySwitch);
        assertNotNull(vibrationSwitch);
        assertNotNull(confidenceSwitch);
        assertNotNull(shimmerSwitch);

        summarySwitch.setChecked(false);
        autoCopySwitch.setChecked(true);
        vibrationSwitch.setChecked(false);
        confidenceSwitch.setChecked(false);
        shimmerSwitch.setChecked(false);
        Shadows.shadowOf(Looper.getMainLooper()).idle();

        assertFalse(settingsManager.isGeminiSummaryEnabled());
        assertTrue(settingsManager.isAutoCopyEnabled());
        assertFalse(settingsManager.isVibrationEnabled());
        assertFalse(settingsManager.isConfidenceColoringEnabled());
        assertFalse(settingsManager.isShimmerEnabled());

        // Host delegations
        MaterialButtonToggleGroup modeGroup = root.findViewById(R.id.toggle_mode_group);
        assertNotNull(modeGroup);
        modeGroup.check(R.id.button_mode_online);
        root.findViewById(R.id.row_offline_model).performClick();
        root.findViewById(R.id.row_audio_language).performClick();
        root.findViewById(R.id.row_view_logs).performClick();
        Shadows.shadowOf(Looper.getMainLooper()).idle();

        assertEquals(1, activity.modeSwitchCalls.get());
        assertTrue(activity.lastRequestedMode.get());
        assertEquals(1, activity.offlineModelsCalls.get());
        assertEquals(1, activity.audioLanguageCalls.get());
        assertEquals(1, activity.viewLogsCalls.get());

        // App tutorial dismisses Settings Hub and triggers host callback
        root.findViewById(R.id.row_app_tutorial).performClick();
        fm.executePendingTransactions();
        Shadows.shadowOf(Looper.getMainLooper()).idle();

        assertEquals(1, activity.tutorialCalls.get());
        assertFalse(dialog.isAdded());
    }

    @Test
    public void settingsHub_rowClicksToggleSwitchesAndExposeSwitchAccessibilitySemantics() {
        HostActivity activity = createHostActivity();
        FragmentManager fm = activity.getSupportFragmentManager();

        SettingsDialogFragment dialog = new SettingsDialogFragment();
        dialog.show(fm, SettingsDialogFragment.TAG);
        fm.executePendingTransactions();
        Shadows.shadowOf(Looper.getMainLooper()).idle();

        View root = dialog.requireView();
        int[][] rowAndSwitchIds = new int[][]{
                {R.id.row_summary, R.id.switch_summary},
                {R.id.row_auto_copy, R.id.switch_auto_copy},
                {R.id.row_vibration, R.id.switch_vibration},
                {R.id.row_confidence_coloring, R.id.switch_confidence_coloring},
                {R.id.row_shimmer, R.id.switch_shimmer}
        };

        for (int[] pair : rowAndSwitchIds) {
            View row = root.findViewById(pair[0]);
            MaterialSwitch sw = root.findViewById(pair[1]);
            assertNotNull(row);
            assertNotNull(sw);
            assertFalse("Switch child must not create a duplicate keyboard focus stop", sw.isFocusable());
            assertEquals(View.IMPORTANT_FOR_ACCESSIBILITY_NO, sw.getImportantForAccessibility());

            AccessibilityDelegateCompat delegate = ViewCompat.getAccessibilityDelegate(row);
            assertNotNull("Switch row must install an accessibility delegate", delegate);

            boolean before = sw.isChecked();
            AccessibilityNodeInfoCompat infoBefore = AccessibilityNodeInfoCompat.obtain();
            delegate.onInitializeAccessibilityNodeInfo(row, infoBefore);
            assertNotNull(infoBefore.getClassName());
            assertEquals(Switch.class.getName(), infoBefore.getClassName().toString());
            assertTrue(infoBefore.isCheckable());
            assertEquals(before, infoBefore.isChecked());

            AccessibilityEvent eventBefore = new AccessibilityEvent();
            delegate.onInitializeAccessibilityEvent(row, eventBefore);
            assertNotNull(eventBefore.getClassName());
            assertEquals(Switch.class.getName(), eventBefore.getClassName().toString());
            assertEquals(before, eventBefore.isChecked());

            row.performClick();
            Shadows.shadowOf(Looper.getMainLooper()).idle();
            assertEquals(!before, sw.isChecked());

            AccessibilityNodeInfoCompat infoAfter = AccessibilityNodeInfoCompat.obtain();
            delegate.onInitializeAccessibilityNodeInfo(row, infoAfter);
            assertTrue(infoAfter.isCheckable());
            assertEquals(!before, infoAfter.isChecked());

            AccessibilityEvent eventAfter = new AccessibilityEvent();
            delegate.onInitializeAccessibilityEvent(row, eventAfter);
            assertNotNull(eventAfter.getClassName());
            assertEquals(Switch.class.getName(), eventAfter.getClassName().toString());
            assertEquals(!before, eventAfter.isChecked());
        }

        assertFalse(settingsManager.isGeminiSummaryEnabled());
        assertTrue(settingsManager.isAutoCopyEnabled());
        assertFalse(settingsManager.isVibrationEnabled());
        assertFalse(settingsManager.isConfidenceColoringEnabled());
        assertFalse(settingsManager.isShimmerEnabled());
    }

    @Test
    public void settingsHub_timeoutPicker_updatesSummaryPreventsDuplicatesAndRestoresAboveSettings() {
        HostActivity activity = createHostActivity();
        FragmentManager fm = activity.getSupportFragmentManager();

        SettingsDialogFragment dialog = new SettingsDialogFragment();
        dialog.show(fm, SettingsDialogFragment.TAG);
        fm.executePendingTransactions();
        Shadows.shadowOf(Looper.getMainLooper()).idle();

        View root = dialog.requireView();
        View timeoutRow = root.findViewById(R.id.layout_timeout_option);
        TextView timeoutSummary = root.findViewById(R.id.text_timeout_summary);
        assertNotNull(timeoutRow);
        assertNotNull(timeoutSummary);

        // Open timeout picker and verify double-tap does not create a duplicate dialog
        timeoutRow.performClick();
        Shadows.shadowOf(Looper.getMainLooper()).idle();
        Dialog firstPicker = ShadowDialog.getLatestDialog();
        assertTrue(firstPicker instanceof AlertDialog);
        assertTrue(firstPicker.isShowing());
        int shownCountBeforeSecondClick = ShadowDialog.getShownDialogs().size();

        timeoutRow.performClick();
        Shadows.shadowOf(Looper.getMainLooper()).idle();
        assertSame(firstPicker, ShadowDialog.getLatestDialog());
        assertEquals(shownCountBeforeSecondClick, ShadowDialog.getShownDialogs().size());

        // Select Unlimited (index 5 -> 0 minutes)
        ListView listView = ((AlertDialog) firstPicker).getListView();
        assertNotNull(listView);
        listView.performItemClick(listView.getChildAt(5), 5, listView.getAdapter().getItemId(5));
        Shadows.shadowOf(Looper.getMainLooper()).idle();

        assertEquals(0, settingsManager.getTranscriptionTimeoutMinutes());
        assertTrue(timeoutSummary.getText().toString().contains(activity.getString(R.string.timeout_unlimited)));

        // Reopen timeout picker and select 30 minutes (index 3)
        timeoutRow.performClick();
        Shadows.shadowOf(Looper.getMainLooper()).idle();
        AlertDialog secondPicker = (AlertDialog) ShadowDialog.getLatestDialog();
        assertNotNull(secondPicker);
        ListView secondList = secondPicker.getListView();
        assertNotNull(secondList);
        secondList.performItemClick(secondList.getChildAt(3), 3, secondList.getAdapter().getItemId(3));
        Shadows.shadowOf(Looper.getMainLooper()).idle();

        assertEquals(30, settingsManager.getTranscriptionTimeoutMinutes());
        assertTrue(timeoutSummary.getText().toString().contains(activity.getString(R.string.timeout_minutes_format, 30)));

        // Reopen timeout picker and recreate Activity -> picker must be restored AFTER SettingsDialogFragment.onStart()
        timeoutRow.performClick();
        Shadows.shadowOf(Looper.getMainLooper()).idle();
        assertTrue(ShadowDialog.getLatestDialog() instanceof AlertDialog);

        assertNotNull(controller);
        controller.recreate();
        HostActivity recreatedActivity = (HostActivity) controller.get();
        recreatedActivity.getSupportFragmentManager().executePendingTransactions();
        Shadows.shadowOf(Looper.getMainLooper()).idle();

        SettingsDialogFragment restoredSettings = (SettingsDialogFragment) recreatedActivity
                .getSupportFragmentManager()
                .findFragmentByTag(SettingsDialogFragment.TAG);
        assertNotNull(restoredSettings);
        assertNotNull(restoredSettings.getDialog());
        assertTrue(restoredSettings.getDialog().isShowing());

        Dialog latestAfterRecreate = ShadowDialog.getLatestDialog();
        assertTrue("Restored timeout picker must be shown after SettingsDialogFragment.onStart()",
                latestAfterRecreate instanceof AlertDialog);
        assertTrue(latestAfterRecreate.isShowing());
        assertNotSame("Latest dialog should be the timeout AlertDialog, not the full-screen Settings dialog",
                restoredSettings.getDialog(), latestAfterRecreate);
    }

    @Test
    public void settingsHub_recreationAfterExternalSsotMutation_preservesSsotWithoutSpuriousCallbacks() {
        ActivityController<HostActivity> initialController = Robolectric.buildActivity(HostActivity.class).setup();
        controller = initialController;
        Shadows.shadowOf(Looper.getMainLooper()).idle();

        HostActivity initialActivity = initialController.get();
        FragmentManager fm = initialActivity.getSupportFragmentManager();
        SettingsDialogFragment dialog = new SettingsDialogFragment();
        dialog.show(fm, SettingsDialogFragment.TAG);
        fm.executePendingTransactions();
        Shadows.shadowOf(Looper.getMainLooper()).idle();

        assertFalse(settingsManager.isAutoCopyEnabled());
        assertFalse(settingsManager.isGeminiSelected());

        Bundle savedState = new Bundle();
        initialController.pause().saveInstanceState(savedState).stop().destroy();
        Shadows.shadowOf(Looper.getMainLooper()).idle();

        // Mutate SSOT while stopped (e.g., OOM fallback switching to Online + preference change)
        settingsManager.setAutoCopyEnabled(true);
        settingsManager.setGeminiSelected(true);
        Shadows.shadowOf(Looper.getMainLooper()).idle();

        ActivityController<HostActivity> restoredController = Robolectric.buildActivity(HostActivity.class).setup(savedState);
        controller = restoredController;
        HostActivity restoredActivity = restoredController.get();
        restoredActivity.getSupportFragmentManager().executePendingTransactions();
        Shadows.shadowOf(Looper.getMainLooper()).idle();

        assertTrue("Restored View state must not overwrite updated autoCopy SSOT", settingsManager.isAutoCopyEnabled());
        assertTrue("Restored View state must not overwrite updated mode SSOT", settingsManager.isGeminiSelected());
        assertEquals("View restoration must not spuriously invoke onModeSwitchRequestedFromSettings",
                0, restoredActivity.modeSwitchCalls.get());

        SettingsDialogFragment restoredDialog = (SettingsDialogFragment) restoredActivity
                .getSupportFragmentManager()
                .findFragmentByTag(SettingsDialogFragment.TAG);
        assertNotNull(restoredDialog);
        View restoredRoot = restoredDialog.requireView();
        MaterialSwitch autoCopySwitch = restoredRoot.findViewById(R.id.switch_auto_copy);
        MaterialButtonToggleGroup modeGroup = restoredRoot.findViewById(R.id.toggle_mode_group);
        assertNotNull(autoCopySwitch);
        assertNotNull(modeGroup);
        assertTrue(autoCopySwitch.isChecked());
        assertEquals(R.id.button_mode_online, modeGroup.getCheckedButtonId());
    }

    @Test
    public void settingsHub_rowGeminiApiKeyInOfflineMode_savesKeyWithoutFlippingGlobalMode() {
        HostActivity activity = createHostActivity();
        FragmentManager fm = activity.getSupportFragmentManager();

        SettingsDialogFragment dialog = new SettingsDialogFragment();
        dialog.show(fm, SettingsDialogFragment.TAG);
        fm.executePendingTransactions();
        Shadows.shadowOf(Looper.getMainLooper()).idle();

        View root = dialog.requireView();
        View geminiKeyRow = root.findViewById(R.id.row_gemini_api_key);
        TextView geminiKeySummary = root.findViewById(R.id.text_gemini_api_key_summary);
        assertNotNull(geminiKeyRow);
        assertNotNull(geminiKeySummary);

        // Rapid back-to-back double-tap without flushing FragmentManager must not stack duplicates
        geminiKeyRow.performClick();
        geminiKeyRow.performClick();
        fm.executePendingTransactions();
        Shadows.shadowOf(Looper.getMainLooper()).idle();

        assertEquals(1, countFragmentsWithTag(fm, "GeminiConfig"));
        Fragment firstGeminiFrag = fm.findFragmentByTag("GeminiConfig");
        assertTrue(firstGeminiFrag instanceof GeminiConfigDialogFragment);

        geminiKeyRow.performClick();
        fm.executePendingTransactions();
        assertEquals(1, countFragmentsWithTag(fm, "GeminiConfig"));
        assertSame(firstGeminiFrag, fm.findFragmentByTag("GeminiConfig"));

        AlertDialog geminiAlert = (AlertDialog) ((GeminiConfigDialogFragment) firstGeminiFrag).requireDialog();
        EditText keyInput = geminiAlert.findViewById(R.id.edit_text_api_key);
        assertNotNull(keyInput);
        keyInput.setText("AIzaOfflineSavedKey");
        geminiAlert.getButton(DialogInterface.BUTTON_POSITIVE).performClick();
        Shadows.shadowOf(Looper.getMainLooper()).idle();

        assertEquals("AIzaOfflineSavedKey", settingsManager.getGeminiApiKey());
        assertEquals(activity.getString(R.string.model_status_configured), geminiKeySummary.getText().toString());
        assertFalse("Saving Gemini API key in Settings Hub must not switch Offline mode to Online",
                settingsManager.isGeminiSelected());
    }

    @Test
    public void settingsHub_childDialogsUseSingleInstanceGuardAndDisplayAppLanguageSummary() {
        HostActivity activity = createHostActivity();
        FragmentManager fm = activity.getSupportFragmentManager();

        SettingsDialogFragment dialog = new SettingsDialogFragment();
        dialog.show(fm, SettingsDialogFragment.TAG);
        fm.executePendingTransactions();
        Shadows.shadowOf(Looper.getMainLooper()).idle();

        View root = dialog.requireView();
        TextView appLanguageSummary = root.findViewById(R.id.text_app_language_summary);
        assertNotNull(appLanguageSummary);
        assertFalse(appLanguageSummary.getText().toString().trim().isEmpty());

        View geminiModelRow = root.findViewById(R.id.row_gemini_model);
        geminiModelRow.performClick();
        geminiModelRow.performClick();
        fm.executePendingTransactions();
        assertEquals(1, countFragmentsWithTag(fm, "ChooseGeminiModel"));
        Fragment geminiModelDialog = fm.findFragmentByTag("ChooseGeminiModel");
        assertTrue(geminiModelDialog instanceof ChooseGeminiModelDialogFragment);
        geminiModelRow.performClick();
        fm.executePendingTransactions();
        assertEquals(1, countFragmentsWithTag(fm, "ChooseGeminiModel"));
        assertSame(geminiModelDialog, fm.findFragmentByTag("ChooseGeminiModel"));
        ((ChooseGeminiModelDialogFragment) geminiModelDialog).dismiss();
        fm.executePendingTransactions();

        View appLanguageRow = root.findViewById(R.id.row_app_language);
        appLanguageRow.performClick();
        appLanguageRow.performClick();
        fm.executePendingTransactions();
        assertEquals(1, countFragmentsWithTag(fm, UiLanguagePickerDialogFragment.TAG));
        Fragment uiLanguageDialog = fm.findFragmentByTag(UiLanguagePickerDialogFragment.TAG);
        assertTrue(uiLanguageDialog instanceof UiLanguagePickerDialogFragment);
        appLanguageRow.performClick();
        fm.executePendingTransactions();
        assertEquals(1, countFragmentsWithTag(fm, UiLanguagePickerDialogFragment.TAG));
        assertSame(uiLanguageDialog, fm.findFragmentByTag(UiLanguagePickerDialogFragment.TAG));
        ((UiLanguagePickerDialogFragment) uiLanguageDialog).dismiss();
        fm.executePendingTransactions();

        View aboutRow = root.findViewById(R.id.row_about);
        aboutRow.performClick();
        aboutRow.performClick();
        fm.executePendingTransactions();
        assertEquals(1, countFragmentsWithTag(fm, "About"));
        Fragment aboutDialog = fm.findFragmentByTag("About");
        assertTrue(aboutDialog instanceof AboutDialogFragment);
        aboutRow.performClick();
        fm.executePendingTransactions();
        assertEquals(1, countFragmentsWithTag(fm, "About"));
        assertSame(aboutDialog, fm.findFragmentByTag("About"));
    }

    @Test
    public void mainActivity_rowViewLogsRapidDoubleTapAndPostStateSave_guardsAgainstDuplicatesAndCrashes() {
        ActivityController<MainActivity> mainController = Robolectric.buildActivity(MainActivity.class).setup();
        controller = mainController;
        MainActivity activity = mainController.get();
        Shadows.shadowOf(Looper.getMainLooper()).idle();

        FragmentManager fm = activity.getSupportFragmentManager();
        SettingsDialogFragment settingsDialog = new SettingsDialogFragment();
        settingsDialog.show(fm, SettingsDialogFragment.TAG);
        fm.executePendingTransactions();
        Shadows.shadowOf(Looper.getMainLooper()).idle();

        View viewLogsRow = settingsDialog.requireView().findViewById(R.id.row_view_logs);
        assertNotNull(viewLogsRow);

        // Rapid back-to-back double-tap must not stack duplicate LogWindowDialogFragment instances
        viewLogsRow.performClick();
        viewLogsRow.performClick();
        fm.executePendingTransactions();
        Shadows.shadowOf(Looper.getMainLooper()).idle();

        assertEquals(1, countFragmentsWithTag(fm, "Logs"));
        Fragment logsDialog = fm.findFragmentByTag("Logs");
        assertTrue(logsDialog instanceof LogWindowDialogFragment);

        ((LogWindowDialogFragment) logsDialog).dismiss();
        fm.executePendingTransactions();
        Shadows.shadowOf(Looper.getMainLooper()).idle();
        assertEquals(0, countFragmentsWithTag(fm, "Logs"));

        // Tapping View logs after state is saved must safely no-op instead of throwing IllegalStateException
        mainController.pause().saveInstanceState(new Bundle());
        viewLogsRow.performClick();
        assertEquals(0, countFragmentsWithTag(fm, "Logs"));
    }

    @Test
    public void mainActivity_snackbarWhileSettingsHubOpen_anchorsInsideSettingsDialogRootView() throws Exception {
        ActivityController<MainActivity> mainController = Robolectric.buildActivity(MainActivity.class).setup();
        controller = mainController;
        MainActivity activity = mainController.get();
        Shadows.shadowOf(Looper.getMainLooper()).idle();

        FragmentManager fm = activity.getSupportFragmentManager();
        SettingsDialogFragment settingsDialog = new SettingsDialogFragment();
        settingsDialog.show(fm, SettingsDialogFragment.TAG);
        fm.executePendingTransactions();
        Shadows.shadowOf(Looper.getMainLooper()).idle();

        MainViewModel mainViewModel = new ViewModelProvider(activity).get(MainViewModel.class);
        mainViewModel.showUserMessage("Settings visible feedback");
        Shadows.shadowOf(Looper.getMainLooper()).idle();

        Snackbar snackbarInSettings = getActiveSnackbar(activity);
        assertNotNull("Snackbar must be shown while Settings Hub is open", snackbarInSettings);
        assertTrue(
                "Snackbar must attach inside SettingsDialogFragment's root view instead of behind it on MainActivity",
                isDescendantOf(snackbarInSettings.getView(), settingsDialog.requireView())
        );

        settingsDialog.dismiss();
        fm.executePendingTransactions();
        Shadows.shadowOf(Looper.getMainLooper()).idle();

        mainViewModel.showUserMessage("Main activity visible feedback");
        Shadows.shadowOf(Looper.getMainLooper()).idle();

        Snackbar snackbarOnMain = getActiveSnackbar(activity);
        assertNotNull(snackbarOnMain);
        assertTrue(
                "After Settings Hub closes, Snackbar must attach to MainActivity's root view",
                isDescendantOf(snackbarOnMain.getView(), activity.findViewById(android.R.id.content))
        );
    }
}
