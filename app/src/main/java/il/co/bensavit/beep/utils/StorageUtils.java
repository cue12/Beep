package il.co.bensavit.beep.utils;

import android.content.Context;
import java.io.File;

/**
 * Utility class resolving internal app directory paths (`models/` and `shared/`).
 *
 * <p><b>Architecture Metadata:</b></p>
 * <ul>
 *   <li><b>Threading Model:</b> Thread-Safe / Utility</li>
 *   <li><b>Singleton / Scope:</b> N/A (Utility Class)</li>
 *   <li><b>Architectural Role:</b> Utility / Storage Path Resolver</li>
 *   <li><b>Statefulness:</b> Stateless</li>
 * </ul>
 */
public class StorageUtils {
    public static final String MODELS_DIR = "models";
    public static final String SHARED_DIR = "shared";

    public static void ensureDirectoriesExist(Context context) {
        ensureDirectoryExists(getModelsDir(context));
        ensureDirectoryExists(getSharedDir(context));
    }

    private static void ensureDirectoryExists(File dir) {
        if (!dir.exists() && !dir.mkdirs()) {
            Logger.e("StorageUtils", "Failed to create directory: " + dir.getAbsolutePath());
        }
    }

    public static File getModelsDir(Context context) {
        return new File(context.getFilesDir(), MODELS_DIR);
    }

    public static File getSharedDir(Context context) {
        return new File(context.getFilesDir(), SHARED_DIR);
    }
}
