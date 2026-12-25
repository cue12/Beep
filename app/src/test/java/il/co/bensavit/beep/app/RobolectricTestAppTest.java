package il.co.bensavit.beep.app;

import android.app.Application;

import androidx.annotation.NonNull;
import androidx.lifecycle.AndroidViewModel;
import androidx.lifecycle.ViewModelProvider;

import com.google.common.util.concurrent.MoreExecutors;

import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.lang.reflect.Field;
import java.util.Collection;
import java.util.concurrent.ExecutorService;

import il.co.bensavit.beep.data.ModelRepository;
import il.co.bensavit.beep.data.TaskRepository;
import il.co.bensavit.beep.single.LocalWhisper;
import il.co.bensavit.beep.utils.Logger;
import il.co.bensavit.beep.utils.StorageUtils;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNotSame;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

@RunWith(RobolectricTestRunner.class)
@Config(application = RobolectricTestApp.class)
public class RobolectricTestAppTest {

    public static class TestAndroidViewModel extends AndroidViewModel {
        public TestAndroidViewModel(@NonNull Application application) {
            super(application);
        }
    }

    private RobolectricTestApp app;

    @Before
    public void setUp() {
        app = (RobolectricTestApp) RuntimeEnvironment.getApplication();
    }

    @Test
    public void onCreateAndResetForTest_setsAppSingletonInstance() {
        assertSame(app, App.getInstance());

        App.setInstanceForTesting(null);
        app.resetForTest();

        assertSame(app, App.getInstance());
    }

    @Test
    public void resetForTest_invalidatesAndroidViewModelFactoryCache() {
        Application staleApp = new Application();
        ViewModelProvider.AndroidViewModelFactory staleFactory =
                ViewModelProvider.AndroidViewModelFactory.getInstance(staleApp);
        TestAndroidViewModel staleVm = staleFactory.create(TestAndroidViewModel.class);
        assertSame(staleApp, staleVm.getApplication());

        app.resetForTest();

        ViewModelProvider.AndroidViewModelFactory liveFactory =
                ViewModelProvider.AndroidViewModelFactory.getInstance(app);
        assertNotSame(staleFactory, liveFactory);
        TestAndroidViewModel liveVm = liveFactory.create(TestAndroidViewModel.class);
        assertSame(app, liveVm.getApplication());
    }

    @Test
    public void resetForTest_resetsTaskRepositorySingletonToLiveContextWithoutLeakingLogListeners() throws Exception {
        TaskRepository firstRepo = TaskRepository.getInstance(app);
        File staleAudio = new File(StorageUtils.getSharedDir(app), "stale.wav");
        firstRepo.addTask(staleAudio, "stale-task");
        assertEquals(1, firstRepo.getTasksSnapshot().size());

        int listenerCountBefore = getTaskLogListenerCount();
        app.resetForTest();

        TaskRepository secondRepo = TaskRepository.getInstance(app);
        assertNotSame(firstRepo, secondRepo);
        assertTrue(secondRepo.getTasksSnapshot().isEmpty());
        assertEquals(listenerCountBefore, getTaskLogListenerCount());

        File liveAudio = new File(StorageUtils.getSharedDir(app), "live.wav");
        secondRepo.addTask(liveAudio, "live-task");
        TaskRepository.resetInstanceForTesting();

        TaskRepository reloadedRepo = TaskRepository.getInstance(app);
        assertNotSame(secondRepo, reloadedRepo);
        assertEquals(1, reloadedRepo.getTasksSnapshot().size());
        assertEquals("live-task", reloadedRepo.getTasksSnapshot().get(0).taskKey);
        assertEquals(listenerCountBefore, getTaskLogListenerCount());
    }

    @Test
    public void setExecutorServiceForTest_preservesCustomModelRepositoryUntilReset() {
        ModelRepository customRepo = new ModelRepository(app, app.getSettingsManager(), app.getExecutorService());
        ExecutorService customExecutor = MoreExecutors.newDirectExecutorService();

        app.setModelRepositoryForTest(customRepo);
        app.setExecutorServiceForTest(customExecutor);

        assertSame(customRepo, app.getModelRepository());
        assertSame(customExecutor, app.getExecutorService());

        app.resetForTest();
        assertNotSame(customRepo, app.getModelRepository());
    }

    @Test
    public void resetForTest_cleansModelsAndSharedDirectoriesAndResetsLocalWhisper() throws IOException {
        File modelFile = new File(StorageUtils.getModelsDir(app), "custom-model.bin");
        File sharedFile = new File(StorageUtils.getSharedDir(app), "shared-clip.wav");
        writeBytes(modelFile);
        writeBytes(sharedFile);
        assertTrue(modelFile.exists());
        assertTrue(sharedFile.exists());

        LocalWhisper.INSTANCE.setModelPath("models/custom-model.bin");
        LocalWhisper.INSTANCE.setIdleTimeoutMs(5_000L);
        LocalWhisper.INSTANCE.notifyTaskStarted();
        assertEquals("custom-model.bin", LocalWhisper.INSTANCE.getCurrentModelName());
        assertEquals(5_000L, LocalWhisper.INSTANCE.getIdleTimeoutMs());
        assertEquals(1, LocalWhisper.INSTANCE.getActiveTaskCount());

        app.resetForTest();

        assertTrue(StorageUtils.getModelsDir(app).exists());
        assertTrue(StorageUtils.getSharedDir(app).exists());
        assertFalse(modelFile.exists());
        assertFalse(sharedFile.exists());
        assertEquals(0, LocalWhisper.INSTANCE.getActiveTaskCount());
        assertEquals(LocalWhisper.DEFAULT_IDLE_TIMEOUT_MS, LocalWhisper.INSTANCE.getIdleTimeoutMs());
        assertEquals("ggml-base.bin", LocalWhisper.INSTANCE.getCurrentModelName());
        assertFalse(LocalWhisper.INSTANCE.isInitialized());
    }

    private static void writeBytes(@NonNull File file) throws IOException {
        File parent = file.getParentFile();
        assertNotNull(parent);
        assertTrue(parent.exists() || parent.mkdirs());
        try (FileOutputStream fos = new FileOutputStream(file)) {
            fos.write(new byte[]{1, 2, 3, 4});
        }
    }

    private static int getTaskLogListenerCount() throws Exception {
        Field listenersField = Logger.class.getDeclaredField("taskLogListeners");
        listenersField.setAccessible(true);
        Collection<?> listeners = (Collection<?>) listenersField.get(null);
        assertNotNull(listeners);
        return listeners.size();
    }
}
