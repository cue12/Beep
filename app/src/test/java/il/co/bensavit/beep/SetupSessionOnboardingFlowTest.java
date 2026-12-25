package il.co.bensavit.beep;

import android.app.Activity;
import android.app.Application;
import android.content.DialogInterface;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.os.Looper;
import android.view.KeyEvent;
import android.view.View;
import android.widget.ListView;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.appcompat.app.AlertDialog;
import androidx.fragment.app.DialogFragment;
import androidx.lifecycle.ViewModelProvider;

import com.google.common.util.concurrent.MoreExecutors;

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
import org.robolectric.shadows.ShadowActivity;
import org.robolectric.shadows.ShadowDialog;

import com.google.android.material.snackbar.Snackbar;

import java.io.File;
import java.lang.reflect.Field;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import il.co.bensavit.beep.app.App;
import il.co.bensavit.beep.data.ModelRepository;
import il.co.bensavit.beep.data.SettingsManager;
import il.co.bensavit.beep.data.SharedHistoryStorage;
import il.co.bensavit.beep.data.TaskRepository;
import il.co.bensavit.beep.ui.ModelPickerAndDownloader;
import il.co.bensavit.beep.ui.TutorialManager;
import il.co.bensavit.beep.ui.dialogs.DownloadProgressDialogFragment;
import il.co.bensavit.beep.ui.dialogs.PendingSharedModelTaskDialogFragment;
import il.co.bensavit.beep.ui.dialogs.SetupSessionDialogFragment;
import il.co.bensavit.beep.utils.StorageUtils;
import uk.co.samuelwall.materialtaptargetprompt.MaterialTapTargetSequence;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

/**
 * End-to-end Robolectric tests verifying onboarding setup dialog routing, background download
 * choreography with the interactive tutorial, singleTask ACTION_MAIN re-entry guards, and
 * DownloadProgressDialogFragment background-dismissal state.
 */
@RunWith(RobolectricTestRunner.class)
@Config(application = SetupSessionOnboardingFlowTest.OnboardingTestApp.class)
public class SetupSessionOnboardingFlowTest {

    public static class ControllableModelRepository extends ModelRepository {
        @Nullable
        public String lastRequestedModelName;
        public boolean lastInitializeNativeContext;
        @Nullable
        public ModelLoadCallback activeCallback;
        @Nullable
        public Uri lastImportedUri;
        public final AtomicInteger cancelCalls = new AtomicInteger(0);
        public final AtomicInteger loadCalls = new AtomicInteger(0);
        public final AtomicInteger importCalls = new AtomicInteger(0);

        public ControllableModelRepository(
                @NonNull Application application,
                @Nullable SettingsManager settingsManager,
                @NonNull ExecutorService executorService
        ) {
            super(application, settingsManager, executorService);
        }

        @Override
        public void loadLocalModel(String modelName, boolean initializeNativeContext, ModelLoadCallback callback) {
            loadCalls.incrementAndGet();
            lastRequestedModelName = modelName;
            lastInitializeNativeContext = initializeNativeContext;
            activeCallback = callback;
        }

        @Override
        public void importModelFromUri(
                @NonNull Uri uri,
                @Nullable String customTargetFileName,
                boolean initializeNativeContext,
                ModelLoadCallback callback
        ) {
            importCalls.incrementAndGet();
            lastImportedUri = uri;
            lastInitializeNativeContext = initializeNativeContext;
            activeCallback = callback;
        }

        @Override
        public void cancelDownload() {
            cancelCalls.incrementAndGet();
        }
    }

    public static class OnboardingTestApp extends App {
        private static SettingsManager currentSettingsManager;
        private static ControllableModelRepository currentModelRepository;
        private static ExecutorService currentExecutorService;
        private static SharedHistoryStorage currentSharedHistoryStorage;

        @Override
        public void onCreate() {
            StorageUtils.ensureDirectoriesExist(this);
            currentSettingsManager = new SettingsManager(this);
            currentExecutorService = MoreExecutors.newDirectExecutorService();
            currentModelRepository = new ControllableModelRepository(this, currentSettingsManager, currentExecutorService);
            currentSharedHistoryStorage = new SharedHistoryStorage(this, currentExecutorService);
            resetState();
        }

        static void resetState() {
            currentSettingsManager.setTutorialShown(false);
            currentSettingsManager.setGeminiSelected(false);
            currentSettingsManager.setGeminiApiKey("");
            currentSettingsManager.setModelName("ggml-base.bin");
            currentModelRepository.lastRequestedModelName = null;
            currentModelRepository.lastImportedUri = null;
            currentModelRepository.activeCallback = null;
            currentModelRepository.cancelCalls.set(0);
            currentModelRepository.loadCalls.set(0);
            currentModelRepository.importCalls.set(0);
        }

        @Override
        public SettingsManager getSettingsManager() {
            return currentSettingsManager;
        }

        @Override
        public ModelRepository getModelRepository() {
            return currentModelRepository;
        }

        @Override
        public ExecutorService getExecutorService() {
            return currentExecutorService;
        }

        @Override
        public SharedHistoryStorage getSharedHistoryStorage() {
            return currentSharedHistoryStorage;
        }
    }

    private SettingsManager settingsManager;
    private ControllableModelRepository modelRepository;
    @Nullable
    private ActivityController<MainActivity> activityController;

    @Before
    public void setUp() {
        OnboardingTestApp app = (OnboardingTestApp) RuntimeEnvironment.getApplication();
        OnboardingTestApp.resetState();
        settingsManager = app.getSettingsManager();
        modelRepository = (ControllableModelRepository) app.getModelRepository();
        TaskRepository.getInstance(app).clearAllTasks();
        ShadowDialog.reset();
    }

    @After
    public void tearDown() {
        if (activityController != null) {
            activityController.destroy();
            activityController = null;
        }
        TaskRepository.getInstance(RuntimeEnvironment.getApplication()).clearAllTasks();
        ShadowDialog.reset();
    }

    private MainActivity launchMainActionActivity() {
        Intent mainIntent = new Intent(Intent.ACTION_MAIN);
        activityController = Robolectric.buildActivity(MainActivity.class, mainIntent).setup();
        MainActivity activity = activityController.get();
        activity.getSupportFragmentManager().executePendingTransactions();
        Shadows.shadowOf(Looper.getMainLooper()).idle();
        return activity;
    }

    private void layoutOutputCard(MainActivity activity) {
        View root = activity.getWindow().getDecorView();
        root.measure(
                View.MeasureSpec.makeMeasureSpec(1080, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(1920, View.MeasureSpec.EXACTLY)
        );
        root.layout(0, 0, 1080, 1920);
        View outputCard = activity.findViewById(R.id.outputCard);
        assertNotNull(outputCard);
        assertTrue("outputCard should have non-zero width after layout", outputCard.getWidth() > 0);
    }

    private void restoreWindowFocus() {
        assertNotNull(activityController);
        activityController.windowFocusChanged(true);
        Shadows.shadowOf(Looper.getMainLooper()).idle();
    }

    @Nullable
    private MaterialTapTargetSequence getActiveTutorialSequence(MainActivity activity) throws Exception {
        Field field = MainActivity.class.getDeclaredField("activeTutorialSequence");
        field.setAccessible(true);
        return (MaterialTapTargetSequence) field.get(activity);
    }

    @Nullable
    private String getActiveSnackbarText(MainActivity activity) throws Exception {
        Field field = MainActivity.class.getDeclaredField("activeSnackbar");
        field.setAccessible(true);
        Snackbar snackbar = (Snackbar) field.get(activity);
        if (snackbar == null) {
            return null;
        }
        TextView tv = snackbar.getView().findViewById(com.google.android.material.R.id.snackbar_text);
        return tv != null && tv.getText() != null ? tv.getText().toString() : null;
    }

    @Test
    public void downloadLargeModelFromOnlineBareState_switchesOfflineWithoutPrematureModelPersistence() {
        settingsManager.setGeminiSelected(true);
        settingsManager.setGeminiApiKey("");
        settingsManager.setModelName("ggml-base.bin");
        assertTrue("Online mode with empty key must be bare state", settingsManager.isBareState());

        MainActivity activity = launchMainActionActivity();
        SetupSessionDialogFragment setupDialog = (SetupSessionDialogFragment) activity
                .getSupportFragmentManager()
                .findFragmentByTag(SetupSessionDialogFragment.TAG);
        assertNotNull("SetupSessionDialogFragment should be shown on bare ACTION_MAIN", setupDialog);

        AlertDialog dialog = (AlertDialog) setupDialog.getDialog();
        assertNotNull(dialog);
        dialog.getButton(DialogInterface.BUTTON_POSITIVE).performClick();
        activity.getSupportFragmentManager().executePendingTransactions();
        Shadows.shadowOf(Looper.getMainLooper()).idle();

        assertFalse("Downloading Large model must switch mode to offline", settingsManager.isGeminiSelected());
        assertEquals("ggml-large.bin", modelRepository.lastRequestedModelName);
        assertEquals(
                "Model name must NOT be prematurely persisted before download succeeds",
                "ggml-base.bin",
                settingsManager.getModelName()
        );

        assertNotNull(modelRepository.activeCallback);
        modelRepository.activeCallback.onDownloadStarted("ggml-large.bin");
        modelRepository.activeCallback.onDownloadFinished();
        modelRepository.activeCallback.onError("ggml-large.bin", true, false);
        modelRepository.activeCallback.onComplete(false);
        Shadows.shadowOf(Looper.getMainLooper()).idle();

        assertEquals(
                "Failed download must keep previous model name intact",
                "ggml-base.bin",
                settingsManager.getModelName()
        );
    }

    @Test
    public void downloadLargeModel_suppressesModalDialogsWhileTutorialStartsAndShowsProgressAfterSkip() throws Exception {
        MainActivity activity = launchMainActionActivity();
        layoutOutputCard(activity);

        SetupSessionDialogFragment setupDialog = (SetupSessionDialogFragment) activity
                .getSupportFragmentManager()
                .findFragmentByTag(SetupSessionDialogFragment.TAG);
        assertNotNull(setupDialog);

        AlertDialog dialog = (AlertDialog) setupDialog.getDialog();
        assertNotNull(dialog);
        dialog.getButton(DialogInterface.BUTTON_POSITIVE).performClick();
        activity.getSupportFragmentManager().executePendingTransactions();
        Shadows.shadowOf(Looper.getMainLooper()).idle();
        restoreWindowFocus();

        // ModelLoadingDialogFragment must be suppressed so it does not block the tutorial
        assertNull(
                "ModelLoadingDialogFragment must not block the onboarding tutorial",
                activity.getSupportFragmentManager().findFragmentByTag("ModelLoading")
        );

        // Simulate download starting on background thread
        assertNotNull(modelRepository.activeCallback);
        modelRepository.activeCallback.onDownloadStarted("ggml-large.bin");
        Shadows.shadowOf(Looper.getMainLooper()).idle();

        // DownloadProgressDialogFragment must also be suppressed while tutorial is active
        assertNull(
                "DownloadProgressDialogFragment must not block the onboarding tutorial",
                activity.getSupportFragmentManager().findFragmentByTag("DownloadProgress")
        );

        MaterialTapTargetSequence sequence = getActiveTutorialSequence(activity);
        assertNotNull("Interactive tutorial sequence should have started cleanly", sequence);

        // Trigger the real tutorial skip path via back press on the active prompt view
        View promptView = TutorialManager.findActivePromptView(activity);
        assertNotNull("Active tutorial prompt view should be attached", promptView);
        KeyEvent backDown = new KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_BACK);
        KeyEvent backUp = new KeyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_BACK);
        promptView.dispatchKeyEventPreIme(backDown);
        promptView.dispatchKeyEventPreIme(backUp);
        activity.getSupportFragmentManager().executePendingTransactions();
        Shadows.shadowOf(Looper.getMainLooper()).idle();

        assertTrue("Skipping tutorial must mark tutorialShown=true", settingsManager.isTutorialShown());
        assertNull("Active tutorial sequence should be cleared on skip", getActiveTutorialSequence(activity));
        assertNotNull(
                "DownloadProgressDialogFragment should appear immediately via onTutorialSkipped while download is active",
                activity.getSupportFragmentManager().findFragmentByTag("DownloadProgress")
        );
    }

    @Test
    public void singleTaskMainReentry_doesNotReopenSetupDialogWhileDownloadActive() {
        MainActivity activity = launchMainActionActivity();

        // Simulate setup dialog acted on and download in progress while still in bare state and tutorial not shown
        Bundle result = new Bundle();
        result.putString(SetupSessionDialogFragment.RESULT_ACTION, SetupSessionDialogFragment.ACTION_DOWNLOAD_LARGE_MODEL);
        DialogFragment setupDialog = (DialogFragment) activity.getSupportFragmentManager()
                .findFragmentByTag(SetupSessionDialogFragment.TAG);
        assertNotNull(setupDialog);
        setupDialog.dismissAllowingStateLoss();
        activity.getSupportFragmentManager().executePendingTransactions();

        activity.getSupportFragmentManager().setFragmentResult(SetupSessionDialogFragment.REQUEST_KEY, result);
        Shadows.shadowOf(Looper.getMainLooper()).idle();

        assertNotNull(modelRepository.activeCallback);
        modelRepository.activeCallback.onDownloadStarted("ggml-large.bin");
        Shadows.shadowOf(Looper.getMainLooper()).idle();

        assertTrue(settingsManager.isBareState());
        assertFalse(settingsManager.isTutorialShown());

        assertNotNull(activityController);
        activityController.newIntent(new Intent(Intent.ACTION_MAIN));
        activity.getSupportFragmentManager().executePendingTransactions();
        Shadows.shadowOf(Looper.getMainLooper()).idle();

        assertNull(
                "SetupSessionDialogFragment must not re-open on singleTask ACTION_MAIN while download is active",
                activity.getSupportFragmentManager().findFragmentByTag(SetupSessionDialogFragment.TAG)
        );
    }

    @Test
    public void downloadProgressDialog_runInBackgroundAndCancelSemantics() {
        settingsManager.setTutorialShown(true);
        MainActivity activity = launchMainActionActivity();
        MainViewModel viewModel = new ViewModelProvider(activity).get(MainViewModel.class);

        viewModel.loadLocalModel("ggml-large.bin", true, null);
        assertNotNull(modelRepository.activeCallback);
        modelRepository.activeCallback.onDownloadStarted("ggml-large.bin");
        Shadows.shadowOf(Looper.getMainLooper()).idle();

        DownloadProgressDialogFragment progressFragment = (DownloadProgressDialogFragment) activity
                .getSupportFragmentManager()
                .findFragmentByTag("DownloadProgress");
        assertNotNull("DownloadProgressDialogFragment should show when download starts", progressFragment);

        AlertDialog dialog = (AlertDialog) progressFragment.getDialog();
        assertNotNull(dialog);
        assertEquals(
                activity.getString(R.string.button_hide_download),
                dialog.getButton(DialogInterface.BUTTON_POSITIVE).getText().toString()
        );

        // Clicking "Run in Background" hides dialog without cancelling download
        dialog.getButton(DialogInterface.BUTTON_POSITIVE).performClick();
        activity.getSupportFragmentManager().executePendingTransactions();
        Shadows.shadowOf(Looper.getMainLooper()).idle();

        assertEquals("Backgrounding dialog must not cancel download", 0, modelRepository.cancelCalls.get());
        assertTrue("Background-dismissed flag should be set", viewModel.isDownloadDialogDismissedToBackground());

        // Resuming activity must NOT forcefully re-open DownloadProgressDialogFragment
        assertNotNull(activityController);
        activityController.pause().resume();
        activity.getSupportFragmentManager().executePendingTransactions();
        Shadows.shadowOf(Looper.getMainLooper()).idle();

        assertNull(
                "DownloadProgressDialogFragment must stay hidden on onResume after user backgrounded it",
                activity.getSupportFragmentManager().findFragmentByTag("DownloadProgress")
        );

        // Entering native loading while background-dismissed must NOT pop a blocking ModelLoadingDialogFragment
        modelRepository.activeCallback.onDownloadFinished();
        activity.getSupportFragmentManager().executePendingTransactions();
        Shadows.shadowOf(Looper.getMainLooper()).idle();
        assertNull(
                "ModelLoadingDialogFragment must stay hidden when download was dismissed to background",
                activity.getSupportFragmentManager().findFragmentByTag("ModelLoading")
        );

        // Finishing the download resets the background-dismissed flag for subsequent downloads
        modelRepository.activeCallback.onComplete(true);
        Shadows.shadowOf(Looper.getMainLooper()).idle();
        assertFalse(viewModel.isDownloadDialogDismissedToBackground());

        // Starting a new download shows the dialog again, and clicking Cancel cancels the download
        viewModel.loadLocalModel("ggml-large.bin", true, null);
        modelRepository.activeCallback.onDownloadStarted("ggml-large.bin");
        Shadows.shadowOf(Looper.getMainLooper()).idle();

        DownloadProgressDialogFragment secondDialogFragment = (DownloadProgressDialogFragment) activity
                .getSupportFragmentManager()
                .findFragmentByTag("DownloadProgress");
        assertNotNull("New download should display DownloadProgressDialogFragment again", secondDialogFragment);
        AlertDialog secondDialog = (AlertDialog) secondDialogFragment.getDialog();
        assertNotNull(secondDialog);

        secondDialog.getButton(DialogInterface.BUTTON_NEGATIVE).performClick();
        Shadows.shadowOf(Looper.getMainLooper()).idle();
        assertEquals("Cancel button must invoke cancelDownload", 1, modelRepository.cancelCalls.get());
    }

    @Test
    public void downloadProgressDialog_onCancelMarksBackgroundDismissedWithoutCancellingDownload() {
        settingsManager.setTutorialShown(true);
        MainActivity activity = launchMainActionActivity();
        MainViewModel viewModel = new ViewModelProvider(activity).get(MainViewModel.class);

        viewModel.loadLocalModel("ggml-large.bin", true, null);
        assertNotNull(modelRepository.activeCallback);
        modelRepository.activeCallback.onDownloadStarted("ggml-large.bin");
        Shadows.shadowOf(Looper.getMainLooper()).idle();

        DownloadProgressDialogFragment progressFragment = (DownloadProgressDialogFragment) activity
                .getSupportFragmentManager()
                .findFragmentByTag("DownloadProgress");
        assertNotNull(progressFragment);
        AlertDialog dialog = (AlertDialog) progressFragment.getDialog();
        assertNotNull(dialog);

        dialog.cancel();
        activity.getSupportFragmentManager().executePendingTransactions();
        Shadows.shadowOf(Looper.getMainLooper()).idle();

        assertEquals(0, modelRepository.cancelCalls.get());
        assertTrue(viewModel.isDownloadDialogDismissedToBackground());
    }

    @Test
    public void chooseOtherModel_opensPickerWithoutStartingTutorialUntilPickerCancelled() throws Exception {
        MainActivity activity = launchMainActionActivity();
        layoutOutputCard(activity);

        SetupSessionDialogFragment setupDialog = (SetupSessionDialogFragment) activity
                .getSupportFragmentManager()
                .findFragmentByTag(SetupSessionDialogFragment.TAG);
        assertNotNull(setupDialog);

        AlertDialog dialog = (AlertDialog) setupDialog.getDialog();
        assertNotNull(dialog);
        dialog.getButton(DialogInterface.BUTTON_NEUTRAL).performClick();
        activity.getSupportFragmentManager().executePendingTransactions();
        Shadows.shadowOf(Looper.getMainLooper()).idle();

        // ModelPickerAndDownloader AlertDialog should be showing, and tutorial MUST NOT have started yet
        AlertDialog pickerDialog = (AlertDialog) ShadowDialog.getLatestDialog();
        assertNotNull("ModelPickerAndDownloader dialog should open", pickerDialog);
        assertTrue("ModelPickerAndDownloader dialog should be showing", pickerDialog.isShowing());
        assertNull(
                "Tutorial must not start while ModelPickerAndDownloader is open",
                getActiveTutorialSequence(activity)
        );

        // Dismiss/cancel picker -> tutorial should now start once window focus returns
        pickerDialog.getButton(DialogInterface.BUTTON_NEGATIVE).performClick();
        Shadows.shadowOf(Looper.getMainLooper()).idle();
        restoreWindowFocus();

        assertNotNull(
                "Tutorial should start after ModelPickerAndDownloader is cancelled",
                getActiveTutorialSequence(activity)
        );
    }

    @Test
    public void downloadLargeModel_successEmitsSingleModelLoadedReadyUserMessage() {
        MainActivity activity = launchMainActionActivity();
        MainViewModel viewModel = new ViewModelProvider(activity).get(MainViewModel.class);

        AtomicInteger readyMessageCount = new AtomicInteger(0);
        AtomicReference<String> lastMessage = new AtomicReference<>();
        viewModel.userMessage.observe(activity, msg -> {
            if (msg != null && msg.message != null) {
                lastMessage.set(msg.message);
                if (msg.message.contains("ggml-large.bin")) {
                    readyMessageCount.incrementAndGet();
                }
            }
        });

        SetupSessionDialogFragment setupDialog = (SetupSessionDialogFragment) activity
                .getSupportFragmentManager()
                .findFragmentByTag(SetupSessionDialogFragment.TAG);
        assertNotNull(setupDialog);
        AlertDialog dialog = (AlertDialog) setupDialog.getDialog();
        assertNotNull(dialog);

        dialog.getButton(DialogInterface.BUTTON_POSITIVE).performClick();
        Shadows.shadowOf(Looper.getMainLooper()).idle();

        assertNotNull(modelRepository.activeCallback);
        modelRepository.activeCallback.onDownloadStarted("ggml-large.bin");
        modelRepository.activeCallback.onDownloadFinished();
        modelRepository.activeCallback.onSuccess("ggml-large.bin");
        modelRepository.activeCallback.onComplete(true);
        Shadows.shadowOf(Looper.getMainLooper()).idle();

        assertEquals("ggml-large.bin", settingsManager.getModelName());
        assertEquals("Model ready message should be emitted exactly once", 1, readyMessageCount.get());
        assertEquals(activity.getString(R.string.model_loaded_ready, "ggml-large.bin"), lastMessage.get());
    }

    @Test
    public void backgroundedDownload_tappingToolbarReopensProgressDialogAndAllowsCancel() {
        settingsManager.setTutorialShown(true);
        MainActivity activity = launchMainActionActivity();
        MainViewModel viewModel = new ViewModelProvider(activity).get(MainViewModel.class);

        viewModel.loadLocalModel("ggml-large.bin", true, null);
        assertNotNull(modelRepository.activeCallback);
        modelRepository.activeCallback.onDownloadStarted("ggml-large.bin");
        Shadows.shadowOf(Looper.getMainLooper()).idle();

        DownloadProgressDialogFragment progressFragment = (DownloadProgressDialogFragment) activity
                .getSupportFragmentManager()
                .findFragmentByTag("DownloadProgress");
        assertNotNull(progressFragment);
        AlertDialog dialog = (AlertDialog) progressFragment.getDialog();
        assertNotNull(dialog);

        dialog.getButton(DialogInterface.BUTTON_POSITIVE).performClick();
        activity.getSupportFragmentManager().executePendingTransactions();
        Shadows.shadowOf(Looper.getMainLooper()).idle();
        assertTrue(viewModel.isDownloadDialogDismissedToBackground());
        assertNull(activity.getSupportFragmentManager().findFragmentByTag("DownloadProgress"));

        // Tapping toolbar while offline download is active must restore DownloadProgressDialogFragment
        activity.findViewById(R.id.toolbar).performClick();
        activity.getSupportFragmentManager().executePendingTransactions();
        Shadows.shadowOf(Looper.getMainLooper()).idle();

        assertFalse(viewModel.isDownloadDialogDismissedToBackground());
        DownloadProgressDialogFragment reopened = (DownloadProgressDialogFragment) activity
                .getSupportFragmentManager()
                .findFragmentByTag("DownloadProgress");
        assertNotNull("Tapping toolbar during background download should reopen progress dialog", reopened);

        AlertDialog reopenedDialog = (AlertDialog) reopened.getDialog();
        assertNotNull(reopenedDialog);
        reopenedDialog.getButton(DialogInterface.BUTTON_NEGATIVE).performClick();
        Shadows.shadowOf(Looper.getMainLooper()).idle();
        assertEquals("User should be able to cancel after reopening progress dialog", 1, modelRepository.cancelCalls.get());
    }

    @Test
    public void downloadProgressDialog_cancelFollowedByOnCancelBeforeDismissDoesNotMarkBackgroundDismissed() {
        settingsManager.setTutorialShown(true);
        MainActivity activity = launchMainActionActivity();
        MainViewModel viewModel = new ViewModelProvider(activity).get(MainViewModel.class);

        viewModel.loadLocalModel("ggml-large.bin", true, null);
        assertNotNull(modelRepository.activeCallback);
        modelRepository.activeCallback.onDownloadStarted("ggml-large.bin");
        Shadows.shadowOf(Looper.getMainLooper()).idle();

        DownloadProgressDialogFragment progressFragment = (DownloadProgressDialogFragment) activity
                .getSupportFragmentManager()
                .findFragmentByTag("DownloadProgress");
        assertNotNull(progressFragment);
        AlertDialog dialog = (AlertDialog) progressFragment.getDialog();
        assertNotNull(dialog);

        // Rapidly click Cancel and trigger cancel before async AlertDialog dismissal runs
        dialog.getButton(DialogInterface.BUTTON_NEGATIVE).performClick();
        dialog.cancel();
        activity.getSupportFragmentManager().executePendingTransactions();
        Shadows.shadowOf(Looper.getMainLooper()).idle();

        assertEquals(1, modelRepository.cancelCalls.get());
        assertFalse(
                "onCancel after Cancel button must not flip downloadDialogDismissedToBackground to true",
                viewModel.isDownloadDialogDismissedToBackground()
        );
    }

    @Test
    public void singleTaskMainReentry_doesNotRestartActiveTutorialOrTriggerDuringModelPicker() throws Exception {
        MainActivity activity = launchMainActionActivity();
        layoutOutputCard(activity);

        SetupSessionDialogFragment setupDialog = (SetupSessionDialogFragment) activity
                .getSupportFragmentManager()
                .findFragmentByTag(SetupSessionDialogFragment.TAG);
        assertNotNull(setupDialog);
        AlertDialog dialog = (AlertDialog) setupDialog.getDialog();
        assertNotNull(dialog);

        // Open ModelPickerAndDownloader (plain AlertDialog)
        dialog.getButton(DialogInterface.BUTTON_NEUTRAL).performClick();
        activity.getSupportFragmentManager().executePendingTransactions();
        Shadows.shadowOf(Looper.getMainLooper()).idle();

        AlertDialog pickerDialog = (AlertDialog) ShadowDialog.getLatestDialog();
        assertNotNull(pickerDialog);
        assertTrue(pickerDialog.isShowing());

        // singleTask ACTION_MAIN re-entry while picker is open must not start tutorial
        assertNotNull(activityController);
        activityController.newIntent(new Intent(Intent.ACTION_MAIN));
        Shadows.shadowOf(Looper.getMainLooper()).idle();
        assertNull(
                "ACTION_MAIN re-entry must not start tutorial while ModelPickerAndDownloader is open",
                getActiveTutorialSequence(activity)
        );

        // Cancel picker -> tutorial starts
        pickerDialog.getButton(DialogInterface.BUTTON_NEGATIVE).performClick();
        Shadows.shadowOf(Looper.getMainLooper()).idle();
        restoreWindowFocus();

        MaterialTapTargetSequence initialSequence = getActiveTutorialSequence(activity);
        assertNotNull("Tutorial should start after picker is cancelled", initialSequence);

        // singleTask ACTION_MAIN re-entry while tutorial is running must not restart sequence
        activityController.newIntent(new Intent(Intent.ACTION_MAIN));
        Shadows.shadowOf(Looper.getMainLooper()).idle();
        assertSame(
                "ACTION_MAIN re-entry must keep the existing tutorial sequence running instead of restarting it",
                initialSequence,
                getActiveTutorialSequence(activity)
        );
    }

    @Test
    public void downloadLargeModel_failedBeforeTutorialStartsDoesNotShowBackgroundDownloadSnackbar() throws Exception {
        MainActivity activity = launchMainActionActivity();
        layoutOutputCard(activity);

        SetupSessionDialogFragment setupDialog = (SetupSessionDialogFragment) activity
                .getSupportFragmentManager()
                .findFragmentByTag(SetupSessionDialogFragment.TAG);
        assertNotNull(setupDialog);
        AlertDialog dialog = (AlertDialog) setupDialog.getDialog();
        assertNotNull(dialog);

        dialog.getButton(DialogInterface.BUTTON_POSITIVE).performClick();
        activity.getSupportFragmentManager().executePendingTransactions();
        Shadows.shadowOf(Looper.getMainLooper()).idle();

        // Fail the download BEFORE window focus returns and tutorial starts
        assertNotNull(modelRepository.activeCallback);
        modelRepository.activeCallback.onError("ggml-large.bin", true, false);
        modelRepository.activeCallback.onComplete(false);
        Shadows.shadowOf(Looper.getMainLooper()).idle();

        restoreWindowFocus();
        assertNotNull("Tutorial should still start", getActiveTutorialSequence(activity));
        String snackbarText = getActiveSnackbarText(activity);
        assertNotEquals(
                "Failed download must not show 'Downloading Large Offline Model in background...' snackbar",
                activity.getString(R.string.tutorial_setup_download_started),
                snackbarText
        );
    }

    @Test
    public void chooseOtherModel_importLocalModelFlowStartsTutorialOnceWithoutLeakingCallback() throws Exception {
        MainActivity activity = launchMainActionActivity();
        layoutOutputCard(activity);

        SetupSessionDialogFragment setupDialog = (SetupSessionDialogFragment) activity
                .getSupportFragmentManager()
                .findFragmentByTag(SetupSessionDialogFragment.TAG);
        assertNotNull(setupDialog);
        AlertDialog dialog = (AlertDialog) setupDialog.getDialog();
        assertNotNull(dialog);

        dialog.getButton(DialogInterface.BUTTON_NEUTRAL).performClick();
        activity.getSupportFragmentManager().executePendingTransactions();
        Shadows.shadowOf(Looper.getMainLooper()).idle();

        AlertDialog pickerDialog = (AlertDialog) ShadowDialog.getLatestDialog();
        assertNotNull(pickerDialog);
        ListView listView = pickerDialog.getListView();
        assertNotNull(listView);

        int importPosition = -1;
        for (int i = 0; i < listView.getAdapter().getCount(); i++) {
            if (ModelPickerAndDownloader.ACTION_IMPORT_LOCAL_MODEL.equals(listView.getAdapter().getItem(i))) {
                importPosition = i;
                break;
            }
        }
        assertTrue("Import Local Model row should exist in ModelPickerAndDownloader", importPosition >= 0);

        listView.performItemClick(listView.getChildAt(0), importPosition, listView.getAdapter().getItemId(importPosition));
        Shadows.shadowOf(Looper.getMainLooper()).idle();

        ShadowActivity shadowActivity = Shadows.shadowOf(activity);
        ShadowActivity.IntentForResult startedPicker = shadowActivity.getNextStartedActivityForResult();
        assertNotNull("SAF OpenDocument picker should be launched", startedPicker);

        // Return a valid URI and complete the import
        Intent resultData = new Intent().setData(Uri.parse("content://test/custom-model.bin"));
        shadowActivity.receiveResult(startedPicker.intent, Activity.RESULT_OK, resultData);
        Shadows.shadowOf(Looper.getMainLooper()).idle();

        assertEquals(1, modelRepository.importCalls.get());
        assertNotNull(modelRepository.activeCallback);
        modelRepository.activeCallback.onSuccess("custom-model.bin");
        modelRepository.activeCallback.onComplete(true);
        Shadows.shadowOf(Looper.getMainLooper()).idle();
        restoreWindowFocus();

        assertNotNull("Tutorial should start after local model import completes", getActiveTutorialSequence(activity));

        Field pendingField = MainActivity.class.getDeclaredField("pendingImportOnFlowFinished");
        pendingField.setAccessible(true);
        assertNull("pendingImportOnFlowFinished must be cleared after consumption", pendingField.get(activity));
    }

    @Test
    public void chooseOtherModel_cancelledLocalModelImportStillStartsTutorialAndClearsCallback() throws Exception {
        MainActivity activity = launchMainActionActivity();
        layoutOutputCard(activity);

        SetupSessionDialogFragment setupDialog = (SetupSessionDialogFragment) activity
                .getSupportFragmentManager()
                .findFragmentByTag(SetupSessionDialogFragment.TAG);
        assertNotNull(setupDialog);
        AlertDialog dialog = (AlertDialog) setupDialog.getDialog();
        assertNotNull(dialog);

        dialog.getButton(DialogInterface.BUTTON_NEUTRAL).performClick();
        activity.getSupportFragmentManager().executePendingTransactions();
        Shadows.shadowOf(Looper.getMainLooper()).idle();

        AlertDialog pickerDialog = (AlertDialog) ShadowDialog.getLatestDialog();
        assertNotNull(pickerDialog);
        ListView listView = pickerDialog.getListView();
        assertNotNull(listView);

        int importPosition = -1;
        for (int i = 0; i < listView.getAdapter().getCount(); i++) {
            if (ModelPickerAndDownloader.ACTION_IMPORT_LOCAL_MODEL.equals(listView.getAdapter().getItem(i))) {
                importPosition = i;
                break;
            }
        }
        assertTrue("Import Local Model row should exist in ModelPickerAndDownloader", importPosition >= 0);

        listView.performItemClick(listView.getChildAt(0), importPosition, listView.getAdapter().getItemId(importPosition));
        Shadows.shadowOf(Looper.getMainLooper()).idle();

        ShadowActivity shadowActivity = Shadows.shadowOf(activity);
        ShadowActivity.IntentForResult startedPicker = shadowActivity.getNextStartedActivityForResult();
        assertNotNull("SAF OpenDocument picker should be launched", startedPicker);

        // User cancels the SAF document picker
        shadowActivity.receiveResult(startedPicker.intent, Activity.RESULT_CANCELED, null);
        Shadows.shadowOf(Looper.getMainLooper()).idle();
        restoreWindowFocus();

        assertEquals(0, modelRepository.importCalls.get());
        assertNotNull("Tutorial should start after cancelled local model import", getActiveTutorialSequence(activity));

        Field pendingField = MainActivity.class.getDeclaredField("pendingImportOnFlowFinished");
        pendingField.setAccessible(true);
        assertNull("pendingImportOnFlowFinished must be cleared after cancellation", pendingField.get(activity));
    }

    @Test
    public void backgroundedDownload_duringNativeLoading_tappingToolbarReopensModelLoadingDialog() {
        settingsManager.setTutorialShown(true);
        MainActivity activity = launchMainActionActivity();
        MainViewModel viewModel = new ViewModelProvider(activity).get(MainViewModel.class);

        viewModel.loadLocalModel("ggml-large.bin", true, null);
        assertNotNull(modelRepository.activeCallback);
        modelRepository.activeCallback.onDownloadStarted("ggml-large.bin");
        Shadows.shadowOf(Looper.getMainLooper()).idle();

        DownloadProgressDialogFragment progressFragment = (DownloadProgressDialogFragment) activity
                .getSupportFragmentManager()
                .findFragmentByTag("DownloadProgress");
        assertNotNull(progressFragment);
        AlertDialog dialog = (AlertDialog) progressFragment.getDialog();
        assertNotNull(dialog);

        // Background the download and transition into native loading
        dialog.getButton(DialogInterface.BUTTON_POSITIVE).performClick();
        activity.getSupportFragmentManager().executePendingTransactions();
        Shadows.shadowOf(Looper.getMainLooper()).idle();
        assertTrue(viewModel.isDownloadDialogDismissedToBackground());

        modelRepository.activeCallback.onDownloadFinished();
        activity.getSupportFragmentManager().executePendingTransactions();
        Shadows.shadowOf(Looper.getMainLooper()).idle();
        assertNull(activity.getSupportFragmentManager().findFragmentByTag("ModelLoading"));

        // Tapping toolbar during backgrounded native loading must reopen ModelLoadingDialogFragment
        activity.findViewById(R.id.toolbar).performClick();
        activity.getSupportFragmentManager().executePendingTransactions();
        Shadows.shadowOf(Looper.getMainLooper()).idle();

        assertFalse(viewModel.isDownloadDialogDismissedToBackground());
        assertNotNull(
                "Tapping toolbar during backgrounded native loading should reopen ModelLoadingDialogFragment",
                activity.getSupportFragmentManager().findFragmentByTag("ModelLoading")
        );
        assertFalse(
                "ModelPickerAndDownloader must not open while native model loading is active",
                ModelPickerAndDownloader.isShowing(activity)
        );
    }

    @Test
    public void chooseOtherModel_selectingRemoteModelDoesNotLeavePendingImportCallbackArmed() throws Exception {
        MainActivity activity = launchMainActionActivity();
        layoutOutputCard(activity);

        SetupSessionDialogFragment setupDialog = (SetupSessionDialogFragment) activity
                .getSupportFragmentManager()
                .findFragmentByTag(SetupSessionDialogFragment.TAG);
        assertNotNull(setupDialog);
        AlertDialog dialog = (AlertDialog) setupDialog.getDialog();
        assertNotNull(dialog);

        dialog.getButton(DialogInterface.BUTTON_NEUTRAL).performClick();
        activity.getSupportFragmentManager().executePendingTransactions();
        Shadows.shadowOf(Looper.getMainLooper()).idle();

        AlertDialog pickerDialog = (AlertDialog) ShadowDialog.getLatestDialog();
        assertNotNull(pickerDialog);
        ListView listView = pickerDialog.getListView();
        assertNotNull(listView);

        int remoteModelPosition = -1;
        for (int i = 0; i < listView.getAdapter().getCount(); i++) {
            Object item = listView.getAdapter().getItem(i);
            if ("ggml-base.bin".equals(item)) {
                remoteModelPosition = i;
                break;
            }
        }
        assertTrue("Remote model row should exist in ModelPickerAndDownloader", remoteModelPosition >= 0);

        listView.performItemClick(listView.getChildAt(0), remoteModelPosition, listView.getAdapter().getItemId(remoteModelPosition));
        Shadows.shadowOf(Looper.getMainLooper()).idle();

        assertEquals(1, modelRepository.loadCalls.get());
        Field pendingField = MainActivity.class.getDeclaredField("pendingImportOnFlowFinished");
        pendingField.setAccessible(true);
        assertNull(
                "Selecting a remote model must not leave pendingImportOnFlowFinished armed",
                pendingField.get(activity)
        );
    }

    @Test
    public void singleTaskMainReentry_whileSetupSessionUnhandled_doesNotShowSetupDialogOverModelPickerOrTutorial() throws Exception {
        Intent launchIntent = new Intent(Intent.ACTION_VIEW);
        activityController = Robolectric.buildActivity(MainActivity.class, launchIntent).setup();
        MainActivity activity = activityController.get();
        activity.getSupportFragmentManager().executePendingTransactions();
        Shadows.shadowOf(Looper.getMainLooper()).idle();
        layoutOutputCard(activity);

        assertTrue(settingsManager.isBareState());
        assertFalse(settingsManager.isTutorialShown());
        assertNull(activity.getSupportFragmentManager().findFragmentByTag(SetupSessionDialogFragment.TAG));

        // Open ModelPickerAndDownloader directly from toolbar while setupSessionHandled is still false
        activity.findViewById(R.id.toolbar).performClick();
        Shadows.shadowOf(Looper.getMainLooper()).idle();
        assertTrue(ModelPickerAndDownloader.isShowing(activity));

        // singleTask ACTION_MAIN re-entry must NOT show SetupSessionDialogFragment over the open picker
        activityController.newIntent(new Intent(Intent.ACTION_MAIN));
        activity.getSupportFragmentManager().executePendingTransactions();
        Shadows.shadowOf(Looper.getMainLooper()).idle();

        assertNull(
                "SetupSessionDialogFragment must not appear over an active ModelPickerAndDownloader",
                activity.getSupportFragmentManager().findFragmentByTag(SetupSessionDialogFragment.TAG)
        );
        assertNull(getActiveTutorialSequence(activity));

        // Cancel picker, start tutorial manually while setupSessionHandled is still false
        AlertDialog pickerDialog = (AlertDialog) ShadowDialog.getLatestDialog();
        assertNotNull(pickerDialog);
        pickerDialog.getButton(DialogInterface.BUTTON_NEGATIVE).performClick();
        Shadows.shadowOf(Looper.getMainLooper()).idle();
        restoreWindowFocus();

        activity.findViewById(R.id.toolbar).performLongClick();
        Shadows.shadowOf(Looper.getMainLooper()).idle();
        MaterialTapTargetSequence initialSequence = getActiveTutorialSequence(activity);
        assertNotNull("Tutorial should start on toolbar long click", initialSequence);

        // singleTask ACTION_MAIN re-entry must NOT show SetupSessionDialogFragment over the active tutorial
        activityController.newIntent(new Intent(Intent.ACTION_MAIN));
        activity.getSupportFragmentManager().executePendingTransactions();
        Shadows.shadowOf(Looper.getMainLooper()).idle();

        assertNull(
                "SetupSessionDialogFragment must not appear over an active tutorial",
                activity.getSupportFragmentManager().findFragmentByTag(SetupSessionDialogFragment.TAG)
        );
        assertSame(initialSequence, getActiveTutorialSequence(activity));
    }

    @Test
    public void pendingSharedModelTask_openingModelPickerBlocksSingleTaskMainReentry() throws Exception {
        Intent launchIntent = new Intent(Intent.ACTION_VIEW);
        activityController = Robolectric.buildActivity(MainActivity.class, launchIntent).setup();
        MainActivity activity = activityController.get();
        activity.getSupportFragmentManager().executePendingTransactions();
        Shadows.shadowOf(Looper.getMainLooper()).idle();
        layoutOutputCard(activity);

        File dummyAudio = new File(activity.getCacheDir(), "shared_sample.wav");
        PendingSharedModelTaskDialogFragment.newInstance("task-1", dummyAudio)
                .show(activity.getSupportFragmentManager(), "PendingSharedModelTask");
        activity.getSupportFragmentManager().executePendingTransactions();
        Shadows.shadowOf(Looper.getMainLooper()).idle();

        PendingSharedModelTaskDialogFragment pendingDialogFragment = (PendingSharedModelTaskDialogFragment) activity
                .getSupportFragmentManager()
                .findFragmentByTag("PendingSharedModelTask");
        assertNotNull(pendingDialogFragment);
        AlertDialog pendingDialog = (AlertDialog) pendingDialogFragment.getDialog();
        assertNotNull(pendingDialog);

        // Click "Load Model" -> dismisses DialogFragment and opens plain AlertDialog ModelPickerAndDownloader
        pendingDialog.getButton(DialogInterface.BUTTON_POSITIVE).performClick();
        activity.getSupportFragmentManager().executePendingTransactions();
        Shadows.shadowOf(Looper.getMainLooper()).idle();

        assertNull(activity.getSupportFragmentManager().findFragmentByTag("PendingSharedModelTask"));
        assertTrue(
                "ModelPickerAndDownloader should be tracked as showing when launched from PendingSharedModelTaskDialogFragment",
                ModelPickerAndDownloader.isShowing(activity)
        );

        // singleTask ACTION_MAIN re-entry must not show SetupSessionDialogFragment or tutorial over the picker
        activityController.newIntent(new Intent(Intent.ACTION_MAIN));
        activity.getSupportFragmentManager().executePendingTransactions();
        Shadows.shadowOf(Looper.getMainLooper()).idle();

        assertNull(
                "SetupSessionDialogFragment must not appear over ModelPickerAndDownloader opened from PendingSharedModelTaskDialogFragment",
                activity.getSupportFragmentManager().findFragmentByTag(SetupSessionDialogFragment.TAG)
        );
        assertNull(getActiveTutorialSequence(activity));
    }

    @Test
    public void modelPicker_duplicateCancelAfterImportSelectionDoesNotAbortImportFlow() throws Exception {
        MainActivity activity = launchMainActionActivity();
        layoutOutputCard(activity);

        SetupSessionDialogFragment setupDialog = (SetupSessionDialogFragment) activity
                .getSupportFragmentManager()
                .findFragmentByTag(SetupSessionDialogFragment.TAG);
        assertNotNull(setupDialog);
        AlertDialog dialog = (AlertDialog) setupDialog.getDialog();
        assertNotNull(dialog);

        dialog.getButton(DialogInterface.BUTTON_NEUTRAL).performClick();
        activity.getSupportFragmentManager().executePendingTransactions();
        Shadows.shadowOf(Looper.getMainLooper()).idle();

        AlertDialog pickerDialog = (AlertDialog) ShadowDialog.getLatestDialog();
        assertNotNull(pickerDialog);
        ListView listView = pickerDialog.getListView();
        assertNotNull(listView);

        int importPosition = -1;
        for (int i = 0; i < listView.getAdapter().getCount(); i++) {
            if (ModelPickerAndDownloader.ACTION_IMPORT_LOCAL_MODEL.equals(listView.getAdapter().getItem(i))) {
                importPosition = i;
                break;
            }
        }
        assertTrue("Import Local Model row should exist in ModelPickerAndDownloader", importPosition >= 0);

        // Rapidly invoke import item and cancel before async AlertDialog dismissal runs
        listView.performItemClick(listView.getChildAt(0), importPosition, listView.getAdapter().getItemId(importPosition));
        pickerDialog.cancel();
        Shadows.shadowOf(Looper.getMainLooper()).idle();

        ShadowActivity shadowActivity = Shadows.shadowOf(activity);
        ShadowActivity.IntentForResult startedPicker = shadowActivity.getNextStartedActivityForResult();
        assertNotNull("SAF OpenDocument picker should be launched", startedPicker);
        assertNull("Duplicate cancel must not prematurely start tutorial before SAF returns", getActiveTutorialSequence(activity));

        Field pendingField = MainActivity.class.getDeclaredField("pendingImportOnFlowFinished");
        pendingField.setAccessible(true);
        assertNotNull(
                "Duplicate cancel after import selection must not clear pendingImportOnFlowFinished",
                pendingField.get(activity)
        );
    }
}
