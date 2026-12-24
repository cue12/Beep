package il.co.bensavit.beep.ui.dialogs;

import android.content.Context;
import android.content.DialogInterface;
import android.net.Uri;
import android.os.Bundle;
import android.os.Looper;
import android.view.View;
import android.widget.Button;
import android.widget.ListView;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.app.AppCompatActivity;
import androidx.fragment.app.Fragment;
import androidx.fragment.app.FragmentManager;
import androidx.lifecycle.ViewModelProvider;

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
import org.robolectric.shadows.ShadowMediaPlayer;
import org.robolectric.shadows.util.DataSource;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.AbstractExecutorService;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import il.co.bensavit.beep.MainViewModel;
import il.co.bensavit.beep.R;
import il.co.bensavit.beep.app.App;
import il.co.bensavit.beep.data.AppExecutionState;
import il.co.bensavit.beep.data.ModelRepository;
import il.co.bensavit.beep.data.SettingsManager;
import il.co.bensavit.beep.data.SharedHistoryStorage;
import il.co.bensavit.beep.data.TaskEntry;
import il.co.bensavit.beep.data.TaskRepository;
import il.co.bensavit.beep.data.TaskStatus;
import il.co.bensavit.beep.utils.StorageUtils;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

@RunWith(RobolectricTestRunner.class)
@Config(application = AudioRecordDialogSetupTest.TestApp.class)
public class AudioRecordDialogSetupTest {

    public static class TestApp extends App {
        // Static references keep ViewModels created by ViewModelProvider's cached AndroidViewModelFactory
        // pointed at the active test's dependencies across Robolectric test methods.
        private static SettingsManager currentSettingsManager;
        private static ModelRepository currentModelRepository;
        private static ExecutorService currentExecutorService;
        private static SharedHistoryStorage currentSharedHistoryStorage;

        @Override
        public void onCreate() {
            StorageUtils.ensureDirectoriesExist(this);
            currentSettingsManager = new SettingsManager(this);
            currentSettingsManager.setGeminiSelected(false);
            currentSettingsManager.setGeminiApiKey("");
            currentSettingsManager.setGeminiModelName("auto");
            currentSettingsManager.setModelName("");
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

        static void setExecutorServiceForTest(@NonNull ApplicationContextHolder app, @NonNull ExecutorService executor) {
            currentExecutorService = executor;
            currentModelRepository = new ModelRepository(app.app, currentSettingsManager, executor);
            currentSharedHistoryStorage = new SharedHistoryStorage(app.app, executor);
        }

        private static void deleteRecursively(@Nullable File fileOrDir) {
            if (fileOrDir != null && fileOrDir.exists()) {
                if (fileOrDir.isDirectory()) {
                    File[] children = fileOrDir.listFiles();
                    if (children != null) {
                        for (File child : children) {
                            deleteRecursively(child);
                        }
                    }
                }
                fileOrDir.delete();
            }
        }

        public static void resetForTest(@NonNull App app) {
            File modelsDir = StorageUtils.getModelsDir(app);
            if (modelsDir.exists()) {
                File[] files = modelsDir.listFiles();
                if (files != null) {
                    for (File f : files) {
                        deleteRecursively(f);
                    }
                }
            }
            StorageUtils.ensureDirectoriesExist(app);
            app.getSharedPreferences("BeepPrefs", Context.MODE_PRIVATE).edit().clear().commit();
            app.getSharedPreferences("BeepSecurePrefs", Context.MODE_PRIVATE).edit().clear().commit();
            app.getSharedPreferences("beep_ui_prefs", Context.MODE_PRIVATE).edit().clear().commit();
            app.getSharedPreferences("beep_tasks", Context.MODE_PRIVATE).edit().clear().commit();
            app.getSharedPreferences("beep_tasks_secure", Context.MODE_PRIVATE).edit().clear().commit();
            TaskRepository.getInstance(app).clearAllTasks();
            currentSettingsManager = new SettingsManager(app);
            currentSettingsManager.setGeminiSelected(false);
            currentSettingsManager.setGeminiApiKey("");
            currentSettingsManager.setGeminiModelName("auto");
            currentSettingsManager.setModelName("");
            currentExecutorService = MoreExecutors.newDirectExecutorService();
            currentModelRepository = new ModelRepository(app, currentSettingsManager, currentExecutorService);
            currentSharedHistoryStorage = new SharedHistoryStorage(app, currentExecutorService);
        }
    }

    private static final class ApplicationContextHolder {
        final App app;

        ApplicationContextHolder(@NonNull App app) {
            this.app = app;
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

    private TestApp app;
    private SettingsManager settingsManager;
    private TaskRepository taskRepository;
    @Nullable
    private ActivityController<TestActivity> activityController;

    @Before
    public void setUp() {
        app = (TestApp) RuntimeEnvironment.getApplication();
        TestApp.resetForTest(app);
        settingsManager = app.getSettingsManager();
        taskRepository = TaskRepository.getInstance(app);
        taskRepository.clearAllTasks();
        while (il.co.bensavit.beep.single.LocalWhisper.INSTANCE.getActiveTaskCount() > 0) {
            il.co.bensavit.beep.single.LocalWhisper.INSTANCE.notifyTaskFinished();
        }
        il.co.bensavit.beep.single.LocalWhisper.INSTANCE.release();
    }

    @After
    public void tearDown() {
        if (activityController != null) {
            activityController.destroy();
            activityController = null;
        }
        ShadowMediaPlayer.resetStaticState();
        TestApp.setExecutorServiceForTest(new ApplicationContextHolder(app), MoreExecutors.newDirectExecutorService());
        taskRepository.clearAllTasks();
    }

    @NonNull
    private File createImageFile(@NonNull String name) throws IOException {
        File imageFile = tempFolder.newFile(name);
        try (FileOutputStream fos = new FileOutputStream(imageFile)) {
            fos.write(new byte[] {1, 2, 3, 4});
        }
        return imageFile;
    }

    @NonNull
    private File createSharedWavFile(@NonNull String name) throws IOException {
        File sharedDir = app.getSharedHistoryStorage().getSharedDir();
        assertTrue(sharedDir.exists() || sharedDir.mkdirs());
        File wavFile = new File(sharedDir, name);
        try (FileOutputStream fos = new FileOutputStream(wavFile)) {
            byte[] header = new byte[44];
            ByteBuffer bb = ByteBuffer.wrap(header).order(ByteOrder.LITTLE_ENDIAN);
            bb.put("RIFF".getBytes(StandardCharsets.US_ASCII));
            bb.putInt(36 + 100);
            bb.put("WAVE".getBytes(StandardCharsets.US_ASCII));
            bb.put("fmt ".getBytes(StandardCharsets.US_ASCII));
            bb.putInt(16);
            bb.putShort((short) 1); // PCM
            bb.putShort((short) 1); // Mono
            bb.putInt(16000); // 16kHz
            bb.putInt(32000); // ByteRate
            bb.putShort((short) 2); // BlockAlign
            bb.putShort((short) 16); // BitsPerSample
            bb.put("data".getBytes(StandardCharsets.US_ASCII));
            bb.putInt(100);
            fos.write(header);
            fos.write(new byte[100]);
        }
        return wavFile;
    }

    @NonNull
    private File createSharedImageFile(@NonNull String name) throws IOException {
        File sharedDir = app.getSharedHistoryStorage().getSharedDir();
        assertTrue(sharedDir.exists() || sharedDir.mkdirs());
        File imageFile = new File(sharedDir, name);
        try (FileOutputStream fos = new FileOutputStream(imageFile)) {
            fos.write(new byte[] {1, 2, 3, 4});
        }
        return imageFile;
    }

    @NonNull
    private File createSharedTextFile(@NonNull String name) throws IOException {
        File sharedDir = app.getSharedHistoryStorage().getSharedDir();
        assertTrue(sharedDir.exists() || sharedDir.mkdirs());
        File textFile = new File(sharedDir, name);
        try (FileOutputStream fos = new FileOutputStream(textFile)) {
            fos.write("Sample text document".getBytes(StandardCharsets.UTF_8));
        }
        return textFile;
    }

    private void stageLocalModelFileOnDisk(@NonNull String modelName) throws IOException {
        File modelsDir = new File(app.getFilesDir(), StorageUtils.MODELS_DIR);
        assertTrue(modelsDir.exists() || modelsDir.mkdirs());
        File localModelFile = new File(modelsDir, modelName);
        try (FileOutputStream fos = new FileOutputStream(localModelFile)) {
            fos.write(new byte[] {1, 2, 3, 4});
        }
    }

    private void configureLocalModelReady(@NonNull String modelName) throws IOException {
        stageLocalModelFileOnDisk(modelName);
        settingsManager.setGeminiSelected(false);
        settingsManager.setModelName(modelName);
    }

    @NonNull
    private TestActivity createResumedActivity() {
        activityController = Robolectric.buildActivity(TestActivity.class).setup();
        return activityController.get();
    }

    @Test
    public void engineSetupRequest_waitsForReadyEngineAndCompletesOnlyOnce() {
        AudioRecordDialogFragment.EngineSetupRequest request =
                new AudioRecordDialogFragment.EngineSetupRequest();
        assertFalse(request.isPending());
        request.begin();
        assertTrue(request.isPending());

        assertFalse(request.complete(false));
        assertTrue(request.isPending());
        assertTrue(request.complete(true));
        assertFalse(request.isPending());
        assertFalse(request.complete(true));
    }

    @Test
    public void engineSetupRequest_cancellationPreventsLaterCompletion() {
        AudioRecordDialogFragment.EngineSetupRequest request =
                new AudioRecordDialogFragment.EngineSetupRequest();
        request.begin();
        assertTrue(request.isPending());
        request.cancel();
        assertFalse(request.isPending());

        assertFalse(request.complete(true));
    }

    @Test
    public void clearGeminiConfigResult_removesBufferedResultAndListener() {
        TestActivity activity = createResumedActivity();
        FragmentManager fragmentManager = activity.getSupportFragmentManager();
        AtomicInteger callbackCount = new AtomicInteger();

        Bundle stale = new Bundle();
        stale.putBoolean(GeminiConfigDialogFragment.RESULT_SETUP_CONFIGURED, true);
        fragmentManager.setFragmentResult(AudioRecordDialogFragment.REQUEST_KEY_GEMINI_CONFIG, stale);

        AudioRecordDialogFragment.clearGeminiConfigResult(fragmentManager);

        fragmentManager.setFragmentResultListener(
                AudioRecordDialogFragment.REQUEST_KEY_GEMINI_CONFIG,
                activity,
                (key, result) -> callbackCount.incrementAndGet()
        );
        assertEquals(0, callbackCount.get());

        AudioRecordDialogFragment.clearGeminiConfigResult(fragmentManager);
        fragmentManager.setFragmentResult(AudioRecordDialogFragment.REQUEST_KEY_GEMINI_CONFIG, stale);
        assertEquals(0, callbackCount.get());
    }

    @Test
    public void imageSetup_ignoresStaleFalseResultAndCompletesWhenNewResultArrives() throws IOException {
        settingsManager.setGeminiSelected(false);
        settingsManager.setGeminiApiKey("");
        File imageFile = createImageFile("scan.png");

        TestActivity activity = createResumedActivity();
        FragmentManager fragmentManager = activity.getSupportFragmentManager();

        Bundle staleFalse = new Bundle();
        staleFalse.putBoolean(GeminiConfigDialogFragment.RESULT_SETUP_CONFIGURED, false);
        fragmentManager.setFragmentResult(AudioRecordDialogFragment.REQUEST_KEY_GEMINI_CONFIG, staleFalse);

        AudioRecordDialogFragment dialog = AudioRecordDialogFragment.newInstance(imageFile);
        dialog.show(fragmentManager, "AudioRecord");
        fragmentManager.executePendingTransactions();

        Button positive = ((AlertDialog) dialog.requireDialog()).getButton(AlertDialog.BUTTON_POSITIVE);
        assertEquals(activity.getString(R.string.button_setup_and_describe), positive.getText().toString());

        positive.performClick();
        fragmentManager.executePendingTransactions();
        assertNotNull(fragmentManager.findFragmentByTag("GeminiConfig"));
        assertTrue(dialog.requireDialog().isShowing());

        // Simulate user saving a valid Gemini API key in the newly opened GeminiConfigDialogFragment.
        settingsManager.setGeminiApiKey("AIzaSyValidKey");
        settingsManager.setGeminiSelected(true);
        Bundle configured = new Bundle();
        configured.putBoolean(GeminiConfigDialogFragment.RESULT_SETUP_CONFIGURED, true);
        fragmentManager.setFragmentResult(AudioRecordDialogFragment.REQUEST_KEY_GEMINI_CONFIG, configured);
        fragmentManager.executePendingTransactions();
        Shadows.shadowOf(Looper.getMainLooper()).idle();

        List<TaskEntry> tasks = taskRepository.getTasksSnapshot();
        assertEquals(1, tasks.size());
        assertEquals(TaskStatus.RUNNING, tasks.get(0).status);
    }

    @Test
    public void imageSetup_ignoresStaleTrueResultAndWaitsForUserSave() throws IOException {
        settingsManager.setGeminiSelected(false);
        settingsManager.setGeminiApiKey("");
        File imageFile = createImageFile("receipt.png");

        TestActivity activity = createResumedActivity();
        FragmentManager fragmentManager = activity.getSupportFragmentManager();

        Bundle staleTrue = new Bundle();
        staleTrue.putBoolean(GeminiConfigDialogFragment.RESULT_SETUP_CONFIGURED, true);
        fragmentManager.setFragmentResult(AudioRecordDialogFragment.REQUEST_KEY_GEMINI_CONFIG, staleTrue);

        AudioRecordDialogFragment dialog = AudioRecordDialogFragment.newInstance(imageFile);
        dialog.show(fragmentManager, "AudioRecord");
        fragmentManager.executePendingTransactions();

        Button positive = ((AlertDialog) dialog.requireDialog()).getButton(AlertDialog.BUTTON_POSITIVE);
        positive.performClick();
        fragmentManager.executePendingTransactions();
        Shadows.shadowOf(Looper.getMainLooper()).idle();

        assertTrue(dialog.requireDialog().isShowing());
        assertNotNull(fragmentManager.findFragmentByTag("GeminiConfig"));
        assertTrue(taskRepository.getTasksSnapshot().isEmpty());
    }

    @Test
    public void describeImage_offlineWithGeminiKeyAndNoLocalModel_runsWithGeminiWithoutFlippingGlobalMode() throws IOException {
        TestActivity activity = createResumedActivity();
        MainViewModel viewModel = new ViewModelProvider(activity).get(MainViewModel.class);

        settingsManager.setGeminiSelected(false);
        settingsManager.setGeminiApiKey("AIzaSyOfflineKey");
        settingsManager.setGeminiModelName("gemini-2.5-flash");
        settingsManager.setModelName("missing-model.bin");
        assertTrue(viewModel.isBareState());

        File imageFile = createImageFile("note.jpg");
        AudioRecordDialogFragment dialog = AudioRecordDialogFragment.newInstance(imageFile);
        FragmentManager fragmentManager = activity.getSupportFragmentManager();
        dialog.show(fragmentManager, "AudioRecord");
        fragmentManager.executePendingTransactions();

        Button positive = ((AlertDialog) dialog.requireDialog()).getButton(AlertDialog.BUTTON_POSITIVE);
        assertEquals(activity.getString(R.string.button_describe), positive.getText().toString());

        positive.performClick();
        fragmentManager.executePendingTransactions();
        Shadows.shadowOf(Looper.getMainLooper()).idle();

        assertFalse("Global Gemini preference must remain offline", settingsManager.isGeminiSelected());
        List<TaskEntry> tasks = taskRepository.getTasksSnapshot();
        assertEquals(1, tasks.size());
        assertEquals(TaskStatus.RUNNING, tasks.get(0).status);
        assertEquals("gemini-2.5-flash", tasks.get(0).modelName);
    }

    @Test
    public void describeImage_offlineWithGeminiKeyAndLocalModel_runsWithGeminiWithoutFlippingGlobalMode() throws IOException {
        TestActivity activity = createResumedActivity();
        MainViewModel viewModel = new ViewModelProvider(activity).get(MainViewModel.class);

        String localModelName = "ggml-base.bin";
        File modelsDir = new File(app.getFilesDir(), StorageUtils.MODELS_DIR);
        assertTrue(modelsDir.exists() || modelsDir.mkdirs());
        File localModelFile = new File(modelsDir, localModelName);
        try (FileOutputStream fos = new FileOutputStream(localModelFile)) {
            fos.write(new byte[] {1, 2, 3, 4});
        }

        settingsManager.setGeminiSelected(false);
        settingsManager.setGeminiApiKey("AIzaSyOfflineKey");
        settingsManager.setGeminiModelName("gemini-2.5-flash");
        settingsManager.setModelName(localModelName);
        assertFalse(viewModel.isBareState());

        File imageFile = createImageFile("diagram.png");
        AudioRecordDialogFragment dialog = AudioRecordDialogFragment.newInstance(imageFile);
        FragmentManager fragmentManager = activity.getSupportFragmentManager();
        dialog.show(fragmentManager, "AudioRecord");
        fragmentManager.executePendingTransactions();

        Button positive = ((AlertDialog) dialog.requireDialog()).getButton(AlertDialog.BUTTON_POSITIVE);
        assertEquals(activity.getString(R.string.button_describe), positive.getText().toString());

        positive.performClick();
        fragmentManager.executePendingTransactions();
        Shadows.shadowOf(Looper.getMainLooper()).idle();

        assertFalse("Global Gemini preference must remain offline", settingsManager.isGeminiSelected());
        List<TaskEntry> tasks = taskRepository.getTasksSnapshot();
        assertEquals(1, tasks.size());
        assertEquals(TaskStatus.RUNNING, tasks.get(0).status);
        assertEquals("gemini-2.5-flash", tasks.get(0).modelName);
    }

    @Test
    public void playerMode_unrelatedAudio_whileOtherTaskRunning_allowsPlaybackAndEnqueuesSecondTask() throws IOException {
        configureLocalModelReady("ggml-base.bin");
        File fileA = createSharedWavFile("fileA.wav");
        File fileB = createSharedWavFile("fileB.wav");
        taskRepository.addTask(fileA, "task-a");

        TestActivity activity = createResumedActivity();
        MainViewModel viewModel = new ViewModelProvider(activity).get(MainViewModel.class);
        Shadows.shadowOf(Looper.getMainLooper()).idle();
        assertEquals(AppExecutionState.TRANSCRIBING, viewModel.getExecutionState());

        FragmentManager fragmentManager = activity.getSupportFragmentManager();
        AudioRecordDialogFragment dialog = AudioRecordDialogFragment.newInstance(fileB);
        dialog.show(fragmentManager, "AudioRecord");
        fragmentManager.executePendingTransactions();
        Shadows.shadowOf(Looper.getMainLooper()).idle();

        AlertDialog alertDialog = (AlertDialog) dialog.requireDialog();
        View playButton = alertDialog.findViewById(R.id.button_play);
        View transcribingNotice = alertDialog.findViewById(R.id.text_transcribing_notice);
        Button positive = alertDialog.getButton(AlertDialog.BUTTON_POSITIVE);

        assertNotNull(playButton);
        assertNotNull(transcribingNotice);
        assertTrue(playButton.isEnabled());
        assertTrue(positive.isEnabled());
        assertEquals(View.GONE, transcribingNotice.getVisibility());

        positive.performClick();
        fragmentManager.executePendingTransactions();
        Shadows.shadowOf(Looper.getMainLooper()).idle();

        assertTrue(dialog.getDialog() == null || !dialog.getDialog().isShowing());
        List<TaskEntry> tasks = taskRepository.getTasksSnapshot();
        assertEquals(2, tasks.size());

        TaskEntry taskA = taskRepository.getTask("task-a");
        assertNotNull(taskA);
        assertEquals(TaskStatus.RUNNING, taskA.status);

        boolean foundFileBRunning = false;
        for (TaskEntry entry : tasks) {
            if (!"task-a".equals(entry.taskKey)
                    && entry.file != null
                    && fileB.getAbsolutePath().equals(entry.file.getAbsolutePath())
                    && entry.status == TaskStatus.RUNNING) {
                foundFileBRunning = true;
                break;
            }
        }
        assertTrue("Expected a second RUNNING task for fileB.wav", foundFileBRunning);
    }

    @Test
    public void playerMode_sameFileBeingTranscribed_locksControlsAndAutoUnlocksOnCompletion() throws IOException {
        configureLocalModelReady("ggml-base.bin");
        File fileA = createSharedWavFile("fileA_lock.wav");
        taskRepository.addTask(fileA, "task-a-lock");

        TestActivity activity = createResumedActivity();
        MainViewModel viewModel = new ViewModelProvider(activity).get(MainViewModel.class);
        Shadows.shadowOf(Looper.getMainLooper()).idle();
        assertEquals(AppExecutionState.TRANSCRIBING, viewModel.getExecutionState());

        FragmentManager fragmentManager = activity.getSupportFragmentManager();
        AudioRecordDialogFragment dialog = AudioRecordDialogFragment.newInstance(fileA);
        dialog.show(fragmentManager, "AudioRecord");
        fragmentManager.executePendingTransactions();
        Shadows.shadowOf(Looper.getMainLooper()).idle();

        AlertDialog alertDialog = (AlertDialog) dialog.requireDialog();
        View playButton = alertDialog.findViewById(R.id.button_play);
        View rewindButton = alertDialog.findViewById(R.id.button_rewind);
        View forwardButton = alertDialog.findViewById(R.id.button_forward);
        View transcribingNotice = alertDialog.findViewById(R.id.text_transcribing_notice);
        Button positive = alertDialog.getButton(AlertDialog.BUTTON_POSITIVE);

        assertNotNull(playButton);
        assertNotNull(rewindButton);
        assertNotNull(forwardButton);
        assertNotNull(transcribingNotice);
        assertFalse(playButton.isEnabled());
        assertFalse(rewindButton.isEnabled());
        assertFalse(forwardButton.isEnabled());
        assertFalse(positive.isEnabled());
        assertEquals(View.VISIBLE, transcribingNotice.getVisibility());

        taskRepository.updateTaskResult("task-a-lock", TaskStatus.SUCCEEDED, "done", "ggml-base.bin", 1000L);
        Shadows.shadowOf(Looper.getMainLooper()).idle();

        assertTrue(alertDialog.isShowing());
        assertEquals(View.GONE, transcribingNotice.getVisibility());
        assertTrue(playButton.isEnabled());
        assertTrue(positive.isEnabled());
    }

    @Test
    public void playerMode_unrelatedImageSetup_whileOtherTaskRunning_enqueuesWithoutFlippingGlobalMode_andBlocksDuplicateClicks() throws IOException {
        settingsManager.setGeminiSelected(false);
        settingsManager.setGeminiApiKey("");
        settingsManager.setGeminiModelName("gemini-2.5-flash");

        File fileA = createSharedWavFile("fileA_img_setup.wav");
        File imageFile = createSharedImageFile("midrun_scan.png");
        taskRepository.addTask(fileA, "task-a-img");

        TestActivity activity = createResumedActivity();
        MainViewModel viewModel = new ViewModelProvider(activity).get(MainViewModel.class);
        Shadows.shadowOf(Looper.getMainLooper()).idle();
        assertEquals(AppExecutionState.TRANSCRIBING, viewModel.getExecutionState());

        FragmentManager fragmentManager = activity.getSupportFragmentManager();
        AudioRecordDialogFragment dialog = AudioRecordDialogFragment.newInstance(imageFile);
        dialog.show(fragmentManager, "AudioRecord");
        fragmentManager.executePendingTransactions();
        Shadows.shadowOf(Looper.getMainLooper()).idle();

        AlertDialog alertDialog = (AlertDialog) dialog.requireDialog();
        View transcribingNotice = alertDialog.findViewById(R.id.text_transcribing_notice);
        Button positive = alertDialog.getButton(AlertDialog.BUTTON_POSITIVE);
        assertNotNull(transcribingNotice);
        assertEquals(View.GONE, transcribingNotice.getVisibility());
        assertTrue(positive.isEnabled());
        assertEquals(activity.getString(R.string.button_setup_and_describe), positive.getText().toString());

        positive.performClick();
        fragmentManager.executePendingTransactions();
        Fragment firstGeminiDialog = fragmentManager.findFragmentByTag("GeminiConfig");
        assertNotNull(firstGeminiDialog);

        // Second rapid tap while setup is pending must be ignored without creating a duplicate setup modal.
        positive.performClick();
        fragmentManager.executePendingTransactions();
        assertSame(firstGeminiDialog, fragmentManager.findFragmentByTag("GeminiConfig"));

        // Simulate card-scoped Gemini setup save (API key saved without flipping global Gemini preference).
        settingsManager.setGeminiApiKey("AIzaSyMidRunKey");
        Bundle configured = new Bundle();
        configured.putBoolean(GeminiConfigDialogFragment.RESULT_SETUP_CONFIGURED, true);
        fragmentManager.setFragmentResult(AudioRecordDialogFragment.REQUEST_KEY_GEMINI_CONFIG, configured);
        fragmentManager.executePendingTransactions();
        Shadows.shadowOf(Looper.getMainLooper()).idle();

        assertFalse("Global Gemini preference must remain offline", settingsManager.isGeminiSelected());
        assertTrue(dialog.getDialog() == null || !dialog.getDialog().isShowing());

        List<TaskEntry> tasks = taskRepository.getTasksSnapshot();
        assertEquals(2, tasks.size());
        TaskEntry taskA = taskRepository.getTask("task-a-img");
        assertNotNull(taskA);
        assertEquals(TaskStatus.RUNNING, taskA.status);

        boolean foundImageRunning = false;
        for (TaskEntry entry : tasks) {
            if (!"task-a-img".equals(entry.taskKey)
                    && entry.file != null
                    && imageFile.getAbsolutePath().equals(entry.file.getAbsolutePath())
                    && entry.status == TaskStatus.RUNNING
                    && "gemini-2.5-flash".equals(entry.modelName)) {
                foundImageRunning = true;
                break;
            }
        }
        assertTrue("Expected card-scoped Gemini task to enqueue mid-run", foundImageRunning);
    }

    @Test
    public void playerMode_engineSetupToctou_abortsEnqueueIfTargetFileStartsTranscribingBeforeSetupCompletes() throws IOException {
        settingsManager.setGeminiSelected(false);
        settingsManager.setGeminiApiKey("");
        File imageFile = createSharedImageFile("race_scan.png");

        TestActivity activity = createResumedActivity();
        FragmentManager fragmentManager = activity.getSupportFragmentManager();
        AudioRecordDialogFragment dialog = AudioRecordDialogFragment.newInstance(imageFile);
        dialog.show(fragmentManager, "AudioRecord");
        fragmentManager.executePendingTransactions();

        AlertDialog alertDialog = (AlertDialog) dialog.requireDialog();
        Button positive = alertDialog.getButton(AlertDialog.BUTTON_POSITIVE);
        positive.performClick();
        fragmentManager.executePendingTransactions();
        assertNotNull(fragmentManager.findFragmentByTag("GeminiConfig"));

        // Target file starts transcribing before the setup dialog finishes.
        taskRepository.addTask(imageFile, "task-race");
        Shadows.shadowOf(Looper.getMainLooper()).idle();

        settingsManager.setGeminiApiKey("AIzaSyRaceKey");
        Bundle configured = new Bundle();
        configured.putBoolean(GeminiConfigDialogFragment.RESULT_SETUP_CONFIGURED, true);
        fragmentManager.setFragmentResult(AudioRecordDialogFragment.REQUEST_KEY_GEMINI_CONFIG, configured);
        fragmentManager.executePendingTransactions();
        Shadows.shadowOf(Looper.getMainLooper()).idle();

        List<TaskEntry> tasks = taskRepository.getTasksSnapshot();
        assertEquals("TOCTOU guard must prevent duplicate enqueue", 1, tasks.size());
        assertEquals("task-race", tasks.get(0).taskKey);
        assertTrue(alertDialog.isShowing());
        View transcribingNotice = alertDialog.findViewById(R.id.text_transcribing_notice);
        assertNotNull(transcribingNotice);
        assertEquals(View.VISIBLE, transcribingNotice.getVisibility());
        assertFalse(positive.isEnabled());
    }

    @Test
    public void imageSetup_backgroundSaveInstanceState_preservesPendingSetupAndAutoEnqueuesOnReturn() throws IOException {
        settingsManager.setGeminiSelected(false);
        settingsManager.setGeminiApiKey("");
        settingsManager.setGeminiModelName("gemini-2.5-flash");
        File imageFile = createSharedImageFile("background_key_copy.png");

        TestActivity activity = createResumedActivity();
        FragmentManager fragmentManager = activity.getSupportFragmentManager();
        AudioRecordDialogFragment dialog = AudioRecordDialogFragment.newInstance(imageFile);
        dialog.show(fragmentManager, "AudioRecord");
        fragmentManager.executePendingTransactions();

        Button positive = ((AlertDialog) dialog.requireDialog()).getButton(AlertDialog.BUTTON_POSITIVE);
        positive.performClick();
        fragmentManager.executePendingTransactions();
        assertNotNull(fragmentManager.findFragmentByTag("GeminiConfig"));
        assertFalse(positive.isEnabled());

        // Simulate user tapping "Open Google AI Studio" (backgrounding Activity and triggering onSaveInstanceState).
        Bundle savedState = new Bundle();
        assertNotNull(activityController);
        activityController.pause().stop().saveInstanceState(savedState);
        activityController.start().resume();
        Shadows.shadowOf(Looper.getMainLooper()).idle();

        settingsManager.setGeminiApiKey("AIzaSyFromBrowser");
        Bundle configured = new Bundle();
        configured.putBoolean(GeminiConfigDialogFragment.RESULT_SETUP_CONFIGURED, true);
        fragmentManager.setFragmentResult(AudioRecordDialogFragment.REQUEST_KEY_GEMINI_CONFIG, configured);
        fragmentManager.executePendingTransactions();
        Shadows.shadowOf(Looper.getMainLooper()).idle();

        assertFalse("Global Gemini mode must remain offline", settingsManager.isGeminiSelected());
        assertTrue(dialog.getDialog() == null || !dialog.getDialog().isShowing());
        List<TaskEntry> tasks = taskRepository.getTasksSnapshot();
        assertEquals(1, tasks.size());
        assertEquals(TaskStatus.RUNNING, tasks.get(0).status);
        assertEquals("gemini-2.5-flash", tasks.get(0).modelName);
    }

    @Test
    public void imageSetup_activityRecreation_restoresPendingGuardAndResultListener_andCompletesEnqueue() throws IOException {
        settingsManager.setGeminiSelected(false);
        settingsManager.setGeminiApiKey("");
        settingsManager.setGeminiModelName("gemini-2.5-flash");
        File imageFile = createSharedImageFile("rotate_setup.png");

        TestActivity activity = createResumedActivity();
        FragmentManager initialFm = activity.getSupportFragmentManager();
        AudioRecordDialogFragment dialog = AudioRecordDialogFragment.newInstance(imageFile);
        dialog.show(initialFm, "AudioRecord");
        initialFm.executePendingTransactions();

        ((AlertDialog) dialog.requireDialog()).getButton(AlertDialog.BUTTON_POSITIVE).performClick();
        initialFm.executePendingTransactions();
        assertNotNull(initialFm.findFragmentByTag("GeminiConfig"));

        // Rotate / recreate Activity while GeminiConfigDialogFragment is open.
        assertNotNull(activityController);
        activityController.recreate();
        Shadows.shadowOf(Looper.getMainLooper()).idle();

        TestActivity recreatedActivity = activityController.get();
        FragmentManager recreatedFm = recreatedActivity.getSupportFragmentManager();
        AudioRecordDialogFragment recreatedDialog =
                (AudioRecordDialogFragment) recreatedFm.findFragmentByTag("AudioRecord");
        Fragment recreatedGeminiDialog = recreatedFm.findFragmentByTag("GeminiConfig");
        assertNotNull(recreatedDialog);
        assertNotNull(recreatedGeminiDialog);

        Button recreatedPositive = ((AlertDialog) recreatedDialog.requireDialog()).getButton(AlertDialog.BUTTON_POSITIVE);
        assertFalse("Positive button must remain disabled while setup is pending after rotation", recreatedPositive.isEnabled());

        recreatedPositive.performClick();
        recreatedFm.executePendingTransactions();
        assertSame(recreatedGeminiDialog, recreatedFm.findFragmentByTag("GeminiConfig"));

        settingsManager.setGeminiApiKey("AIzaSyAfterRotation");
        Bundle configured = new Bundle();
        configured.putBoolean(GeminiConfigDialogFragment.RESULT_SETUP_CONFIGURED, true);
        recreatedFm.setFragmentResult(AudioRecordDialogFragment.REQUEST_KEY_GEMINI_CONFIG, configured);
        recreatedFm.executePendingTransactions();
        Shadows.shadowOf(Looper.getMainLooper()).idle();

        assertTrue(recreatedDialog.getDialog() == null || !recreatedDialog.getDialog().isShowing());
        List<TaskEntry> tasks = taskRepository.getTasksSnapshot();
        assertEquals(1, tasks.size());
        assertEquals(TaskStatus.RUNNING, tasks.get(0).status);
        assertEquals("gemini-2.5-flash", tasks.get(0).modelName);
    }

    @Test
    public void playerMode_textFile_whileOfflineTaskRunning_promptsGeminiSetupAndEnqueuesCardScopedGeminiTask() throws IOException {
        configureLocalModelReady("ggml-base.bin");
        settingsManager.setGeminiApiKey("");
        settingsManager.setGeminiModelName("gemini-2.5-flash");

        File runningWav = createSharedWavFile("offline_running.wav");
        File textFile = createSharedTextFile("meeting_notes.txt");
        taskRepository.addTask(runningWav, "task-offline-wav");

        TestActivity activity = createResumedActivity();
        MainViewModel viewModel = new ViewModelProvider(activity).get(MainViewModel.class);
        Shadows.shadowOf(Looper.getMainLooper()).idle();
        assertEquals(AppExecutionState.TRANSCRIBING, viewModel.getExecutionState());

        FragmentManager fragmentManager = activity.getSupportFragmentManager();
        AudioRecordDialogFragment dialog = AudioRecordDialogFragment.newInstance(textFile);
        dialog.show(fragmentManager, "AudioRecord");
        fragmentManager.executePendingTransactions();
        Shadows.shadowOf(Looper.getMainLooper()).idle();

        AlertDialog alertDialog = (AlertDialog) dialog.requireDialog();
        TextView bareNotice = alertDialog.findViewById(R.id.text_bare_state_notice);
        Button positive = alertDialog.getButton(AlertDialog.BUTTON_POSITIVE);
        assertNotNull(bareNotice);
        assertEquals(View.VISIBLE, bareNotice.getVisibility());
        assertEquals(activity.getString(R.string.image_text_requires_gemini), bareNotice.getText().toString());
        assertEquals(activity.getString(R.string.button_setup_and_transcribe), positive.getText().toString());
        assertTrue(positive.isEnabled());

        positive.performClick();
        fragmentManager.executePendingTransactions();
        assertNotNull("Text file missing Gemini key must prompt GeminiConfigDialogFragment", fragmentManager.findFragmentByTag("GeminiConfig"));

        settingsManager.setGeminiApiKey("AIzaSyTextCardKey");
        Bundle configured = new Bundle();
        configured.putBoolean(GeminiConfigDialogFragment.RESULT_SETUP_CONFIGURED, true);
        fragmentManager.setFragmentResult(AudioRecordDialogFragment.REQUEST_KEY_GEMINI_CONFIG, configured);
        fragmentManager.executePendingTransactions();
        Shadows.shadowOf(Looper.getMainLooper()).idle();

        assertFalse("Global mode must stay offline", settingsManager.isGeminiSelected());
        assertTrue(dialog.getDialog() == null || !dialog.getDialog().isShowing());

        List<TaskEntry> tasks = taskRepository.getTasksSnapshot();
        assertEquals(2, tasks.size());
        boolean foundTextGeminiTask = false;
        for (TaskEntry entry : tasks) {
            if (!"task-offline-wav".equals(entry.taskKey)
                    && entry.file != null
                    && textFile.getAbsolutePath().equals(entry.file.getAbsolutePath())
                    && entry.status == TaskStatus.RUNNING
                    && entry.executionConfig != null
                    && entry.executionConfig.useGemini
                    && "gemini-2.5-flash".equals(entry.modelName)) {
                foundTextGeminiTask = true;
                break;
            }
        }
        assertTrue("Expected card-scoped Gemini task for text file", foundTextGeminiTask);

        // With Gemini key now configured while still in Offline mode, a second text file enqueues directly on Gemini.
        File configuredTextFile = createSharedTextFile("configured_summary.txt");
        AudioRecordDialogFragment secondTextDialog = AudioRecordDialogFragment.newInstance(configuredTextFile);
        secondTextDialog.show(fragmentManager, "AudioRecord");
        fragmentManager.executePendingTransactions();
        Shadows.shadowOf(Looper.getMainLooper()).idle();

        Button secondPositive = ((AlertDialog) secondTextDialog.requireDialog()).getButton(AlertDialog.BUTTON_POSITIVE);
        assertEquals(activity.getString(R.string.button_transcribe), secondPositive.getText().toString());
        secondPositive.performClick();
        fragmentManager.executePendingTransactions();
        Shadows.shadowOf(Looper.getMainLooper()).idle();

        assertFalse("Global mode must remain offline", settingsManager.isGeminiSelected());
        assertEquals(3, taskRepository.getTasksSnapshot().size());
    }

    @Test
    public void playerMode_whenExecutionStateRecording_pausesPlaybackDisablesTransportAndDismissDoesNotClobberRecordingState() throws IOException {
        configureLocalModelReady("ggml-base.bin");
        File fileB = createSharedWavFile("player_vs_recording.wav");
        ShadowMediaPlayer.addMediaInfo(
                DataSource.toDataSource(fileB.getAbsolutePath()),
                new ShadowMediaPlayer.MediaInfo(10_000, 0)
        );

        TestActivity activity = createResumedActivity();
        MainViewModel viewModel = new ViewModelProvider(activity).get(MainViewModel.class);
        FragmentManager fragmentManager = activity.getSupportFragmentManager();

        AudioRecordDialogFragment dialog = AudioRecordDialogFragment.newInstance(fileB);
        dialog.show(fragmentManager, "AudioRecord");
        fragmentManager.executePendingTransactions();
        Shadows.shadowOf(Looper.getMainLooper()).idle();

        AlertDialog alertDialog = (AlertDialog) dialog.requireDialog();
        View playButton = alertDialog.findViewById(R.id.button_play);
        View rewindButton = alertDialog.findViewById(R.id.button_rewind);
        View forwardButton = alertDialog.findViewById(R.id.button_forward);
        TextView statusText = alertDialog.findViewById(R.id.text_recording_status);
        Button positive = alertDialog.getButton(AlertDialog.BUTTON_POSITIVE);
        Button negative = alertDialog.getButton(AlertDialog.BUTTON_NEGATIVE);

        assertNotNull(playButton);
        assertNotNull(rewindButton);
        assertNotNull(forwardButton);
        assertNotNull(statusText);

        // Seek to 5s and start playback while IDLE.
        forwardButton.performClick();
        playButton.performClick();
        Shadows.shadowOf(Looper.getMainLooper()).idle();
        assertEquals(activity.getString(R.string.audio_dialog_playing), statusText.getText().toString());

        // Transition global state to RECORDING -> active playback must pause and transport controls disable.
        viewModel.updateExecutionState(AppExecutionState.RECORDING);
        Shadows.shadowOf(Looper.getMainLooper()).idle();

        assertEquals(activity.getString(R.string.audio_dialog_paused), statusText.getText().toString());
        assertFalse(playButton.isEnabled());
        assertFalse(rewindButton.isEnabled());
        assertFalse(forwardButton.isEnabled());
        assertFalse(positive.isEnabled());

        // Dismissing Read-Only Player Mode must NOT clobber AppExecutionState.RECORDING.
        negative.performClick();
        fragmentManager.executePendingTransactions();
        Shadows.shadowOf(Looper.getMainLooper()).idle();
        assertEquals(AppExecutionState.RECORDING, viewModel.getExecutionState());
    }

    @Test
    public void playerMode_cancelledSetup_resetsPendingStateAndReEnablesPositiveButton() throws IOException {
        settingsManager.setGeminiSelected(false);
        settingsManager.setGeminiApiKey("");
        settingsManager.setModelName("");
        File wavFile = createSharedWavFile("cancel_setup.wav");

        TestActivity activity = createResumedActivity();
        FragmentManager fragmentManager = activity.getSupportFragmentManager();
        AudioRecordDialogFragment dialog = AudioRecordDialogFragment.newInstance(wavFile);
        dialog.show(fragmentManager, "AudioRecord");
        fragmentManager.executePendingTransactions();
        Shadows.shadowOf(Looper.getMainLooper()).idle();

        AlertDialog audioAlert = (AlertDialog) dialog.requireDialog();
        Button positive = audioAlert.getButton(AlertDialog.BUTTON_POSITIVE);
        assertTrue(positive.isEnabled());

        // Open ModelPickerAndDownloader and cancel it.
        positive.performClick();
        Shadows.shadowOf(Looper.getMainLooper()).idle();
        assertFalse("Positive button must disable while setup modal is pending", positive.isEnabled());

        AlertDialog pickerAlert = (AlertDialog) ShadowDialog.getLatestDialog();
        assertNotNull(pickerAlert);
        pickerAlert.getButton(DialogInterface.BUTTON_NEGATIVE).performClick();
        Shadows.shadowOf(Looper.getMainLooper()).idle();

        assertTrue("Cancelling ModelPickerAndDownloader must re-enable positive button", positive.isEnabled());

        // Clicking positive again must reopen ModelPickerAndDownloader (not wedged).
        positive.performClick();
        Shadows.shadowOf(Looper.getMainLooper()).idle();
        AlertDialog secondPickerAlert = (AlertDialog) ShadowDialog.getLatestDialog();
        assertNotNull(secondPickerAlert);
        assertTrue(secondPickerAlert.isShowing());
        secondPickerAlert.dismiss();
    }

    @Test
    public void playerMode_whileAsyncImportInFlight_reportsFileBeingTranscribed_andRecorderTempWavIsStillDeleted() throws IOException {
        configureLocalModelReady("ggml-base.bin");
        File fileA = createSharedWavFile("fileA_async.wav");
        File fileB = createSharedWavFile("fileB_async.wav");
        taskRepository.addTask(fileA, "task-a-async");

        ArrayBlockingQueue<Runnable> importQueue = new ArrayBlockingQueue<>(8);
        ExecutorService manualExecutor = new AbstractExecutorService() {
            private volatile boolean shutdown = false;

            @Override
            public void shutdown() {
                shutdown = true;
            }

            @NonNull
            @Override
            public List<Runnable> shutdownNow() {
                shutdown = true;
                List<Runnable> drained = new ArrayList<>();
                importQueue.drainTo(drained);
                return drained;
            }

            @Override
            public boolean isShutdown() {
                return shutdown;
            }

            @Override
            public boolean isTerminated() {
                return shutdown && importQueue.isEmpty();
            }

            @Override
            public boolean awaitTermination(long timeout, @NonNull TimeUnit unit) {
                return isTerminated();
            }

            @Override
            public void execute(@NonNull Runnable command) {
                if (shutdown) {
                    throw new RejectedExecutionException("Shut down");
                }
                importQueue.add(command);
            }
        };
        TestApp.setExecutorServiceForTest(new ApplicationContextHolder(app), manualExecutor);

        TestActivity activity = createResumedActivity();
        MainViewModel viewModel = new ViewModelProvider(activity).get(MainViewModel.class);
        FragmentManager fragmentManager = activity.getSupportFragmentManager();
        Shadows.shadowOf(Looper.getMainLooper()).idle();

        AudioRecordDialogFragment firstDialog = AudioRecordDialogFragment.newInstance(fileB);
        firstDialog.show(fragmentManager, "AudioRecord");
        fragmentManager.executePendingTransactions();
        ((AlertDialog) firstDialog.requireDialog()).getButton(AlertDialog.BUTTON_POSITIVE).performClick();
        fragmentManager.executePendingTransactions();

        // Background importer has not executed yet, so TaskRepository still has only task-a-async.
        assertEquals(1, taskRepository.getTasksSnapshot().size());
        assertTrue("fileB must be reported as being transcribed while async import is in flight", viewModel.isFileBeingTranscribed(fileB));

        // Re-opening Player Mode for fileB during async preparation must lock controls and show notice.
        AudioRecordDialogFragment secondDialog = AudioRecordDialogFragment.newInstance(fileB);
        secondDialog.show(fragmentManager, "AudioRecord");
        fragmentManager.executePendingTransactions();
        Shadows.shadowOf(Looper.getMainLooper()).idle();

        AlertDialog secondAlert = (AlertDialog) secondDialog.requireDialog();
        Button secondPositive = secondAlert.getButton(AlertDialog.BUTTON_POSITIVE);
        View secondNotice = secondAlert.findViewById(R.id.text_transcribing_notice);
        assertNotNull(secondNotice);
        assertFalse(secondPositive.isEnabled());
        assertEquals(View.VISIBLE, secondNotice.getVisibility());

        // Drain queued import worker and main thread -> task transitions into TaskRepository cleanly.
        Runnable importWorker = importQueue.poll();
        assertNotNull(importWorker);
        importWorker.run();
        Shadows.shadowOf(Looper.getMainLooper()).idle();

        assertEquals(2, taskRepository.getTasksSnapshot().size());
        secondDialog.dismiss();
        fragmentManager.executePendingTransactions();

        // Verify Recorder Mode temporary cacheDir WAV passed as tempSourceToDeleteAfterCopy is still deleted after copy.
        File tempRecorded = new File(activity.getCacheDir(), "record_temp_check.wav");
        try (FileOutputStream fos = new FileOutputStream(tempRecorded)) {
            fos.write(new byte[128]);
        }
        assertTrue(tempRecorded.exists());
        viewModel.handleSharedUri(Uri.fromFile(tempRecorded), tempRecorded.getName(), true, tempRecorded);
        Runnable tempImportWorker = importQueue.poll();
        assertNotNull(tempImportWorker);
        tempImportWorker.run();
        Shadows.shadowOf(Looper.getMainLooper()).idle();

        assertFalse("Temporary Recorder Mode WAV must be deleted after import copy", tempRecorded.exists());
    }

    @Test
    public void playerMode_unrelatedAudio_midRunTransportActionsAndAutoPauseWhenTargetStartsTranscribing() throws IOException {
        configureLocalModelReady("ggml-base.bin");
        File fileA = createSharedWavFile("transport_running_a.wav");
        File fileB = createSharedWavFile("transport_preview_b.wav");
        ShadowMediaPlayer.addMediaInfo(
                DataSource.toDataSource(fileB.getAbsolutePath()),
                new ShadowMediaPlayer.MediaInfo(10_000, 0)
        );
        taskRepository.addTask(fileA, "task-transport-a");

        TestActivity activity = createResumedActivity();
        MainViewModel viewModel = new ViewModelProvider(activity).get(MainViewModel.class);
        Shadows.shadowOf(Looper.getMainLooper()).idle();
        assertEquals(AppExecutionState.TRANSCRIBING, viewModel.getExecutionState());

        FragmentManager fragmentManager = activity.getSupportFragmentManager();
        AudioRecordDialogFragment dialog = AudioRecordDialogFragment.newInstance(fileB);
        dialog.show(fragmentManager, "AudioRecord");
        fragmentManager.executePendingTransactions();
        Shadows.shadowOf(Looper.getMainLooper()).idle();

        AlertDialog alertDialog = (AlertDialog) dialog.requireDialog();
        View playButton = alertDialog.findViewById(R.id.button_play);
        View rewindButton = alertDialog.findViewById(R.id.button_rewind);
        View forwardButton = alertDialog.findViewById(R.id.button_forward);
        TextView statusText = alertDialog.findViewById(R.id.text_recording_status);
        TextView timerText = alertDialog.findViewById(R.id.text_timer);
        View transcribingNotice = alertDialog.findViewById(R.id.text_transcribing_notice);
        Button positive = alertDialog.getButton(AlertDialog.BUTTON_POSITIVE);

        assertNotNull(playButton);
        assertNotNull(rewindButton);
        assertNotNull(forwardButton);
        assertNotNull(statusText);
        assertNotNull(timerText);
        assertNotNull(transcribingNotice);

        // At 00:00 / 00:10, forward is enabled and rewind is disabled.
        assertFalse(rewindButton.isEnabled());
        assertTrue(forwardButton.isEnabled());

        // Seek forward +5s while another task is transcribing -> 00:05 / 00:10, rewind becomes enabled.
        forwardButton.performClick();
        Shadows.shadowOf(Looper.getMainLooper()).idle();
        assertEquals("00:05 / 00:10", timerText.getText().toString());
        assertTrue(rewindButton.isEnabled());

        // Seek back -5s -> 00:00 / 00:10.
        rewindButton.performClick();
        Shadows.shadowOf(Looper.getMainLooper()).idle();
        assertEquals("00:00 / 00:10", timerText.getText().toString());

        // Start playback mid-run -> status transitions to Playing and positive disables while playing.
        playButton.performClick();
        Shadows.shadowOf(Looper.getMainLooper()).idle();
        assertEquals(activity.getString(R.string.audio_dialog_playing), statusText.getText().toString());
        assertFalse(positive.isEnabled());

        // Target fileB begins transcribing externally -> active playback auto-pauses and locks with notice.
        taskRepository.addTask(fileB, "task-transport-b");
        Shadows.shadowOf(Looper.getMainLooper()).idle();

        assertEquals(activity.getString(R.string.audio_dialog_paused), statusText.getText().toString());
        assertFalse(playButton.isEnabled());
        assertFalse(rewindButton.isEnabled());
        assertFalse(forwardButton.isEnabled());
        assertFalse(positive.isEnabled());
        assertEquals(View.VISIBLE, transcribingNotice.getVisibility());
    }

    @Test
    public void playerMode_unrelatedAudioBareState_whileOtherTaskRunning_setsUpLocalModelWithoutMutatingGlobalDefaultAndEnqueues() throws IOException {
        settingsManager.setGeminiSelected(false);
        settingsManager.setGeminiApiKey("");
        settingsManager.setModelName("");
        stageLocalModelFileOnDisk("ggml-base.bin");

        File fileA = createSharedWavFile("bare_audio_a.wav");
        File fileB = createSharedWavFile("bare_audio_b.wav");
        taskRepository.addTask(fileA, "task-bare-a", "w1", "ggml-tiny.bin", 1000L);

        TestActivity activity = createResumedActivity();
        MainViewModel viewModel = new ViewModelProvider(activity).get(MainViewModel.class);
        Shadows.shadowOf(Looper.getMainLooper()).idle();
        assertTrue(viewModel.isBareState());
        assertEquals(AppExecutionState.TRANSCRIBING, viewModel.getExecutionState());

        FragmentManager fragmentManager = activity.getSupportFragmentManager();
        AudioRecordDialogFragment dialog = AudioRecordDialogFragment.newInstance(fileB);
        dialog.show(fragmentManager, "AudioRecord");
        fragmentManager.executePendingTransactions();
        Shadows.shadowOf(Looper.getMainLooper()).idle();

        AlertDialog audioAlert = (AlertDialog) dialog.requireDialog();
        Button positive = audioAlert.getButton(AlertDialog.BUTTON_POSITIVE);
        View bareNotice = audioAlert.findViewById(R.id.text_bare_state_notice);
        assertNotNull(bareNotice);
        assertEquals(View.VISIBLE, bareNotice.getVisibility());
        assertEquals(activity.getString(R.string.button_setup_and_transcribe), positive.getText().toString());

        positive.performClick();
        Shadows.shadowOf(Looper.getMainLooper()).idle();

        AlertDialog pickerDialog = (AlertDialog) ShadowDialog.getLatestDialog();
        assertNotNull(pickerDialog);
        ListView modelList = pickerDialog.getListView();
        assertNotNull(modelList);

        int baseIndex = -1;
        for (int i = 0; i < modelList.getAdapter().getCount(); i++) {
            if ("ggml-base.bin".equals(modelList.getAdapter().getItem(i))) {
                baseIndex = i;
                break;
            }
        }
        assertTrue("Expected ggml-base.bin in model picker", baseIndex >= 0);

        modelList.performItemClick(modelList.getAdapter().getView(baseIndex, null, modelList), baseIndex, baseIndex);
        fragmentManager.executePendingTransactions();
        Shadows.shadowOf(Looper.getMainLooper()).idle();
        Shadows.shadowOf(Looper.getMainLooper()).idle();
        for (int i = 0; i < 50; i++) {
            Shadows.shadowOf(Looper.getMainLooper()).idle();
            fragmentManager.executePendingTransactions();
            if (taskRepository.getTasksSnapshot().size() >= 2) {
                break;
            }
            try { Thread.sleep(20); } catch (InterruptedException ignored) {}
        }
        Shadows.shadowOf(Looper.getMainLooper()).idle();
        fragmentManager.executePendingTransactions();

        assertEquals("Card-scoped model picker must not overwrite global default modelName", "", settingsManager.getModelName());
        assertTrue(dialog.getDialog() == null || !dialog.getDialog().isShowing());

        List<TaskEntry> tasks = taskRepository.getTasksSnapshot();
        assertEquals(2, tasks.size());
        boolean foundFileBWithBaseModel = false;
        for (TaskEntry entry : tasks) {
            if (!"task-bare-a".equals(entry.taskKey)
                    && entry.file != null
                    && fileB.getCanonicalPath().equals(entry.file.getCanonicalPath())
                    && entry.status == TaskStatus.RUNNING
                    && entry.executionConfig != null
                    && !entry.executionConfig.useGemini
                    && "ggml-base.bin".equals(entry.executionConfig.requestedModelName)) {
                foundFileBWithBaseModel = true;
                break;
            }
        }
        assertTrue("Expected card-scoped offline ggml-base.bin task for fileB", foundFileBWithBaseModel);
    }

    @Test
    public void recorderMode_whenExecutionTransitionsToTranscribing_locksControlsShowsNoticeAndBlocksActions() throws IOException {
        configureLocalModelReady("ggml-base.bin");
        TestActivity activity = createResumedActivity();
        MainViewModel viewModel = new ViewModelProvider(activity).get(MainViewModel.class);
        FragmentManager fragmentManager = activity.getSupportFragmentManager();

        AudioRecordDialogFragment dialog = AudioRecordDialogFragment.newInstance(null);
        dialog.show(fragmentManager, "AudioRecord");
        fragmentManager.executePendingTransactions();
        Shadows.shadowOf(Looper.getMainLooper()).idle();

        AlertDialog alertDialog = (AlertDialog) dialog.requireDialog();
        View recordButton = alertDialog.findViewById(R.id.button_record);
        View resetButton = alertDialog.findViewById(R.id.button_reset);
        View playButton = alertDialog.findViewById(R.id.button_play);
        View transcribingNotice = alertDialog.findViewById(R.id.text_transcribing_notice);
        Button positive = alertDialog.getButton(AlertDialog.BUTTON_POSITIVE);

        assertNotNull(recordButton);
        assertNotNull(resetButton);
        assertNotNull(playButton);
        assertNotNull(transcribingNotice);
        assertTrue(recordButton.isEnabled());
        assertEquals(View.GONE, transcribingNotice.getVisibility());

        // Start a background transcription -> Recorder Mode must immediately lock and show transcribing notice.
        File otherFile = createSharedWavFile("bg_transcribe.wav");
        taskRepository.addTask(otherFile, "task-recorder-lock");
        Shadows.shadowOf(Looper.getMainLooper()).idle();
        assertEquals(AppExecutionState.TRANSCRIBING, viewModel.getExecutionState());

        assertFalse(recordButton.isEnabled());
        assertFalse(resetButton.isEnabled());
        assertFalse(playButton.isEnabled());
        assertFalse(positive.isEnabled());
        assertEquals(View.VISIBLE, transcribingNotice.getVisibility());

        recordButton.performClick();
        positive.performClick();
        Shadows.shadowOf(Looper.getMainLooper()).idle();
        assertEquals(AppExecutionState.TRANSCRIBING, viewModel.getExecutionState());
        assertEquals(1, taskRepository.getTasksSnapshot().size());
    }

    @Test
    public void transcribeControl_createsNewFileInRecorderMode_andReusesFileInPlayerMode() throws IOException {
        configureLocalModelReady("ggml-base.bin");
        TestActivity activity = createResumedActivity();
        MainViewModel viewModel = new ViewModelProvider(activity).get(MainViewModel.class);
        FragmentManager fragmentManager = activity.getSupportFragmentManager();
        File sharedDir = app.getSharedHistoryStorage().getSharedDir();

        // 1. Verify Player Mode: Transcribe reuses existing file and does NOT create a new file in sharedDir
        File existingFile = createSharedWavFile("existing_player_mode.wav");
        File[] initialSharedFiles = sharedDir.listFiles();
        int initialCount = initialSharedFiles != null ? initialSharedFiles.length : 0;

        AudioRecordDialogFragment playerDialog = AudioRecordDialogFragment.newInstance(existingFile);
        playerDialog.show(fragmentManager, "AudioRecordPlayer");
        fragmentManager.executePendingTransactions();
        Shadows.shadowOf(Looper.getMainLooper()).idle();

        AlertDialog playerAlert = (AlertDialog) playerDialog.requireDialog();
        Button playerPositive = playerAlert.getButton(AlertDialog.BUTTON_POSITIVE);
        playerPositive.performClick();
        fragmentManager.executePendingTransactions();
        Shadows.shadowOf(Looper.getMainLooper()).idle();

        File[] afterPlayerSharedFiles = sharedDir.listFiles();
        int afterPlayerCount = afterPlayerSharedFiles != null ? afterPlayerSharedFiles.length : 0;
        assertEquals("Player Mode transcribe must NOT create a new file in sharedDir", initialCount, afterPlayerCount);
        assertEquals(1, taskRepository.getTasksSnapshot().size());
        assertEquals(existingFile.getCanonicalPath(), taskRepository.getTasksSnapshot().get(0).file.getCanonicalPath());

        // 2. Verify Recorder Mode: Transcribe creates a NEW file in sharedDir from the temporary recording
        File tempRecordedFile = new File(activity.getCacheDir(), "recording_temp.wav");
        try (FileOutputStream fos = new FileOutputStream(tempRecordedFile)) {
            byte[] header = new byte[44];
            ByteBuffer bb = ByteBuffer.wrap(header).order(ByteOrder.LITTLE_ENDIAN);
            bb.put("RIFF".getBytes(StandardCharsets.US_ASCII));
            bb.putInt(36 + 100);
            bb.put("WAVE".getBytes(StandardCharsets.US_ASCII));
            bb.put("fmt ".getBytes(StandardCharsets.US_ASCII));
            bb.putInt(16);
            bb.putShort((short) 1); // PCM
            bb.putShort((short) 1); // Mono
            bb.putInt(16000); // 16kHz
            bb.putInt(32000); // ByteRate
            bb.putShort((short) 2); // BlockAlign
            bb.putShort((short) 16); // BitsPerSample
            bb.put("data".getBytes(StandardCharsets.US_ASCII));
            bb.putInt(100);
            fos.write(header);
            fos.write(new byte[100]);
        }
        assertTrue(tempRecordedFile.exists());

        viewModel.handleSharedUri(Uri.fromFile(tempRecordedFile), tempRecordedFile.getName(), true, tempRecordedFile);
        Shadows.shadowOf(Looper.getMainLooper()).idle();

        File[] afterRecorderSharedFiles = sharedDir.listFiles();
        int afterRecorderCount = afterRecorderSharedFiles != null ? afterRecorderSharedFiles.length : 0;
        assertEquals("Recorder Mode transcribe MUST create a new file in sharedDir", initialCount + 1, afterRecorderCount);
        assertEquals(2, taskRepository.getTasksSnapshot().size());
        assertFalse("Temporary recording WAV must be deleted after being copied to sharedDir", tempRecordedFile.exists());

        Shadows.shadowOf(Looper.getMainLooper()).idle();
        taskRepository.clearAllTasks();
    }
}


