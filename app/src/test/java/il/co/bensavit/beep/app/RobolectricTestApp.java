package il.co.bensavit.beep.app;

import android.content.Context;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.lifecycle.ViewModelProvider;

import com.google.common.util.concurrent.MoreExecutors;

import java.io.File;
import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.util.concurrent.ExecutorService;

import il.co.bensavit.beep.data.ModelRepository;
import il.co.bensavit.beep.data.SettingsManager;
import il.co.bensavit.beep.data.SharedHistoryStorage;
import il.co.bensavit.beep.data.TaskRepository;
import il.co.bensavit.beep.single.LocalWhisper;
import il.co.bensavit.beep.utils.StorageUtils;

/**
 * Unified Robolectric {@link App} subclass shared across all unit tests that instantiate
 * {@code AndroidViewModel}s or host {@code MainActivity}.
 *
 * <p>AndroidX {@code ViewModelProvider.AndroidViewModelFactory} caches the first
 * {@link android.app.Application} instance in a static singleton per Robolectric sandbox.
 * Sharing a single {@code App} subclass and clearing that cached factory instance on reset
 * ensures every test class and method resolves its own live {@code Application} context
 * (including fresh files/cache directories) and dependencies.</p>
 */
public class RobolectricTestApp extends App {
    private static final String DEFAULT_LOCAL_WHISPER_MODEL_PATH = "models/ggml-base.bin";

    private SettingsManager settingsManager;
    private ModelRepository modelRepository;
    private boolean hasCustomModelRepository;
    private ExecutorService executorService;
    private SharedHistoryStorage sharedHistoryStorage;

    @Override
    public void onCreate() {
        resetForTest();
    }

    @Override
    public SettingsManager getSettingsManager() {
        return settingsManager;
    }

    @Override
    public ModelRepository getModelRepository() {
        return modelRepository;
    }

    @Override
    public ExecutorService getExecutorService() {
        return executorService;
    }

    @Override
    public SharedHistoryStorage getSharedHistoryStorage() {
        return sharedHistoryStorage;
    }

    public void resetForTest() {
        setInstanceForTesting(this);
        resetAndroidViewModelFactoryCache();
        resetLocalWhisperState();
        for (File dir : new File[]{StorageUtils.getModelsDir(this), StorageUtils.getSharedDir(this)}) {
            if (dir.exists()) {
                File[] files = dir.listFiles();
                if (files != null) {
                    for (File file : files) {
                        deleteRecursively(file);
                    }
                }
            }
        }
        StorageUtils.ensureDirectoriesExist(this);
        TaskRepository.resetInstanceForTesting();
        getSharedPreferences("BeepPrefs", Context.MODE_PRIVATE).edit().clear().commit();
        getSharedPreferences("BeepSecurePrefs", Context.MODE_PRIVATE).edit().clear().commit();
        getSharedPreferences("beep_ui_prefs", Context.MODE_PRIVATE).edit().clear().commit();
        getSharedPreferences("beep_tasks", Context.MODE_PRIVATE).edit().clear().commit();
        getSharedPreferences("beep_tasks_secure", Context.MODE_PRIVATE).edit().clear().commit();

        settingsManager = new SettingsManager(this);
        settingsManager.setGeminiSelected(false);
        settingsManager.setGeminiApiKey("");
        settingsManager.setGeminiModelName("auto");
        settingsManager.setModelName("");
        executorService = MoreExecutors.newDirectExecutorService();
        modelRepository = new ModelRepository(this, settingsManager, executorService);
        hasCustomModelRepository = false;
        sharedHistoryStorage = new SharedHistoryStorage(this, executorService);
    }

    private static void resetAndroidViewModelFactoryCache() {
        boolean cleared = false;
        for (Field field : ViewModelProvider.AndroidViewModelFactory.class.getDeclaredFields()) {
            int modifiers = field.getModifiers();
            if (Modifier.isStatic(modifiers)
                    && !Modifier.isFinal(modifiers)
                    && ViewModelProvider.AndroidViewModelFactory.class.isAssignableFrom(field.getType())) {
                field.setAccessible(true);
                try {
                    field.set(null, null);
                    cleared = true;
                } catch (IllegalAccessException e) {
                    throw new AssertionError("Failed to reset AndroidViewModelFactory cache", e);
                }
            }
        }
        if (!cleared) {
            throw new AssertionError("Expected a static AndroidViewModelFactory cache field to reset");
        }
    }

    private static void resetLocalWhisperState() {
        while (LocalWhisper.INSTANCE.getActiveTaskCount() > 0) {
            LocalWhisper.INSTANCE.notifyTaskFinished();
        }
        LocalWhisper.INSTANCE.release();
        LocalWhisper.INSTANCE.setIdleTimeoutMs(LocalWhisper.DEFAULT_IDLE_TIMEOUT_MS);
        LocalWhisper.INSTANCE.setModelPath(DEFAULT_LOCAL_WHISPER_MODEL_PATH);
    }

    public void setExecutorServiceForTest(@NonNull ExecutorService executor) {
        executorService = executor;
        if (!hasCustomModelRepository) {
            modelRepository = new ModelRepository(this, settingsManager, executor);
        }
        sharedHistoryStorage = new SharedHistoryStorage(this, executor);
    }

    public void setModelRepositoryForTest(@NonNull ModelRepository modelRepository) {
        this.modelRepository = modelRepository;
        this.hasCustomModelRepository = true;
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
            //noinspection ResultOfMethodCallIgnored
            fileOrDir.delete();
        }
    }
}
