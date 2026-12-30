package il.co.bensavit.beep;

import android.content.DialogInterface;
import android.os.Bundle;
import android.os.Looper;
import android.view.Menu;
import android.view.View;
import android.widget.Button;
import android.widget.EditText;
import android.widget.ListView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.app.AppCompatActivity;
import androidx.fragment.app.FragmentManager;
import androidx.lifecycle.ViewModelProvider;

import com.google.android.material.appbar.MaterialToolbar;
import com.google.android.material.floatingactionbutton.FloatingActionButton;
import com.google.android.material.materialswitch.MaterialSwitch;

import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.Shadows;
import org.robolectric.android.controller.ActivityController;
import org.robolectric.annotation.Config;
import org.robolectric.shadows.ShadowDialog;

import java.io.File;
import java.io.IOException;
import java.lang.reflect.Method;

import il.co.bensavit.beep.app.RobolectricTestApp;
import il.co.bensavit.beep.data.AppExecutionState;
import il.co.bensavit.beep.data.SettingsManager;
import il.co.bensavit.beep.data.TaskEntry;
import il.co.bensavit.beep.data.TaskExecutionConfig;
import il.co.bensavit.beep.data.TaskRepository;
import il.co.bensavit.beep.data.TaskStatus;
import il.co.bensavit.beep.ui.adapter.TaskCardUiState;
import il.co.bensavit.beep.ui.adapter.TaskCardUiStateMapper;
import il.co.bensavit.beep.ui.dialogs.ChooseGeminiModelDialogFragment;
import il.co.bensavit.beep.ui.dialogs.GeminiConfigDialogFragment;
import il.co.bensavit.beep.ui.dialogs.PendingSharedModelTaskDialogFragment;
import il.co.bensavit.beep.ui.dialogs.SettingsDialogFragment;
import il.co.bensavit.beep.utils.StorageUtils;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

@RunWith(RobolectricTestRunner.class)
@Config(application = RobolectricTestApp.class)
public class ConfigurationLockUiTest {

    public static class TestActivity extends AppCompatActivity {
        @Override
        protected void onCreate(@Nullable Bundle savedInstanceState) {
            setTheme(R.style.Theme_Whisperandroidjava);
            super.onCreate(savedInstanceState);
        }
    }

    @Rule
    public final TemporaryFolder tempFolder = new TemporaryFolder();

    private SettingsManager settingsManager;
    private TaskRepository taskRepository;
    @Nullable
    private ActivityController<?> activityController;

    @Before
    public void setUp() {
        RobolectricTestApp app = (RobolectricTestApp) RuntimeEnvironment.getApplication();
        settingsManager = app.getSettingsManager();
        settingsManager.setTutorialShown(true);
        settingsManager.setGeminiApiKey("AIzaSyExistingKey");
        settingsManager.setGeminiModelName("gemini-2.5-flash");
        settingsManager.setModelName("ggml-base.bin");
        settingsManager.setAutoCopyEnabled(false);
        settingsManager.setVibrationEnabled(true);
        taskRepository = TaskRepository.getInstance(app);
    }

    @After
    public void tearDown() {
        if (activityController != null) {
            activityController.destroy();
            activityController = null;
        }
        taskRepository.clearAllTasks();
    }

    @NonNull
    private MainActivity createMainActivity() {
        ActivityController<MainActivity> controller = Robolectric.buildActivity(MainActivity.class).setup();
        activityController = controller;
        Shadows.shadowOf(Looper.getMainLooper()).idle();
        return controller.get();
    }

    @NonNull
    private TestActivity createDialogHostActivity() {
        ActivityController<TestActivity> controller = Robolectric.buildActivity(TestActivity.class).setup();
        activityController = controller;
        Shadows.shadowOf(Looper.getMainLooper()).idle();
        return controller.get();
    }

    @Test
    public void mainActivityToolbarMenu_locksOnlyLifecycleAndMicItemsWhileBusy_andKeepsTaskConfigUnlocked() throws IOException {
        MainActivity activity = createMainActivity();
        MainViewModel viewModel = new ViewModelProvider(activity).get(MainViewModel.class);
        MaterialToolbar toolbar = activity.findViewById(R.id.toolbar);
        FloatingActionButton recordFab = activity.findViewById(R.id.fab_record_audio);
        assertNotNull(toolbar);
        assertNotNull(recordFab);
        Menu menu = toolbar.getMenu();

        int[] lockedIds = new int[]{
                R.id.action_start_tutorial
        };

        int[] unlockedConfigIds = new int[]{
                R.id.action_settings,
                R.id.action_about
        };

        assertTrue("Record FAB should start enabled when idle", recordFab.isEnabled());
        for (int id : lockedIds) {
            assertTrue("Menu item should start enabled when idle: " + id, menu.findItem(id).isEnabled());
        }
        for (int id : unlockedConfigIds) {
            assertTrue("Config menu item should start enabled when idle: " + id, menu.findItem(id).isEnabled());
        }

        // Open Settings Hub and verify locked vs unlocked rows when idle and when busy
        FragmentManager fm = activity.getSupportFragmentManager();
        SettingsDialogFragment settingsDialog = new SettingsDialogFragment();
        settingsDialog.show(fm, SettingsDialogFragment.TAG);
        fm.executePendingTransactions();
        Shadows.shadowOf(Looper.getMainLooper()).idle();

        View settingsRoot = settingsDialog.requireView();
        View rowAppLanguage = settingsRoot.findViewById(R.id.row_app_language);
        View rowAppTutorial = settingsRoot.findViewById(R.id.row_app_tutorial);
        View rowOfflineModel = settingsRoot.findViewById(R.id.row_offline_model);
        View rowAudioLanguage = settingsRoot.findViewById(R.id.row_audio_language);
        View rowGeminiKey = settingsRoot.findViewById(R.id.row_gemini_api_key);
        View rowGeminiModel = settingsRoot.findViewById(R.id.row_gemini_model);
        View rowTimeout = settingsRoot.findViewById(R.id.layout_timeout_option);
        assertNotNull(rowAppLanguage);
        assertNotNull(rowAppTutorial);
        assertNotNull(rowOfflineModel);
        assertNotNull(rowAudioLanguage);
        assertNotNull(rowGeminiKey);
        assertNotNull(rowGeminiModel);
        assertNotNull(rowTimeout);
        assertTrue("App language row should start enabled when idle", rowAppLanguage.isEnabled());
        assertTrue("App tutorial row should start enabled when idle", rowAppTutorial.isEnabled());

        // Enter busy state via active RUNNING task in TaskRepository
        File audioFile = tempFolder.newFile("active.wav");
        TaskExecutionConfig activeConfig = TaskExecutionConfig.fromSettings(settingsManager, false, "ggml-base.bin");
        taskRepository.addTask(audioFile, "task_active", "work_1", activeConfig, 1000L);
        Shadows.shadowOf(Looper.getMainLooper()).idle();

        assertTrue(viewModel.isExecutionBusy());
        assertFalse("Record FAB must be disabled while transcribing", recordFab.isEnabled());
        for (int id : lockedIds) {
            assertFalse("Guarded item must be disabled while transcribing: " + id, menu.findItem(id).isEnabled());
        }
        for (int id : unlockedConfigIds) {
            assertTrue("Task config menu item must remain enabled mid-run: " + id, menu.findItem(id).isEnabled());
        }
        assertFalse("App language row must be disabled while transcribing", rowAppLanguage.isEnabled());
        assertFalse("App tutorial row must be disabled while transcribing", rowAppTutorial.isEnabled());
        assertTrue("Offline models row must remain enabled mid-run", rowOfflineModel.isEnabled());
        assertTrue("Audio language row must remain enabled mid-run", rowAudioLanguage.isEnabled());
        assertTrue("Gemini API key row must remain enabled mid-run", rowGeminiKey.isEnabled());
        assertTrue("Gemini model row must remain enabled mid-run", rowGeminiModel.isEnabled());
        assertTrue("Timeout row must remain enabled mid-run", rowTimeout.isEnabled());

        boolean initialSort = settingsManager.isSortTasksNewestFirst();
        View sortBtn = activity.findViewById(R.id.button_sort_tasks);
        sortBtn.performClick();
        Shadows.shadowOf(Looper.getMainLooper()).idle();
        assertEquals(!initialSort, settingsManager.isSortTasksNewestFirst());

        // Complete task -> returns to IDLE and restores all menu items, FAB, and settings rows
        taskRepository.updateTaskResult("task_active", TaskStatus.SUCCEEDED, "Done", "ggml-base.bin", 500L);
        Shadows.shadowOf(Looper.getMainLooper()).idle();

        assertFalse(viewModel.isExecutionBusy());
        assertTrue("Record FAB must re-enable after transcription completes", recordFab.isEnabled());
        for (int id : lockedIds) {
            assertTrue("Guarded menu item must re-enable after transcription completes: " + id, menu.findItem(id).isEnabled());
        }
        assertTrue("App language row must re-enable after transcription completes", rowAppLanguage.isEnabled());
        assertTrue("App tutorial row must re-enable after transcription completes", rowAppTutorial.isEnabled());
    }

    @Test
    public void globalConfigurationDialogs_applyChangesMidRunWithoutMutatingRunningTaskConfig() throws IOException {
        TestActivity activity = createDialogHostActivity();
        MainViewModel mainViewModel = new ViewModelProvider(activity).get(MainViewModel.class);
        SettingsViewModel settingsVm = new ViewModelProvider(activity).get(SettingsViewModel.class);
        settingsVm.setAdditionalLockChecker(mainViewModel::isExecutionBusy);

        settingsManager.setGeminiSelected(false);
        settingsManager.setGeminiApiKey("AIzaOriginal");
        settingsManager.setGeminiModelName("gemini-2.0-flash");
        settingsManager.setGeminiSummaryEnabled(true);
        settingsManager.setAutoCopyEnabled(false);
        settingsManager.setTranscriptionTimeoutMinutes(10);

        File runningFile = tempFolder.newFile("running_task.wav");
        TaskExecutionConfig runningConfig = TaskExecutionConfig.fromSettings(settingsManager, false, "ggml-base.bin");
        taskRepository.addTask(runningFile, "task_running", "work_running", runningConfig, 1000L);
        Shadows.shadowOf(Looper.getMainLooper()).idle();
        assertTrue(mainViewModel.isExecutionBusy());

        FragmentManager fm = activity.getSupportFragmentManager();

        // 1. SettingsDialogFragment updates global defaults immediately mid-run
        SettingsDialogFragment settingsDialog = new SettingsDialogFragment();
        settingsDialog.show(fm, SettingsDialogFragment.TAG);
        fm.executePendingTransactions();
        Shadows.shadowOf(Looper.getMainLooper()).idle();

        View settingsRoot = settingsDialog.requireView();
        MaterialSwitch summarySwitch = settingsRoot.findViewById(R.id.switch_summary);
        MaterialSwitch autoCopySwitch = settingsRoot.findViewById(R.id.switch_auto_copy);
        assertNotNull(summarySwitch);
        assertNotNull(autoCopySwitch);
        summarySwitch.setChecked(false);
        autoCopySwitch.setChecked(true);
        Shadows.shadowOf(Looper.getMainLooper()).idle();

        assertFalse("Summary setting must update mid-run for future tasks", settingsManager.isGeminiSummaryEnabled());
        assertTrue("Auto-copy setting must update mid-run for future tasks", settingsManager.isAutoCopyEnabled());
        settingsDialog.dismiss();
        fm.executePendingTransactions();

        // 2. GeminiConfigDialogFragment updates key and global mode mid-run (toolbar default switchToGeminiMode = true)
        GeminiConfigDialogFragment geminiDialog = new GeminiConfigDialogFragment();
        geminiDialog.show(fm, "GeminiConfig");
        fm.executePendingTransactions();

        AlertDialog alertGemini = (AlertDialog) geminiDialog.requireDialog();
        EditText keyInput = alertGemini.findViewById(R.id.edit_text_api_key);
        assertNotNull(keyInput);
        keyInput.setText("AIzaUpdatedMidRun");
        alertGemini.getButton(DialogInterface.BUTTON_POSITIVE).performClick();
        Shadows.shadowOf(Looper.getMainLooper()).idle();

        assertEquals("AIzaUpdatedMidRun", settingsManager.getGeminiApiKey());
        assertTrue("Toolbar GeminiConfigDialog must switch global mode to online", settingsManager.isGeminiSelected());

        // Verify Task A's snapshotted TaskExecutionConfig was NOT touched by any global edit
        TaskEntry runningAfter = taskRepository.getTask("task_running");
        assertNotNull(runningAfter);
        assertNotNull(runningAfter.executionConfig);
        assertEquals(runningConfig, runningAfter.executionConfig);
        assertFalse(runningAfter.executionConfig.useGemini);
        assertEquals("ggml-base.bin", runningAfter.executionConfig.requestedModelName);
        assertTrue(runningAfter.executionConfig.includeSummary);
        assertFalse(runningAfter.executionConfig.autoCopyOnCompletion);
    }

    @Test
    public void pendingSharedModelTaskDialog_midRun_configuresOnlyPendingCardAndLeavesGlobalAndRunningTaskUntouched() throws IOException {
        TestActivity activity = createDialogHostActivity();
        MainViewModel mainViewModel = new ViewModelProvider(activity).get(MainViewModel.class);
        SettingsViewModel settingsVm = new ViewModelProvider(activity).get(SettingsViewModel.class);
        settingsVm.setAdditionalLockChecker(mainViewModel::isExecutionBusy);

        settingsManager.setGeminiSelected(false);
        settingsManager.setModelName("ggml-base.bin");
        settingsManager.setGeminiApiKey("AIzaKeyForCard");
        settingsManager.setGeminiModelName("gemini-2.5-flash");

        File runningFile = tempFolder.newFile("running_a.wav");
        TaskExecutionConfig taskAConfig = TaskExecutionConfig.fromSettings(settingsManager, false, "ggml-base.bin");
        taskRepository.addTask(runningFile, "task_a", "work_a", taskAConfig, 1000L);

        File pendingFile = tempFolder.newFile("pending_b.wav");
        taskRepository.addPendingModelTask(pendingFile, "k_pending", null, 2000L);
        Shadows.shadowOf(Looper.getMainLooper()).idle();
        assertTrue(mainViewModel.isExecutionBusy());

        FragmentManager fm = activity.getSupportFragmentManager();
        PendingSharedModelTaskDialogFragment pendingDialog =
                PendingSharedModelTaskDialogFragment.newInstance("k_pending", pendingFile);
        pendingDialog.show(fm, "PendingSharedModelTask");
        fm.executePendingTransactions();

        AlertDialog alert = (AlertDialog) pendingDialog.requireDialog();
        Button neutralOnline = alert.getButton(DialogInterface.BUTTON_NEUTRAL);
        assertNotNull(neutralOnline);
        neutralOnline.performClick();
        Shadows.shadowOf(Looper.getMainLooper()).idle();

        // Global defaults must remain Offline + ggml-base.bin
        assertFalse("Pending card online choice must NOT flip global isGeminiSelected", settingsManager.isGeminiSelected());
        assertEquals("ggml-base.bin", settingsManager.getModelName());

        // Pending card must transition to RUNNING with Gemini TaskExecutionConfig
        TaskEntry startedPending = taskRepository.getTask("k_pending");
        assertNotNull(startedPending);
        assertEquals(TaskStatus.RUNNING, startedPending.status);
        assertNotNull(startedPending.executionConfig);
        assertTrue(startedPending.executionConfig.useGemini);
        assertEquals("gemini-2.5-flash", startedPending.executionConfig.requestedModelName);
        assertEquals("AIzaKeyForCard", startedPending.executionConfig.geminiApiKey);

        // Running Task A must remain untouched
        TaskEntry runningTaskA = taskRepository.getTask("task_a");
        assertNotNull(runningTaskA);
        assertEquals(taskAConfig, runningTaskA.executionConfig);
    }

    @Test
    public void resendChooseModel_midRun_appliesExclusivelyToResentCardWithoutMutatingGlobalDefaultsOrRunningTask() throws Exception {
        settingsManager.setGeminiSelected(true);
        settingsManager.setGeminiApiKey("AIzaSyOnlineKey");
        settingsManager.setGeminiModelName("gemini-2.5-flash");
        settingsManager.setModelName("ggml-base.bin");

        MainActivity activity = createMainActivity();

        File runningFile = tempFolder.newFile("running_a.wav");
        File finishedFile = tempFolder.newFile("finished_b.wav");
        TaskExecutionConfig taskAConfig = TaskExecutionConfig.fromSettings(settingsManager, true, "gemini-2.5-flash");
        taskRepository.addTask(runningFile, "task_a", "work_a", taskAConfig, 1000L);
        taskRepository.addTask(finishedFile, "task_b", "work_b", taskAConfig, 2000L);
        taskRepository.updateTaskResult("task_b", TaskStatus.SUCCEEDED, "Old result", "gemini-2.5-flash", 900L);
        Shadows.shadowOf(Looper.getMainLooper()).idle();

        TaskEntry finishedEntry = taskRepository.getTask("task_b");
        assertNotNull(finishedEntry);
        TaskCardUiState finishedUiState = TaskCardUiStateMapper.mapSingle(finishedEntry, "gemini-2.5-flash");

        Method showResend = MainActivity.class.getDeclaredMethod("showResendTaskDialog", TaskCardUiState.class);
        showResend.setAccessible(true);
        showResend.invoke(activity, finishedUiState);
        Shadows.shadowOf(Looper.getMainLooper()).idle();

        AlertDialog resendDialog = (AlertDialog) ShadowDialog.getLatestDialog();
        assertNotNull(resendDialog);
        assertTrue(resendDialog.isShowing());

        // Choose Model button is now VISIBLE and UNLOCKED mid-run
        Button neutralChooseModel = resendDialog.getButton(DialogInterface.BUTTON_NEUTRAL);
        assertEquals(View.VISIBLE, neutralChooseModel.getVisibility());
        neutralChooseModel.performClick();
        Shadows.shadowOf(Looper.getMainLooper()).idle();

        ChooseGeminiModelDialogFragment chooseFrag = (ChooseGeminiModelDialogFragment) activity
                .getSupportFragmentManager()
                .findFragmentByTag("ChooseGeminiModel");
        assertNotNull("ChooseGeminiModelDialogFragment should open mid-run", chooseFrag);
        assertFalse(
                "Resend picker must run with applyToGlobalSettings = false",
                chooseFrag.requireArguments().getBoolean(ChooseGeminiModelDialogFragment.ARG_APPLY_TO_GLOBAL_SETTINGS, true)
        );

        // Select "auto" (index 0) and click Save
        AlertDialog chooseAlert = (AlertDialog) chooseFrag.requireDialog();
        ListView listView = chooseAlert.findViewById(R.id.list_gemini_models);
        assertNotNull(listView);
        listView.performItemClick(listView, 0, 0);
        chooseAlert.getButton(DialogInterface.BUTTON_POSITIVE).performClick();
        Shadows.shadowOf(Looper.getMainLooper()).idle();

        // Global Gemini model must remain untouched ("gemini-2.5-flash")
        assertEquals("Global geminiModelName must remain untouched", "gemini-2.5-flash", settingsManager.getGeminiModelName());
        assertTrue(settingsManager.isGeminiSelected());
        assertEquals("ggml-base.bin", settingsManager.getModelName());

        // Task B must be re-enqueued with "auto" on its own TaskExecutionConfig
        TaskEntry resentB = taskRepository.getTask("task_b");
        assertNotNull(resentB);
        assertEquals(TaskStatus.RUNNING, resentB.status);
        assertNotNull(resentB.executionConfig);
        assertTrue(resentB.executionConfig.useGemini);
        assertEquals("auto", resentB.executionConfig.requestedModelName);

        // Task A must remain completely untouched
        TaskEntry runningA = taskRepository.getTask("task_a");
        assertNotNull(runningA);
        assertEquals(taskAConfig, runningA.executionConfig);
    }

    @Test
    public void completionAutoCopyAndVibration_respectTaskSnapshottedFlagsAfterGlobalTogglesFlippedMidRun() throws IOException {
        MainActivity activity = createMainActivity();

        android.os.Vibrator vibrator;
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.S) {
            android.os.VibratorManager vm = activity.getSystemService(android.os.VibratorManager.class);
            vibrator = vm != null ? vm.getDefaultVibrator() : null;
        } else {
            vibrator = activity.getSystemService(android.os.Vibrator.class);
        }
        org.robolectric.shadows.ShadowVibrator shadowVibrator = vibrator != null ? Shadows.shadowOf(vibrator) : null;
        if (shadowVibrator != null) {
            shadowVibrator.setHasVibrator(true);
        }

        // Snapshot Task 1 with autoCopyOnCompletion = true and vibrateOnCompletion = true
        settingsManager.setAutoCopyEnabled(true);
        settingsManager.setVibrationEnabled(true);
        File file1 = tempFolder.newFile("autocopy_on.wav");
        TaskExecutionConfig cfgOn = TaskExecutionConfig.fromSettings(settingsManager, false, "ggml-base.bin");
        assertTrue(cfgOn.autoCopyOnCompletion);
        assertTrue(cfgOn.vibrateOnCompletion);
        taskRepository.addTask(file1, "task_copy_on", "w_on", cfgOn, 1000L);

        // Snapshot Task 2 with autoCopyOnCompletion = false and vibrateOnCompletion = false
        settingsManager.setAutoCopyEnabled(false);
        settingsManager.setVibrationEnabled(false);
        File file2 = tempFolder.newFile("autocopy_off.wav");
        TaskExecutionConfig cfgOff = TaskExecutionConfig.fromSettings(settingsManager, false, "ggml-base.bin");
        assertFalse(cfgOff.autoCopyOnCompletion);
        assertFalse(cfgOff.vibrateOnCompletion);
        taskRepository.addTask(file2, "task_copy_off", "w_off", cfgOff, 2000L);
        Shadows.shadowOf(Looper.getMainLooper()).idle();

        // Flip BOTH global toggles to FALSE before Task 1 completes -> Task 1 MUST still auto-copy & vibrate!
        settingsManager.setAutoCopyEnabled(false);
        settingsManager.setVibrationEnabled(false);
        if (vibrator != null) {
            vibrator.cancel();
        }
        taskRepository.updateTaskResult("task_copy_on", TaskStatus.SUCCEEDED, "Snapshotted copy yes", "ggml-base.bin", 400L);
        Shadows.shadowOf(Looper.getMainLooper()).idle();
        boolean didVibrate = shadowVibrator != null && shadowVibrator.isVibrating();

        android.content.ClipboardManager clipboard = activity.getSystemService(android.content.ClipboardManager.class);
        assertNotNull(clipboard);
        assertNotNull(clipboard.getPrimaryClip());
        assertEquals("Snapshotted copy yes", clipboard.getPrimaryClip().getItemAt(0).getText().toString());
        if (shadowVibrator != null) {
            assertTrue("Task 1 with vibrateOnCompletion=true must vibrate even after global vibration disabled", didVibrate);
            vibrator.cancel();
        }

        // Flip BOTH global toggles to TRUE before Task 2 completes -> Task 2 MUST NOT overwrite clipboard or vibrate!
        settingsManager.setAutoCopyEnabled(true);
        settingsManager.setVibrationEnabled(true);
        taskRepository.updateTaskResult("task_copy_off", TaskStatus.SUCCEEDED, "Snapshotted copy no", "ggml-base.bin", 500L);
        Shadows.shadowOf(Looper.getMainLooper()).idle();

        assertEquals(
                "Task 2 with autoCopyOnCompletion=false must not overwrite clipboard even though global auto-copy was toggled on",
                "Snapshotted copy yes",
                clipboard.getPrimaryClip().getItemAt(0).getText().toString()
        );
        if (shadowVibrator != null) {
            assertFalse("Task 2 with vibrateOnCompletion=false must not vibrate even after global vibration enabled", shadowVibrator.isVibrating());
        }
    }

    @Test
    public void geminiConfigDialog_withSwitchToGeminiModeFalse_savesKeyWithoutFlippingGlobalOfflineMode() {
        TestActivity activity = createDialogHostActivity();
        settingsManager.setGeminiSelected(false);
        settingsManager.setGeminiApiKey("");

        FragmentManager fm = activity.getSupportFragmentManager();
        String reqKey = "card_scoped_gemini_key";
        final boolean[] configuredResult = new boolean[]{false};
        fm.setFragmentResultListener(reqKey, activity, (key, bundle) ->
                configuredResult[0] = bundle.getBoolean(GeminiConfigDialogFragment.RESULT_SETUP_CONFIGURED, false));

        GeminiConfigDialogFragment dialog = GeminiConfigDialogFragment.newInstance(reqKey, false);
        dialog.show(fm, "GeminiConfig");
        fm.executePendingTransactions();

        AlertDialog alert = (AlertDialog) dialog.requireDialog();
        EditText keyInput = alert.findViewById(R.id.edit_text_api_key);
        assertNotNull(keyInput);
        keyInput.setText("AIzaCardOnlyKey");
        alert.getButton(DialogInterface.BUTTON_POSITIVE).performClick();
        Shadows.shadowOf(Looper.getMainLooper()).idle();

        assertTrue(configuredResult[0]);
        assertEquals("AIzaCardOnlyKey", settingsManager.getGeminiApiKey());
        assertFalse("Card-scoped GeminiConfigDialog must NOT flip global isGeminiSelected", settingsManager.isGeminiSelected());
    }

    @Test
    public void isOfflineTransactionOrShareEventActive_whenOfflineTaskRunning_returnsTrueAndBlocksModelChangeWithToast() throws IOException {
        MainActivity activity = createMainActivity();
        MainViewModel mainViewModel = new ViewModelProvider(activity).get(MainViewModel.class);
        SettingsViewModel settingsVm = new ViewModelProvider(activity).get(SettingsViewModel.class);
        settingsVm.setAdditionalLockChecker(mainViewModel::isExecutionBusy);

        settingsManager.setGeminiSelected(false);
        settingsManager.setModelName("ggml-base.bin");

        File file = tempFolder.newFile("offline_running.wav");
        TaskExecutionConfig offlineConfig = new TaskExecutionConfig(false, "ggml-base.bin", "auto", "", true, 30, true, false);
        taskRepository.addTask(file, "task_offline_running", "w1", offlineConfig, 1000L);
        Shadows.shadowOf(Looper.getMainLooper()).idle();

        assertTrue("Offline transaction must report active", mainViewModel.isOfflineTransactionOrShareEventActive());

        // Attempting to change offline model via SettingsViewModel while offline transaction is active must be blocked
        settingsVm.setCurrentModelName("ggml-small.bin");
        Shadows.shadowOf(Looper.getMainLooper()).idle();
        assertEquals("Global model must remain ggml-base.bin", "ggml-base.bin", settingsManager.getModelName());
    }

    @Test
    public void isOfflineTransactionOrShareEventActive_whenShareEventActiveInOfflineMode_returnsTrueAndBlocksModelChangeWithToast() throws IOException {
        MainActivity activity = createMainActivity();
        MainViewModel mainViewModel = new ViewModelProvider(activity).get(MainViewModel.class);
        SettingsViewModel settingsVm = new ViewModelProvider(activity).get(SettingsViewModel.class);
        settingsVm.setAdditionalLockChecker(mainViewModel::isExecutionBusy);

        settingsManager.setGeminiSelected(false);
        settingsManager.setModelName("ggml-base.bin");

        File pendingFile = tempFolder.newFile("pending_share.wav");
        mainViewModel.updateExecutionState(AppExecutionState.TRANSCRIBING);
        mainViewModel.setPendingSharedModelTaskEventForTesting(new MainViewModel.PendingSharedModelTaskEvent("task_pending_share", pendingFile));
        Shadows.shadowOf(Looper.getMainLooper()).idle();

        assertTrue("Share event in offline mode must report active", mainViewModel.isOfflineTransactionOrShareEventActive());

        // Attempting to change offline model while share event is active in offline mode must be blocked
        settingsVm.setCurrentModelName("ggml-small.bin");
        Shadows.shadowOf(Looper.getMainLooper()).idle();
        assertEquals("Global model must remain ggml-base.bin", "ggml-base.bin", settingsManager.getModelName());
    }

    @Test
    public void isOfflineTransactionOrShareEventActive_whenPendingShareEventHandled_unlocksConfiguration() throws IOException {
        MainActivity activity = createMainActivity();
        MainViewModel mainViewModel = new ViewModelProvider(activity).get(MainViewModel.class);
        SettingsViewModel settingsVm = new ViewModelProvider(activity).get(SettingsViewModel.class);
        settingsVm.setAdditionalLockChecker(mainViewModel::isExecutionBusy);

        settingsManager.setGeminiSelected(false);
        settingsManager.setModelName("ggml-base.bin");

        File pendingFile = tempFolder.newFile("pending_share_handled.wav");
        mainViewModel.startPendingModelTask("task_pending_share_handled", pendingFile, null, false);
        Shadows.shadowOf(Looper.getMainLooper()).idle();

        taskRepository.removeTask("task_pending_share_handled");
        mainViewModel.consumePendingSharedModelTaskEvent();
        Shadows.shadowOf(Looper.getMainLooper()).idle();

        assertFalse("Handled pending event with no running tasks must NOT block offline model change", mainViewModel.isOfflineTransactionOrShareEventActive());
        assertEquals("isExecutionBusy LiveData must immediately emit false when pending event handled", Boolean.FALSE, mainViewModel.isExecutionBusy.getValue());
    }

    @Test
    public void isOfflineTransactionOrShareEventActive_whenOfflineTaskModelMissing_doesNotBlockModelChangeWhenOnlineMode() throws IOException {
        MainActivity activity = createMainActivity();
        MainViewModel mainViewModel = new ViewModelProvider(activity).get(MainViewModel.class);
        SettingsViewModel settingsVm = new ViewModelProvider(activity).get(SettingsViewModel.class);
        settingsVm.setAdditionalLockChecker(mainViewModel::isExecutionBusy);

        settingsManager.setGeminiSelected(true);
        settingsManager.setModelName("ggml-base.bin");

        File file = tempFolder.newFile("offline_missing.wav");
        taskRepository.addPendingModelTask(file, "task_offline_missing", "ggml-base.bin", 1000L);
        Shadows.shadowOf(Looper.getMainLooper()).idle();

        assertFalse("Pending MODEL_MISSING task in online mode must NOT block model change", mainViewModel.isOfflineTransactionOrShareEventActive());

        settingsVm.setCurrentModelName("ggml-small.bin");
        Shadows.shadowOf(Looper.getMainLooper()).idle();
        assertEquals("Global model must update to ggml-small.bin", "ggml-small.bin", settingsManager.getModelName());
    }

    @Test
    public void isExecutionBusy_whenModelMissingTaskExists_returnsFalseAndLeavesGeneralControlsUnlocked() throws IOException {
        MainActivity activity = createMainActivity();
        MainViewModel mainViewModel = new ViewModelProvider(activity).get(MainViewModel.class);

        File file = tempFolder.newFile("model_missing_parked.wav");
        taskRepository.addPendingModelTask(file, "task_parked_missing", "ggml-base.bin", 1000L);
        Shadows.shadowOf(Looper.getMainLooper()).idle();

        assertFalse("Parked MODEL_MISSING task must NOT lock general app execution busy state", mainViewModel.isExecutionBusy());
    }
}
