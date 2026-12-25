package il.co.bensavit.beep.data;

import android.app.Application;

import androidx.annotation.NonNull;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.RejectedExecutionException;
import java.util.function.BooleanSupplier;

import il.co.bensavit.beep.app.App;
import il.co.bensavit.beep.single.LocalWhisper;
import il.co.bensavit.beep.utils.Logger;
import il.co.bensavit.beep.utils.StorageUtils;

/**
 * Single-responsibility manager for local speech recognition engine (Whisper) pre-initialization.
 *
 * <p>Architectural Role: Executes native model pre-initialization based on Single Source of Truth
 * data authorities ({@link SettingsManager} for user configuration and {@link ModelRepository} for model verification).
 * Maintains no persistent state of its own.</p>
 *
 * <p><b>Architecture Metadata:</b></p>
 * <ul>
 *   <li><b>Threading Model:</b> Main Thread / Caller Thread - Dispatches model path configuration and native initialization</li>
 *   <li><b>Singleton / Scope:</b> MainViewModel-Scoped / Application-Scoped lifecycle</li>
 *   <li><b>Architectural Role:</b> Engine Initialization Manager</li>
 *   <li><b>Statefulness:</b> Stateless (Operates on SSOT data authorities)</li>
 * </ul>
 */
public class ModelInitializer {

    private static final String TAG = "ModelInitializer";

    private final Application application;
    private final SettingsManager settingsManager;
    private final BooleanSupplier skipPreWarmSupplier;
    private final BooleanSupplier inLockSkipPreWarmSupplier;
    private static final class PreWarmState {
        boolean inFlight = false;
        boolean pending = false;
    }

    private final PreWarmState preWarmState = new PreWarmState();

    public ModelInitializer(@NonNull Application application, @NonNull SettingsManager settingsManager) {
        this(application, settingsManager, () -> false, () -> false);
    }

    public ModelInitializer(
            @NonNull Application application,
            @NonNull SettingsManager settingsManager,
            @NonNull BooleanSupplier skipPreWarmSupplier
    ) {
        this(application, settingsManager, skipPreWarmSupplier, () -> false);
    }

    public ModelInitializer(
            @NonNull Application application,
            @NonNull SettingsManager settingsManager,
            @NonNull BooleanSupplier skipPreWarmSupplier,
            @NonNull BooleanSupplier inLockSkipPreWarmSupplier
    ) {
        this.application = application;
        this.settingsManager = settingsManager;
        this.skipPreWarmSupplier = skipPreWarmSupplier;
        this.inLockSkipPreWarmSupplier = inLockSkipPreWarmSupplier;
    }

    /**
     * Pre-initializes the local Whisper engine asynchronously if local mode (non-Gemini) is active,
     * an offline model file is valid, and pre-warming is not blocked by active transfers or tasks.
     * When the target model is already initialized in native memory, refreshes the idle unload timer.
     */
    public void preInitLocalModel() {
        boolean geminiSelected = settingsManager.isGeminiSelected();
        String rawModelName = settingsManager.getModelName();
        String trimmedModelName = rawModelName != null ? rawModelName.trim() : "";

        if (geminiSelected || trimmedModelName.isEmpty() || application == null) {
            settingsManager.updateBareState();
            return;
        }
        if (skipPreWarmSupplier.getAsBoolean()) {
            return;
        }
        synchronized (preWarmState) {
            if (preWarmState.inFlight) {
                preWarmState.pending = true;
                return;
            }
            preWarmState.inFlight = true;
            preWarmState.pending = false;
        }

        Runnable initTask = () -> {
            String attemptedModelName = trimmedModelName;
            try {
                synchronized (preWarmState) {
                    preWarmState.pending = false;
                }
                if (settingsManager.isGeminiSelected() || skipPreWarmSupplier.getAsBoolean()) {
                    return;
                }
                String latestRawModelName = settingsManager.getModelName();
                String latestModelName = latestRawModelName != null ? latestRawModelName.trim() : "";
                if (latestModelName.isEmpty()) {
                    return;
                }
                attemptedModelName = latestModelName;
                if (!ModelRepository.verifyModel(application, latestModelName)) {
                    return;
                }

                String targetPath = StorageUtils.MODELS_DIR + "/" + latestModelName;
                synchronized (LocalWhisper.INSTANCE) {
                    String currentRawModel = settingsManager.getModelName();
                    String currentModel = currentRawModel != null ? currentRawModel.trim() : "";
                    if (settingsManager.isGeminiSelected()
                            || inLockSkipPreWarmSupplier.getAsBoolean()
                            || LocalWhisper.INSTANCE.getActiveTaskCount() > 0
                            || currentModel.isEmpty()
                            || !currentModel.equals(latestModelName)
                            || !ModelRepository.verifyModel(application, currentModel)) {
                        return;
                    }
                    LocalWhisper.INSTANCE.setModelPath(targetPath);
                    if (!LocalWhisper.INSTANCE.isInitialized()) {
                        LocalWhisper.INSTANCE.init(application);
                        Logger.i(TAG, "Pre-initialized local model: " + currentModel);
                    } else {
                        LocalWhisper.INSTANCE.scheduleIdleUnload();
                    }
                }
            } catch (Throwable e) {
                Logger.e(TAG, "Error pre-initializing model: " + attemptedModelName, e);
            } finally {
                boolean bareStateCompleted = false;
                try {
                    settingsManager.updateBareState();
                    bareStateCompleted = true;
                } finally {
                    boolean shouldReschedule;
                    synchronized (preWarmState) {
                        shouldReschedule = preWarmState.pending;
                        preWarmState.pending = false;
                        preWarmState.inFlight = false;
                    }
                    if (shouldReschedule) {
                        if (!bareStateCompleted) {
                            try {
                                preInitLocalModel();
                            } catch (Throwable rescheduleError) {
                                Logger.e(TAG, "Error rescheduling pre-warm after updateBareState failure", rescheduleError);
                            }
                        } else {
                            preInitLocalModel();
                        }
                    }
                }
            }
        };

        ExecutorService executor = (application instanceof App)
                ? ((App) application).getExecutorService()
                : null;
        if (executor != null) {
            boolean submitted = false;
            try {
                executor.execute(initTask);
                submitted = true;
            } catch (RejectedExecutionException e) {
                Logger.w(TAG, "Skipped model pre-warm; executor rejected task for: " + trimmedModelName);
            } finally {
                if (!submitted) {
                    synchronized (preWarmState) {
                        preWarmState.pending = false;
                        preWarmState.inFlight = false;
                    }
                }
            }
        } else {
            initTask.run();
        }
    }
}
