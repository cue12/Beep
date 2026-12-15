package il.co.bensavit.beep.data;

import android.app.Application;

import androidx.annotation.NonNull;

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

    public ModelInitializer(@NonNull Application application, @NonNull SettingsManager settingsManager) {
        this.application = application;
        this.settingsManager = settingsManager;
    }

    /**
     * Pre-initializes the local Whisper engine if local mode (non-Gemini) is active and the selected model file is valid.
     */
    public void preInitLocalModel() {
        boolean geminiSelected = settingsManager.isGeminiSelected();
        String storedModelName = settingsManager.getModelName();

        if (!geminiSelected && storedModelName != null && !storedModelName.isEmpty()) {
            LocalWhisper.INSTANCE.setModelPath(StorageUtils.MODELS_DIR + "/" + storedModelName);
            if (ModelRepository.verifyModel(application, storedModelName)) {
                try {
                    LocalWhisper.INSTANCE.init(application);
                    Logger.i(TAG, "Pre-initialized local model: " + storedModelName);
                } catch (Exception e) {
                    Logger.e(TAG, "Error pre-initializing model: " + storedModelName, e);
                }
            }
        }
        settingsManager.updateBareState();
    }
}
