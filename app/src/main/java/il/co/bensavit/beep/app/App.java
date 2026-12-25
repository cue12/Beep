package il.co.bensavit.beep.app;

import android.app.Application;

import androidx.annotation.Nullable;
import androidx.annotation.VisibleForTesting;
import androidx.work.ExistingPeriodicWorkPolicy;
import androidx.work.PeriodicWorkRequest;
import androidx.work.WorkManager;

import com.google.android.material.color.DynamicColors;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import il.co.bensavit.beep.TranscriptionTaskViewModel;
import il.co.bensavit.beep.data.ModelRepository;
import il.co.bensavit.beep.data.SettingsManager;
import il.co.bensavit.beep.data.SharedHistoryStorage;
import il.co.bensavit.beep.data.TaskRepository;
import il.co.bensavit.beep.services.GeminiService;
import il.co.bensavit.beep.services.WhisperService;
import android.os.Process;
import il.co.bensavit.beep.utils.Logger;
import il.co.bensavit.beep.utils.StorageUtils;
import il.co.bensavit.beep.workers.CleanupWorker;

/**
 * Application subclass initializing global thread pools, Material You dynamic colors,
 * memory trim monitoring, and periodic WorkManager cleanup tasks.
 *
 * <p><b>Architecture Metadata:</b></p>
 * <ul>
 *   <li><b>Threading Model:</b> Multiple Threads / Thread-Safe - Manages global ExecutorService pool</li>
 *   <li><b>Singleton / Scope:</b> Application Singleton (Android OS Application instance)</li>
 *   <li><b>Architectural Role:</b> Application Lifecycle Host & Thread Pool Initializer</li>
 *   <li><b>Statefulness:</b> Stateful (Holds global ExecutorService and Application instance reference)</li>
 * </ul>
 */
public class App extends Application {

  private static volatile App instance;

  public static App getInstance() {
    return instance;
  }

  @VisibleForTesting
  static void setInstanceForTesting(@Nullable App app) {
    instance = app;
  }

  private SettingsManager settingsManager;
  private ModelRepository modelRepository;
  private ExecutorService executorService;
  private SharedHistoryStorage sharedHistoryStorage;

  @Override
  public void onCreate() {
    super.onCreate();
    setupUncaughtExceptionHandler();
    DynamicColors.applyToActivitiesIfAvailable(this);
    StorageUtils.ensureDirectoriesExist(this);

    settingsManager = new SettingsManager(this);
    modelRepository = new ModelRepository(this, settingsManager);
    executorService = Executors.newFixedThreadPool(Math.max(2, Runtime.getRuntime().availableProcessors()));
    sharedHistoryStorage = new SharedHistoryStorage(this, executorService);
    instance = this;
    sharedHistoryStorage.ensureSampleFileAsync();
    sharedHistoryStorage.pruneOldHistoryFilesAsync();

    String apiKey = settingsManager.getGeminiApiKey();
    if (apiKey != null && !apiKey.trim().isEmpty()) {
      GeminiService.INSTANCE.fetchGeminiModels(apiKey.trim(), null, null);
    }

    scheduleCleanup();
  }

  @Override
  public void onTrimMemory(int level) {
    super.onTrimMemory(level);
    if (level == TRIM_MEMORY_RUNNING_CRITICAL || level == TRIM_MEMORY_COMPLETE) {
      if (TaskRepository.getInstance(this).hasRunningTask()) {
        Logger.w("App", "Critical system memory level: " + level + " while transcription tasks are active!");
      }
    }
    // Release native resources if memory is low, we are in background, and NOT busy
    if (level >= TRIM_MEMORY_MODERATE && !WhisperService.INSTANCE.isBusy()) {
      WhisperService.INSTANCE.release();
    }
  }

  public SettingsManager getSettingsManager() {
    return settingsManager;
  }

  public ModelRepository getModelRepository() {
    return modelRepository;
  }

  public ExecutorService getExecutorService() {
    return executorService;
  }

  public SharedHistoryStorage getSharedHistoryStorage() {
    return sharedHistoryStorage;
  }

  private void setupUncaughtExceptionHandler() {
    Thread.UncaughtExceptionHandler defaultHandler = Thread.getDefaultUncaughtExceptionHandler();
    Thread.setDefaultUncaughtExceptionHandler((thread, throwable) -> {
      try {
        Logger.e("UncaughtException", "Fatal uncaught exception on thread: " + thread.getName(), throwable);
      } catch (Throwable t) {
        // Ignore secondary errors during crash handling
      } finally {
        if (defaultHandler != null) {
          defaultHandler.uncaughtException(thread, throwable);
        } else {
          Process.killProcess(Process.myPid());
        }
      }
    });
  }

  private void scheduleCleanup() {
    PeriodicWorkRequest cleanupRequest = new PeriodicWorkRequest.Builder(
            CleanupWorker.class, 1, TimeUnit.DAYS)
            .build();

    WorkManager.getInstance(this).enqueueUniquePeriodicWork(
            "CleanupOldSharedFiles",
            ExistingPeriodicWorkPolicy.KEEP,
            cleanupRequest
    );
  }
}
