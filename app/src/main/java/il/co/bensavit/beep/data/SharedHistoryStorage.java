package il.co.bensavit.beep.data;

import android.content.Context;
import android.os.Looper;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.io.File;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.RejectedExecutionException;
import java.util.function.Consumer;
import java.util.function.Predicate;

import il.co.bensavit.beep.utils.AssetUtils;
import il.co.bensavit.beep.utils.FileUtils;
import il.co.bensavit.beep.utils.Logger;
import il.co.bensavit.beep.utils.StorageUtils;
import il.co.bensavit.beep.utils.WavHeaderValidator;

/**
 * Manages the shared audio history directory lifecycle, including sample audio seeding,
 * bounded history retention, and safe synchronous/asynchronous file cleanup.
 *
 * <p><b>Architecture Metadata:</b></p>
 * <ul>
 *   <li><b>Threading Model:</b> Thread-Safe / Background Executor - Dispatches file I/O off the main thread</li>
 *   <li><b>Singleton / Scope:</b> Application-Scoped (Instantiated via {@code App.getInstance().getSharedHistoryStorage()})</li>
 *   <li><b>Architectural Role:</b> Data Layer / Shared Audio File Storage Manager</li>
 *   <li><b>Statefulness:</b> Stateful (Holds shared directory path and executor reference)</li>
 * </ul>
 */
public class SharedHistoryStorage {

    private static final String TAG = "SharedHistoryStorage";

    public static final String SAMPLE_FILE_NAME = "jfk.wav";
    public static final String SAMPLE_ASSET_PATH = "samples/jfk.wav";
    public static final int MAX_HISTORY_FILES = 50;

    /**
     * Immutable summary of an operation that empties writable media files from a shared history folder.
     */
    public static final class EmptyResult {
        private final int deletedCount;
        private final int skippedReadOnlyCount;
        private final int skippedActiveCount;
        private final int failedCount;

        public EmptyResult(int deletedCount, int skippedReadOnlyCount, int skippedActiveCount, int failedCount) {
            this.deletedCount = deletedCount;
            this.skippedReadOnlyCount = skippedReadOnlyCount;
            this.skippedActiveCount = skippedActiveCount;
            this.failedCount = failedCount;
        }

        public int getDeletedCount() {
            return deletedCount;
        }

        public int getSkippedReadOnlyCount() {
            return skippedReadOnlyCount;
        }

        public int getSkippedActiveCount() {
            return skippedActiveCount;
        }

        public int getFailedCount() {
            return failedCount;
        }
    }

    private final Context appContext;
    private final File sharedDir;
    private final ExecutorService executorService;

    public SharedHistoryStorage(@NonNull Context context, @NonNull ExecutorService executorService) {
        this.appContext = context.getApplicationContext();
        this.sharedDir = StorageUtils.getSharedDir(this.appContext);
        this.executorService = executorService;
    }

    @NonNull
    public File getSharedDir() {
        return sharedDir;
    }

    public void ensureSampleFileAsync() {
        try {
            executorService.execute(() -> {
                File sampleFile = new File(sharedDir, SAMPLE_FILE_NAME);
                if (!sampleFile.exists() || sampleFile.length() == 0 || !WavHeaderValidator.is16kHzMonoWav(sampleFile)) {
                    if (sampleFile.exists() && !sampleFile.delete()) {
                        Logger.w(TAG, "Failed to delete corrupted or non-16kHz sample file before re-copying");
                    }
                    AssetUtils.copyFileFromAssets(appContext, SAMPLE_ASSET_PATH, sampleFile);
                }
            });
        } catch (RejectedExecutionException e) {
            Logger.w(TAG, "Failed to schedule sample file seeding: " + e.getMessage());
        }
    }

    public void pruneOldHistoryFilesAsync() {
        try {
            executorService.execute(() -> pruneOldHistoryFiles(sharedDir, MAX_HISTORY_FILES));
        } catch (RejectedExecutionException e) {
            Logger.w(TAG, "Failed to schedule history cleanup: " + e.getMessage());
        }
    }

    public static boolean isReadOnlyFile(@Nullable File file) {
        if (file == null) return false;
        return SAMPLE_FILE_NAME.equals(file.getName()) || (file.exists() && !file.canWrite());
    }

    @NonNull
    public static EmptyResult emptyWritableMediaFiles(@Nullable File sharedDir) {
        return emptyWritableMediaFiles(sharedDir, null);
    }

    @NonNull
    public static EmptyResult emptyWritableMediaFiles(
            @Nullable File sharedDir,
            @Nullable Predicate<File> isFileInUse
    ) {
        if (sharedDir == null || !sharedDir.exists() || !sharedDir.isDirectory()) {
            return new EmptyResult(0, 0, 0, 0);
        }
        File[] files = sharedDir.listFiles(FileUtils.SUPPORTED_FILE_FILTER);
        if (files == null) {
            return new EmptyResult(0, 0, 0, 0);
        }

        int deletedCount = 0;
        int skippedReadOnlyCount = 0;
        int skippedActiveCount = 0;
        int failedCount = 0;

        for (File file : files) {
            if (file == null || !file.isFile()) {
                continue;
            }
            if (isReadOnlyFile(file)) {
                skippedReadOnlyCount++;
                continue;
            }
            if (isFileInUse != null && isFileInUse.test(file)) {
                skippedActiveCount++;
                continue;
            }
            if (file.delete()) {
                deletedCount++;
                Logger.d(TAG, "Deleted shared media file: " + file.getName());
            } else if (file.exists()) {
                failedCount++;
                Logger.w(TAG, "Failed to delete shared media file: " + file.getName());
            }
        }

        return new EmptyResult(deletedCount, skippedReadOnlyCount, skippedActiveCount, failedCount);
    }

    public static void pruneOldHistoryFiles(@NonNull File sharedDir, int maxFiles) {
        File[] files = sharedDir.listFiles(FileUtils.SUPPORTED_FILE_FILTER);
        if (files == null) return;
        List<File> writableFiles = new ArrayList<>();
        for (File file : files) {
            if (!isReadOnlyFile(file)) {
                writableFiles.add(file);
            }
        }
        if (writableFiles.size() > maxFiles) {
            writableFiles.sort((f1, f2) -> Long.compare(f2.lastModified(), f1.lastModified()));
            for (int index = maxFiles; index < writableFiles.size(); index++) {
                if (writableFiles.get(index).delete()) {
                    Logger.d(TAG, "Deleted old history file: " + writableFiles.get(index).getName());
                }
            }
        }
    }

    public void deleteFileAsync(@Nullable File file) {
        deleteFileWithExecutor(executorService, file, isOnMainThread(), this::deleteFileSync);
    }

    public void deleteFileSync(@Nullable File file) {
        if (file != null && file.exists()) {
            if (!file.delete()) {
                Logger.w(TAG, "Failed to delete temporary file: " + file);
            }
        }
    }

    public static void deleteFileWithExecutor(
            @NonNull ExecutorService executorService,
            @Nullable File file,
            boolean isMainThread,
            @NonNull Consumer<File> syncFallbackDeleter
    ) {
        if (file == null) return;
        try {
            executorService.execute(() -> {
                try {
                    if (file.exists() && !file.delete()) {
                        Logger.w(TAG, "Failed to delete file asynchronously: " + file.getAbsolutePath());
                    }
                } catch (Exception e) {
                    Logger.e(TAG, "Exception deleting file asynchronously", e);
                }
            });
        } catch (RejectedExecutionException e) {
            Logger.w(TAG, "Failed to schedule async file deletion for " + file.getAbsolutePath() + ": " + e.getMessage());
            if (!isMainThread) {
                syncFallbackDeleter.accept(file);
            }
        }
    }

    static boolean isOnMainThread() {
        Looper mainLooper = Looper.getMainLooper();
        return mainLooper != null && Looper.myLooper() == mainLooper;
    }
}
