package il.co.bensavit.beep.ui.dialogs;

import android.os.Bundle;
import android.os.Looper;
import android.widget.Button;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.app.AppCompatActivity;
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

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.atomic.AtomicInteger;

import il.co.bensavit.beep.MainViewModel;
import il.co.bensavit.beep.R;
import il.co.bensavit.beep.app.App;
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
            currentModelRepository = new ModelRepository(this, currentSettingsManager);
            currentExecutorService = MoreExecutors.newDirectExecutorService();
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
        settingsManager = app.getSettingsManager();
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
    private File createImageFile(@NonNull String name) throws IOException {
        File imageFile = tempFolder.newFile(name);
        try (FileOutputStream fos = new FileOutputStream(imageFile)) {
            fos.write(new byte[] {1, 2, 3, 4});
        }
        return imageFile;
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
        request.begin();

        assertFalse(request.complete(false));
        assertTrue(request.complete(true));
        assertFalse(request.complete(true));
    }

    @Test
    public void engineSetupRequest_cancellationPreventsLaterCompletion() {
        AudioRecordDialogFragment.EngineSetupRequest request =
                new AudioRecordDialogFragment.EngineSetupRequest();
        request.begin();
        request.cancel();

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
}
