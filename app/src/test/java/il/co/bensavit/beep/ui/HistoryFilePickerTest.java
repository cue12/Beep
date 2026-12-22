package il.co.bensavit.beep.ui;

import android.app.Dialog;
import android.os.Bundle;
import android.os.Looper;
import android.view.View;
import android.view.Window;
import android.widget.Button;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.app.AppCompatActivity;
import androidx.fragment.app.FragmentManager;
import androidx.lifecycle.ViewModelProvider;
import androidx.recyclerview.widget.RecyclerView;

import com.google.common.util.concurrent.MoreExecutors;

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
import java.io.FileOutputStream;
import java.io.IOException;
import java.util.ArrayDeque;
import java.util.Collections;
import java.util.List;
import java.util.Queue;
import java.util.concurrent.AbstractExecutorService;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

import il.co.bensavit.beep.MainViewModel;
import il.co.bensavit.beep.R;
import il.co.bensavit.beep.app.App;
import il.co.bensavit.beep.data.AppExecutionState;
import il.co.bensavit.beep.data.ModelRepository;
import il.co.bensavit.beep.data.SettingsManager;
import il.co.bensavit.beep.data.SharedHistoryStorage;
import il.co.bensavit.beep.data.TaskRepository;
import il.co.bensavit.beep.utils.StorageUtils;

import static com.google.android.material.R.id.snackbar_text;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

@RunWith(RobolectricTestRunner.class)
@Config(application = HistoryFilePickerTest.TestApp.class)
public class HistoryFilePickerTest {

    public static class TestApp extends App {
        private static SettingsManager currentSettingsManager;
        private static ModelRepository currentModelRepository;
        private static ExecutorService currentExecutorService;
        private static SharedHistoryStorage currentSharedHistoryStorage;

        @Override
        public void onCreate() {
            StorageUtils.ensureDirectoriesExist(this);
            currentSettingsManager = new SettingsManager(this);
            currentExecutorService = MoreExecutors.newDirectExecutorService();
            currentModelRepository = new ModelRepository(this, currentSettingsManager, currentExecutorService);
            currentSharedHistoryStorage = new SharedHistoryStorage(this, currentExecutorService);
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

        static void resetForTest(@NonNull App app) {
            StorageUtils.ensureDirectoriesExist(app);
            currentSettingsManager = new SettingsManager(app);
            currentExecutorService = MoreExecutors.newDirectExecutorService();
            currentModelRepository = new ModelRepository(app, currentSettingsManager, currentExecutorService);
            currentSharedHistoryStorage = new SharedHistoryStorage(app, currentExecutorService);
        }
    }

    public static class TestActivity extends AppCompatActivity {
        @Override
        protected void onCreate(@Nullable Bundle savedInstanceState) {
            setTheme(R.style.Theme_Whisperandroidjava);
            super.onCreate(savedInstanceState);
        }
    }

    @Rule
    public final TemporaryFolder tempFolder = new TemporaryFolder();

    private TaskRepository taskRepository;
    @Nullable
    private ActivityController<TestActivity> activityController;

    @Before
    public void setUp() {
        TestApp app = (TestApp) RuntimeEnvironment.getApplication();
        TestApp.resetForTest(app);
        taskRepository = TaskRepository.getInstance(app);
        taskRepository.clearAllTasks();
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
    private TestActivity createResumedActivity() {
        activityController = Robolectric.buildActivity(TestActivity.class).setup();
        return activityController.get();
    }

    @NonNull
    private File createMediaFile(@NonNull File dir, @NonNull String name) throws IOException {
        File file = new File(dir, name);
        try (FileOutputStream fos = new FileOutputStream(file)) {
            fos.write(new byte[] {1, 2, 3, 4});
        }
        return file;
    }

    @NonNull
    private HistoryFilePicker showPicker(@NonNull TestActivity activity, @NonNull File sharedDir) {
        HistoryFilePicker picker = HistoryFilePicker.newInstance(sharedDir);
        picker.setExecutorForTesting(MoreExecutors.newDirectExecutorService());
        FragmentManager fragmentManager = activity.getSupportFragmentManager();
        picker.show(fragmentManager, "HistoryFilePicker");
        fragmentManager.executePendingTransactions();
        Shadows.shadowOf(Looper.getMainLooper()).idle();
        return picker;
    }

    @Test
    public void emptyButton_disabledWhenOnlyReadOnlyFilesExist() throws IOException {
        File sharedDir = tempFolder.newFolder("sharedOnlyReadOnly");
        createMediaFile(sharedDir, SharedHistoryStorage.SAMPLE_FILE_NAME);

        TestActivity activity = createResumedActivity();
        HistoryFilePicker picker = showPicker(activity, sharedDir);

        View root = picker.requireView();
        View emptyButton = root.findViewById(R.id.button_empty_history);
        TextView titleView = root.findViewById(R.id.title_history);

        assertNotNull(emptyButton);
        assertFalse("Empty button must be disabled when only read-only files exist", emptyButton.isEnabled());
        assertEquals(0.3f, emptyButton.getAlpha(), 0.01f);
        assertEquals(activity.getString(R.string.history_title, 1), titleView.getText().toString());
    }

    @Test
    public void emptyButton_cancelConfirmationKeepsAllFiles() throws IOException {
        File sharedDir = tempFolder.newFolder("sharedCancelEmpty");
        File sample = createMediaFile(sharedDir, SharedHistoryStorage.SAMPLE_FILE_NAME);
        File writableAudio = createMediaFile(sharedDir, "memo.wav");
        File writableImage = createMediaFile(sharedDir, "slide.png");

        TestActivity activity = createResumedActivity();
        HistoryFilePicker picker = showPicker(activity, sharedDir);

        View emptyButton = picker.requireView().findViewById(R.id.button_empty_history);
        assertTrue("Empty button must be enabled when writable media files exist", emptyButton.isEnabled());
        assertEquals(1.0f, emptyButton.getAlpha(), 0.01f);

        emptyButton.performClick();
        Shadows.shadowOf(Looper.getMainLooper()).idle();

        AlertDialog confirmation = picker.getActiveConfirmationDialogForTesting();
        assertNotNull("Confirmation dialog must be displayed", confirmation);
        assertTrue(confirmation.isShowing());

        Button negativeButton = confirmation.getButton(AlertDialog.BUTTON_NEGATIVE);
        assertNotNull(negativeButton);
        negativeButton.performClick();
        Shadows.shadowOf(Looper.getMainLooper()).idle();

        assertNull("Active confirmation dialog reference must be cleared on dismiss", picker.getActiveConfirmationDialogForTesting());
        assertTrue(sample.exists());
        assertTrue(writableAudio.exists());
        assertTrue(writableImage.exists());
    }

    @Test
    public void emptyButton_confirmDeletesWritableMediaFilesPreservesReadOnlyAndRefreshesUi() throws IOException {
        File sharedDir = tempFolder.newFolder("sharedConfirmEmpty");
        File sample = createMediaFile(sharedDir, SharedHistoryStorage.SAMPLE_FILE_NAME);
        File writableAudio = createMediaFile(sharedDir, "voice.wav");
        File writableVideo = createMediaFile(sharedDir, "meeting.mp4");
        File writableImage = createMediaFile(sharedDir, "whiteboard.jpg");
        File writableText = createMediaFile(sharedDir, "transcript.txt");
        File unsupported = createMediaFile(sharedDir, "metadata.dat");

        File osReadOnly = createMediaFile(sharedDir, "protected.txt");
        boolean osReadOnlySupported = osReadOnly.setReadOnly() && !osReadOnly.canWrite();

        try {
            TestActivity activity = createResumedActivity();
            HistoryFilePicker picker = showPicker(activity, sharedDir);

            View root = picker.requireView();
            View emptyButton = root.findViewById(R.id.button_empty_history);
            TextView titleView = root.findViewById(R.id.title_history);
            RecyclerView recyclerView = root.findViewById(R.id.recycler_files);

            assertTrue(emptyButton.isEnabled());
            assertNotNull(recyclerView.getAdapter());
            assertEquals(6, recyclerView.getAdapter().getItemCount());

            emptyButton.performClick();
            Shadows.shadowOf(Looper.getMainLooper()).idle();

            AlertDialog confirmation = picker.getActiveConfirmationDialogForTesting();
            assertNotNull(confirmation);
            Button positiveButton = confirmation.getButton(AlertDialog.BUTTON_POSITIVE);
            assertEquals(activity.getString(R.string.button_empty), positiveButton.getText().toString());

            positiveButton.performClick();
            Shadows.shadowOf(Looper.getMainLooper()).idle();

            assertFalse(writableAudio.exists());
            assertFalse(writableVideo.exists());
            assertFalse(writableImage.exists());
            assertFalse(writableText.exists());

            assertTrue("Sample read-only file must remain", sample.exists());
            assertTrue("Non-media file must remain untouched", unsupported.exists());

            int expectedRemainingCount = osReadOnlySupported ? 2 : 1;
            if (osReadOnlySupported) {
                assertTrue("OS read-only media file must remain", osReadOnly.exists());
            }
            assertEquals(expectedRemainingCount, recyclerView.getAdapter().getItemCount());
            assertEquals(activity.getString(R.string.history_title, expectedRemainingCount), titleView.getText().toString());
            assertFalse("Empty button must become disabled once only read-only files remain", emptyButton.isEnabled());
            assertEquals(0.3f, emptyButton.getAlpha(), 0.01f);
        } finally {
            if (osReadOnly.exists()) {
                boolean ignored = osReadOnly.setWritable(true);
                assertTrue(ignored || osReadOnly.canWrite());
            }
        }
    }

    @Test
    public void emptyButton_reactivelyDisablesWhileTaskIsRunning() throws IOException {
        File sharedDir = tempFolder.newFolder("sharedRunningTask");
        createMediaFile(sharedDir, SharedHistoryStorage.SAMPLE_FILE_NAME);
        File writableAudio = createMediaFile(sharedDir, "recording.wav");

        TestActivity activity = createResumedActivity();
        HistoryFilePicker picker = showPicker(activity, sharedDir);

        View emptyButton = picker.requireView().findViewById(R.id.button_empty_history);
        assertTrue(emptyButton.isEnabled());

        taskRepository.addTask(writableAudio, "running-task-key");
        Shadows.shadowOf(Looper.getMainLooper()).idle();

        assertFalse("Empty button must be disabled while a transcription task is running", emptyButton.isEnabled());
        assertEquals(0.3f, emptyButton.getAlpha(), 0.01f);

        taskRepository.clearAllTasks();
        Shadows.shadowOf(Looper.getMainLooper()).idle();

        assertTrue("Empty button must re-enable once no tasks are running", emptyButton.isEnabled());
        assertEquals(1.0f, emptyButton.getAlpha(), 0.01f);
    }

    @Test
    public void emptyButton_reactivelyDisablesAndBlocksWhenAppExecutionStateIsNotIdle() throws IOException {
        File sharedDir = tempFolder.newFolder("sharedNonIdleExecutionState");
        File writableAudio = createMediaFile(sharedDir, "importing.wav");

        TestActivity activity = createResumedActivity();
        MainViewModel viewModel = new ViewModelProvider(activity).get(MainViewModel.class);
        HistoryFilePicker picker = showPicker(activity, sharedDir);

        View emptyButton = picker.requireView().findViewById(R.id.button_empty_history);
        assertTrue(emptyButton.isEnabled());

        viewModel.updateExecutionState(AppExecutionState.TRANSCRIBING);
        Shadows.shadowOf(Looper.getMainLooper()).idle();

        assertFalse("Empty button must be disabled during in-flight import/transcribing state", emptyButton.isEnabled());
        assertEquals(0.3f, emptyButton.getAlpha(), 0.01f);

        viewModel.updateExecutionState(AppExecutionState.RECORDING);
        Shadows.shadowOf(Looper.getMainLooper()).idle();

        assertFalse("Empty button must be disabled while recording", emptyButton.isEnabled());

        viewModel.updateExecutionState(AppExecutionState.IDLE);
        Shadows.shadowOf(Looper.getMainLooper()).idle();

        assertTrue("Empty button must re-enable when execution state returns to IDLE", emptyButton.isEnabled());

        emptyButton.performClick();
        Shadows.shadowOf(Looper.getMainLooper()).idle();

        AlertDialog confirmation = picker.getActiveConfirmationDialogForTesting();
        assertNotNull(confirmation);

        viewModel.updateExecutionState(AppExecutionState.TRANSCRIBING);
        Shadows.shadowOf(Looper.getMainLooper()).idle();

        confirmation.getButton(AlertDialog.BUTTON_POSITIVE).performClick();
        Shadows.shadowOf(Looper.getMainLooper()).idle();

        assertTrue("Writable file must remain untouched when execution state is busy at confirmation time", writableAudio.exists());
    }

    @Test
    public void emptyButton_disabledAndEmptyTextShownWhenDirectoryHasNoFiles() throws IOException {
        File emptyDir = tempFolder.newFolder("sharedEmptyDir");

        TestActivity activity = createResumedActivity();
        HistoryFilePicker picker = showPicker(activity, emptyDir);

        View root = picker.requireView();
        View emptyButton = root.findViewById(R.id.button_empty_history);
        View emptyText = root.findViewById(R.id.text_empty);
        RecyclerView recyclerView = root.findViewById(R.id.recycler_files);
        TextView titleView = root.findViewById(R.id.title_history);

        assertFalse("Empty button must be disabled for an empty directory", emptyButton.isEnabled());
        assertEquals(0.3f, emptyButton.getAlpha(), 0.01f);
        assertEquals(View.VISIBLE, emptyText.getVisibility());
        assertEquals(View.GONE, recyclerView.getVisibility());
        assertEquals(activity.getString(R.string.history_title, 0), titleView.getText().toString());
    }

    @Test
    public void emptyButton_toctouRunningTaskBlocksDeletionAfterDialogShown() throws IOException {
        File sharedDir = tempFolder.newFolder("sharedToctouRunningTask");
        File writableAudio = createMediaFile(sharedDir, "queued.wav");

        TestActivity activity = createResumedActivity();
        HistoryFilePicker picker = showPicker(activity, sharedDir);

        View emptyButton = picker.requireView().findViewById(R.id.button_empty_history);
        emptyButton.performClick();
        Shadows.shadowOf(Looper.getMainLooper()).idle();

        AlertDialog confirmation = picker.getActiveConfirmationDialogForTesting();
        assertNotNull(confirmation);

        taskRepository.addTask(writableAudio, "started-after-dialog-opened");
        Shadows.shadowOf(Looper.getMainLooper()).idle();

        confirmation.getButton(AlertDialog.BUTTON_POSITIVE).performClick();
        Shadows.shadowOf(Looper.getMainLooper()).idle();

        assertTrue("Writable file must not be deleted when a task starts before confirmation", writableAudio.exists());
    }

    @Test
    public void onDestroyView_dismissesActiveConfirmationDialog() throws IOException {
        File sharedDir = tempFolder.newFolder("sharedDestroyViewDismiss");
        createMediaFile(sharedDir, "clip.wav");

        TestActivity activity = createResumedActivity();
        HistoryFilePicker picker = showPicker(activity, sharedDir);

        picker.requireView().findViewById(R.id.button_empty_history).performClick();
        Shadows.shadowOf(Looper.getMainLooper()).idle();

        AlertDialog confirmation = picker.getActiveConfirmationDialogForTesting();
        assertNotNull(confirmation);
        assertTrue(confirmation.isShowing());

        picker.dismiss();
        activity.getSupportFragmentManager().executePendingTransactions();
        Shadows.shadowOf(Looper.getMainLooper()).idle();

        assertFalse("Confirmation dialog must be dismissed on destroyView", confirmation.isShowing());
        assertNull("Active confirmation dialog reference must be cleared on destroyView", picker.getActiveConfirmationDialogForTesting());
    }

    @Test
    public void emptyButton_recoversEmptyingStateWhenExecutorRejectsTask() throws IOException {
        File sharedDir = tempFolder.newFolder("sharedRejectedExecutor");
        File writableAudio = createMediaFile(sharedDir, "audio.wav");

        TestActivity activity = createResumedActivity();
        HistoryFilePicker picker = showPicker(activity, sharedDir);

        View emptyButton = picker.requireView().findViewById(R.id.button_empty_history);
        emptyButton.performClick();
        Shadows.shadowOf(Looper.getMainLooper()).idle();

        AlertDialog confirmation = picker.getActiveConfirmationDialogForTesting();
        assertNotNull(confirmation);

        picker.setExecutorForTesting(new RejectingExecutorService());

        confirmation.getButton(AlertDialog.BUTTON_POSITIVE).performClick();
        Shadows.shadowOf(Looper.getMainLooper()).idle();

        assertTrue("Writable file must remain when executor rejects deletion", writableAudio.exists());
        assertTrue("Empty button must recover enabled state after RejectedExecutionException", emptyButton.isEnabled());
        assertEquals(1.0f, emptyButton.getAlpha(), 0.01f);
    }

    @Test
    public void emptyButton_showsCannotClearSnackbarWhenActiveFileSkippedDuringEmpty() throws IOException {
        File sharedDir = tempFolder.newFolder("sharedSkippedActiveSnackbar");
        File activeAudio = createMediaFile(sharedDir, "active.wav");

        TestActivity activity = createResumedActivity();
        HistoryFilePicker picker = showPicker(activity, sharedDir);

        picker.requireView().findViewById(R.id.button_empty_history).performClick();
        Shadows.shadowOf(Looper.getMainLooper()).idle();

        AlertDialog confirmation = picker.getActiveConfirmationDialogForTesting();
        assertNotNull(confirmation);

        QueueExecutorService queueExecutor = new QueueExecutorService();
        picker.setExecutorForTesting(queueExecutor);

        confirmation.getButton(AlertDialog.BUTTON_POSITIVE).performClick();
        Shadows.shadowOf(Looper.getMainLooper()).idle();

        taskRepository.addTask(activeAudio, "late-running-task");
        Shadows.shadowOf(Looper.getMainLooper()).idle();

        queueExecutor.drainAll();
        Shadows.shadowOf(Looper.getMainLooper()).idle();

        assertTrue("Active file skipped during background pass must remain", activeAudio.exists());
        assertNotNull(picker.requireDialog().getWindow());
        TextView snackbarText = picker.requireDialog().getWindow().getDecorView()
                .findViewById(com.google.android.material.R.id.snackbar_text);
        assertNotNull("Snackbar must be shown when active files are skipped", snackbarText);
        assertEquals(activity.getString(R.string.cannot_clear_running_tasks), snackbarText.getText().toString());
    }

    @Test
    public void itemActions_ignoredWhileBulkEmptyIsInProgress() throws IOException {
        File sharedDir = tempFolder.newFolder("sharedInFlightEmpty");
        File writableAudio = createMediaFile(sharedDir, "inflight.wav");

        TestActivity activity = createResumedActivity();
        AtomicBoolean resultDelivered = new AtomicBoolean(false);
        activity.getSupportFragmentManager().setFragmentResultListener(
                HistoryFilePicker.REQUEST_KEY,
                activity,
                (requestKey, result) -> resultDelivered.set(true)
        );

        HistoryFilePicker picker = showPicker(activity, sharedDir);

        View root = picker.requireView();
        RecyclerView recyclerView = root.findViewById(R.id.recycler_files);
        layoutRecyclerView(recyclerView);
        View itemView = recyclerView.getChildAt(0);
        assertNotNull("RecyclerView must have rendered item view", itemView);
        View initialRenameButton = itemView.findViewById(R.id.button_rename);
        assertNotNull(initialRenameButton);
        assertTrue(initialRenameButton.isEnabled());
        assertEquals(1.0f, initialRenameButton.getAlpha(), 0.01f);

        root.findViewById(R.id.button_empty_history).performClick();
        Shadows.shadowOf(Looper.getMainLooper()).idle();

        AlertDialog confirmation = picker.getActiveConfirmationDialogForTesting();
        assertNotNull(confirmation);

        QueueExecutorService queueExecutor = new QueueExecutorService();
        picker.setExecutorForTesting(queueExecutor);

        confirmation.getButton(AlertDialog.BUTTON_POSITIVE).performClick();
        Shadows.shadowOf(Looper.getMainLooper()).idle();
        layoutRecyclerView(recyclerView);

        View emptyingItemView = recyclerView.getChildAt(0);
        assertNotNull(emptyingItemView);
        View emptyingRenameButton = emptyingItemView.findViewById(R.id.button_rename);
        assertNotNull(emptyingRenameButton);
        assertFalse("Rename button must disable while bulk empty is in progress", emptyingRenameButton.isEnabled());
        assertEquals(0.3f, emptyingRenameButton.getAlpha(), 0.01f);

        Dialog latestDialogBeforeClicks = ShadowDialog.getLatestDialog();
        emptyingItemView.performClick();
        emptyingItemView.performLongClick();
        emptyingRenameButton.callOnClick();
        Shadows.shadowOf(Looper.getMainLooper()).idle();

        assertFalse("Item click must be ignored while bulk empty is in progress", resultDelivered.get());
        assertTrue("Picker must not dismiss on item click while emptying", picker.isAdded());
        assertNull("Long-click must not open delete dialog while emptying", picker.getActiveConfirmationDialogForTesting());
        assertSame("Rename click must not open rename dialog while emptying", latestDialogBeforeClicks, ShadowDialog.getLatestDialog());

        queueExecutor.drainAll();
        Shadows.shadowOf(Looper.getMainLooper()).idle();

        assertFalse("Queued bulk empty must delete writable file once drained", writableAudio.exists());
    }

    @Test
    public void emptyButton_skipsDeletionWhenExecutionStateBecomesNonIdleDuringQueuedEmpty() throws IOException {
        for (AppExecutionState busyState : new AppExecutionState[] {
                AppExecutionState.TRANSCRIBING,
                AppExecutionState.RECORDING
        }) {
            File sharedDir = tempFolder.newFolder("sharedQueuedBusy_" + busyState.name());
            File writableAudio = createMediaFile(sharedDir, "inflight_import.wav");

            TestActivity activity = createResumedActivity();
            MainViewModel viewModel = new ViewModelProvider(activity).get(MainViewModel.class);
            viewModel.updateExecutionState(AppExecutionState.IDLE);
            HistoryFilePicker picker = showPicker(activity, sharedDir);

            picker.requireView().findViewById(R.id.button_empty_history).performClick();
            Shadows.shadowOf(Looper.getMainLooper()).idle();

            AlertDialog confirmation = picker.getActiveConfirmationDialogForTesting();
            assertNotNull(confirmation);

            QueueExecutorService queueExecutor = new QueueExecutorService();
            picker.setExecutorForTesting(queueExecutor);

            confirmation.getButton(AlertDialog.BUTTON_POSITIVE).performClick();
            Shadows.shadowOf(Looper.getMainLooper()).idle();

            viewModel.updateExecutionState(busyState);
            Shadows.shadowOf(Looper.getMainLooper()).idle();

            queueExecutor.drainAll();
            Shadows.shadowOf(Looper.getMainLooper()).idle();

            assertTrue("Writable file must remain untouched when state becomes " + busyState + " before empty runs", writableAudio.exists());
            assertSnackbarMessage(picker, activity.getString(R.string.cannot_clear_running_tasks));

            if (activityController != null) {
                activityController.destroy();
                activityController = null;
            }
        }
    }

    @Test
    public void emptyButton_keepsEmptyingGuardUntilPostEmptyLoadFilesCompletes() throws IOException {
        File sharedDir = tempFolder.newFolder("sharedPendingPostEmptyScan");
        File writableAudio = createMediaFile(sharedDir, "deleted_but_scanning.wav");

        TestActivity activity = createResumedActivity();
        MainViewModel viewModel = new ViewModelProvider(activity).get(MainViewModel.class);
        AtomicBoolean resultDelivered = new AtomicBoolean(false);
        activity.getSupportFragmentManager().setFragmentResultListener(
                HistoryFilePicker.REQUEST_KEY,
                activity,
                (requestKey, result) -> resultDelivered.set(true)
        );

        HistoryFilePicker picker = showPicker(activity, sharedDir);
        View root = picker.requireView();
        View emptyButton = root.findViewById(R.id.button_empty_history);
        RecyclerView recyclerView = root.findViewById(R.id.recycler_files);
        layoutRecyclerView(recyclerView);
        View staleItemView = recyclerView.getChildAt(0);
        assertNotNull(staleItemView);

        emptyButton.performClick();
        Shadows.shadowOf(Looper.getMainLooper()).idle();

        AlertDialog confirmation = picker.getActiveConfirmationDialogForTesting();
        assertNotNull(confirmation);

        QueueExecutorService queueExecutor = new QueueExecutorService();
        picker.setExecutorForTesting(queueExecutor);

        confirmation.getButton(AlertDialog.BUTTON_POSITIVE).performClick();
        Shadows.shadowOf(Looper.getMainLooper()).idle();

        queueExecutor.drainNext();
        Shadows.shadowOf(Looper.getMainLooper()).idle();

        assertFalse("Deletion task must have removed the file on disk", writableAudio.exists());
        assertEquals("Post-empty loadFiles scan must still be queued", 1, queueExecutor.size());

        viewModel.updateExecutionState(AppExecutionState.IDLE);
        Shadows.shadowOf(Looper.getMainLooper()).idle();
        assertFalse("Empty button must remain disabled until post-empty refresh completes", emptyButton.isEnabled());

        staleItemView.performClick();
        staleItemView.performLongClick();
        Shadows.shadowOf(Looper.getMainLooper()).idle();

        assertFalse("Stale deleted row click must be ignored until refresh completes", resultDelivered.get());
        assertTrue("Picker must remain open while post-empty refresh is pending", picker.isAdded());
        assertNull("Stale deleted row long-click must not open delete dialog", picker.getActiveConfirmationDialogForTesting());

        queueExecutor.drainAll();
        Shadows.shadowOf(Looper.getMainLooper()).idle();

        assertNotNull(recyclerView.getAdapter());
        assertEquals(0, recyclerView.getAdapter().getItemCount());
        assertFalse("Empty button must stay disabled once directory refreshes as empty", emptyButton.isEnabled());
    }

    @Test
    public void renameButton_reactivelyDisablesAndBlocksWhenAppExecutionStateIsNotIdle() throws IOException {
        File sharedDir = tempFolder.newFolder("sharedRenameBusyExecutionState");
        createMediaFile(sharedDir, "clip_to_rename.wav");

        TestActivity activity = createResumedActivity();
        MainViewModel viewModel = new ViewModelProvider(activity).get(MainViewModel.class);
        HistoryFilePicker picker = showPicker(activity, sharedDir);

        RecyclerView recyclerView = picker.requireView().findViewById(R.id.recycler_files);
        layoutRecyclerView(recyclerView);
        View itemView = recyclerView.getChildAt(0);
        assertNotNull(itemView);
        View renameButton = itemView.findViewById(R.id.button_rename);
        assertTrue(renameButton.isEnabled());
        assertEquals(1.0f, renameButton.getAlpha(), 0.01f);

        for (AppExecutionState busyState : new AppExecutionState[] {
                AppExecutionState.TRANSCRIBING,
                AppExecutionState.RECORDING
        }) {
            viewModel.updateExecutionState(busyState);
            Shadows.shadowOf(Looper.getMainLooper()).idle();
            layoutRecyclerView(recyclerView);

            View busyRenameButton = recyclerView.getChildAt(0).findViewById(R.id.button_rename);
            assertFalse("Rename button must disable when execution state is " + busyState, busyRenameButton.isEnabled());
            assertEquals(0.3f, busyRenameButton.getAlpha(), 0.01f);

            Dialog latestBeforeClick = ShadowDialog.getLatestDialog();
            busyRenameButton.callOnClick();
            Shadows.shadowOf(Looper.getMainLooper()).idle();
            assertSame("Rename dialog must not open when execution state is " + busyState, latestBeforeClick, ShadowDialog.getLatestDialog());
        }

        viewModel.updateExecutionState(AppExecutionState.IDLE);
        Shadows.shadowOf(Looper.getMainLooper()).idle();
        layoutRecyclerView(recyclerView);

        View idleRenameButton = recyclerView.getChildAt(0).findViewById(R.id.button_rename);
        assertTrue("Rename button must re-enable when execution state returns to IDLE", idleRenameButton.isEnabled());
        assertEquals(1.0f, idleRenameButton.getAlpha(), 0.01f);
    }

    @Test
    public void singleFileDelete_blockedWhenTaskRunningOrExecutionStateNonIdleBeforeAndAfterDialog() throws IOException {
        File sharedDir = tempFolder.newFolder("sharedSingleDeleteBusy");
        File writableAudio = createMediaFile(sharedDir, "guarded_single.wav");

        TestActivity activity = createResumedActivity();
        MainViewModel viewModel = new ViewModelProvider(activity).get(MainViewModel.class);
        HistoryFilePicker picker = showPicker(activity, sharedDir);

        RecyclerView recyclerView = picker.requireView().findViewById(R.id.recycler_files);
        layoutRecyclerView(recyclerView);
        View itemView = recyclerView.getChildAt(0);
        assertNotNull(itemView);

        taskRepository.addTask(writableAudio, "active-task");
        Shadows.shadowOf(Looper.getMainLooper()).idle();
        itemView.performLongClick();
        Shadows.shadowOf(Looper.getMainLooper()).idle();
        assertNull("Delete dialog must not open while a task is running", picker.getActiveConfirmationDialogForTesting());
        assertSnackbarMessage(picker, activity.getString(R.string.cannot_clear_running_tasks));
        taskRepository.clearAllTasks();
        Shadows.shadowOf(Looper.getMainLooper()).idle();

        for (AppExecutionState busyState : new AppExecutionState[] {
                AppExecutionState.TRANSCRIBING,
                AppExecutionState.RECORDING
        }) {
            viewModel.updateExecutionState(busyState);
            Shadows.shadowOf(Looper.getMainLooper()).idle();
            itemView.performLongClick();
            Shadows.shadowOf(Looper.getMainLooper()).idle();
            assertNull("Delete dialog must not open when execution state is " + busyState, picker.getActiveConfirmationDialogForTesting());
        }

        viewModel.updateExecutionState(AppExecutionState.IDLE);
        Shadows.shadowOf(Looper.getMainLooper()).idle();

        itemView.performLongClick();
        Shadows.shadowOf(Looper.getMainLooper()).idle();
        AlertDialog deleteDialog = picker.getActiveConfirmationDialogForTesting();
        assertNotNull(deleteDialog);

        viewModel.updateExecutionState(AppExecutionState.TRANSCRIBING);
        Shadows.shadowOf(Looper.getMainLooper()).idle();
        deleteDialog.getButton(AlertDialog.BUTTON_POSITIVE).performClick();
        Shadows.shadowOf(Looper.getMainLooper()).idle();
        assertTrue("File must not be deleted when execution state turns non-IDLE after dialog opens", writableAudio.exists());

        viewModel.updateExecutionState(AppExecutionState.IDLE);
        Shadows.shadowOf(Looper.getMainLooper()).idle();

        itemView.performLongClick();
        Shadows.shadowOf(Looper.getMainLooper()).idle();
        AlertDialog backgroundGuardDialog = picker.getActiveConfirmationDialogForTesting();
        assertNotNull(backgroundGuardDialog);

        QueueExecutorService queueExecutor = new QueueExecutorService();
        picker.setExecutorForTesting(queueExecutor);
        backgroundGuardDialog.getButton(AlertDialog.BUTTON_POSITIVE).performClick();
        Shadows.shadowOf(Looper.getMainLooper()).idle();

        taskRepository.addTask(writableAudio, "late-single-delete-task");
        Shadows.shadowOf(Looper.getMainLooper()).idle();
        queueExecutor.drainAll();
        Shadows.shadowOf(Looper.getMainLooper()).idle();

        assertTrue("File must not be deleted if a task begins after confirmation before background delete runs", writableAudio.exists());
    }

    @Test
    public void singleFileDelete_handlesRejectedExecutionWithoutCrashing() throws IOException {
        File sharedDir = tempFolder.newFolder("sharedSingleDeleteRejected");
        File writableAudio = createMediaFile(sharedDir, "reject_single.wav");

        TestActivity activity = createResumedActivity();
        HistoryFilePicker picker = showPicker(activity, sharedDir);

        RecyclerView recyclerView = picker.requireView().findViewById(R.id.recycler_files);
        layoutRecyclerView(recyclerView);
        View itemView = recyclerView.getChildAt(0);
        assertNotNull(itemView);

        itemView.performLongClick();
        Shadows.shadowOf(Looper.getMainLooper()).idle();

        AlertDialog deleteDialog = picker.getActiveConfirmationDialogForTesting();
        assertNotNull(deleteDialog);

        picker.setExecutorForTesting(new RejectingExecutorService());
        deleteDialog.getButton(AlertDialog.BUTTON_POSITIVE).performClick();
        Shadows.shadowOf(Looper.getMainLooper()).idle();

        assertTrue("File must remain intact when executor rejects single-file deletion", writableAudio.exists());
    }

    @Test
    public void sortButton_startsWithSortByNameAccessibilityAndTogglesWithSortOrder() throws IOException {
        File sharedDir = tempFolder.newFolder("sharedSortA11y");
        createMediaFile(sharedDir, "alpha.wav");
        createMediaFile(sharedDir, "beta.wav");

        TestActivity activity = createResumedActivity();
        HistoryFilePicker picker = showPicker(activity, sharedDir);

        View sortButton = picker.requireView().findViewById(R.id.button_sort);
        assertNotNull(sortButton);

        String sortByName = activity.getString(R.string.sort_by_name);
        String sortByDate = activity.getString(R.string.sort_by_date);

        assertEquals(sortByName, String.valueOf(sortButton.getContentDescription()));
        assertEquals(sortByName, String.valueOf(sortButton.getTooltipText()));

        sortButton.performClick();
        Shadows.shadowOf(Looper.getMainLooper()).idle();

        assertEquals(sortByDate, String.valueOf(sortButton.getContentDescription()));
        assertEquals(sortByDate, String.valueOf(sortButton.getTooltipText()));

        sortButton.performClick();
        Shadows.shadowOf(Looper.getMainLooper()).idle();

        assertEquals(sortByName, String.valueOf(sortButton.getContentDescription()));
        assertEquals(sortByName, String.valueOf(sortButton.getTooltipText()));
    }

    private static void layoutRecyclerView(@NonNull RecyclerView recyclerView) {
        recyclerView.measure(
                View.MeasureSpec.makeMeasureSpec(500, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(500, View.MeasureSpec.EXACTLY)
        );
        recyclerView.layout(0, 0, 500, 500);
    }

    private static void assertSnackbarMessage(@NonNull HistoryFilePicker picker, @NonNull String expectedMessage) {
        Window window = picker.requireDialog().getWindow();
        assertNotNull(window);
        TextView snackbarTextView = window.getDecorView().findViewById(snackbar_text);
        assertNotNull("Snackbar must be shown", snackbarTextView);
        assertEquals(expectedMessage, snackbarTextView.getText().toString());
    }

    private static class RejectingExecutorService extends AbstractExecutorService {
        private boolean shutdown = false;

        @Override
        public void shutdown() {
            shutdown = true;
        }

        @NonNull
        @Override
        public List<Runnable> shutdownNow() {
            shutdown = true;
            return Collections.emptyList();
        }

        @Override
        public boolean isShutdown() {
            return shutdown;
        }

        @Override
        public boolean isTerminated() {
            return shutdown;
        }

        @Override
        public boolean awaitTermination(long timeout, @NonNull TimeUnit unit) {
            return shutdown;
        }

        @Override
        public void execute(@NonNull Runnable command) {
            throw new RejectedExecutionException("Simulated rejection");
        }
    }

    private static class QueueExecutorService extends AbstractExecutorService {
        private final Queue<Runnable> queue = new ArrayDeque<>();
        private boolean shutdown = false;

        int size() {
            return queue.size();
        }

        void drainNext() {
            Runnable next = queue.poll();
            assertNotNull("Expected a queued task to drain", next);
            next.run();
        }

        void drainAll() {
            Runnable next;
            while ((next = queue.poll()) != null) {
                next.run();
            }
        }

        @Override
        public void shutdown() {
            shutdown = true;
        }

        @NonNull
        @Override
        public List<Runnable> shutdownNow() {
            shutdown = true;
            queue.clear();
            return Collections.emptyList();
        }

        @Override
        public boolean isShutdown() {
            return shutdown;
        }

        @Override
        public boolean isTerminated() {
            return shutdown;
        }

        @Override
        public boolean awaitTermination(long timeout, @NonNull TimeUnit unit) {
            return shutdown;
        }

        @Override
        public void execute(@NonNull Runnable command) {
            if (shutdown) {
                throw new RejectedExecutionException("Executor shut down");
            }
            queue.add(command);
        }
    }
}
