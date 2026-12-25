package il.co.bensavit.beep.audio;

import android.content.Context;
import android.media.MediaCodec;
import android.net.Uri;
import android.os.Process;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.io.File;
import java.io.IOException;
import java.util.Locale;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.RejectedExecutionException;
import java.util.function.Consumer;
import java.util.function.Predicate;
import java.util.function.Supplier;

import il.co.bensavit.beep.data.SharedHistoryStorage;
import il.co.bensavit.beep.utils.AssetUtils;
import il.co.bensavit.beep.utils.AudioConverter;
import il.co.bensavit.beep.utils.FileUtils;
import il.co.bensavit.beep.utils.Logger;
import il.co.bensavit.beep.utils.WavHeaderValidator;

/**
 * Handles importing shared media URIs into the shared history directory, converting
 * non-WAV media to WAV via {@link AudioConverter}, classifying {@link MediaCodec} failures,
 * and managing temporary file cleanup and rollback semantics.
 *
 * <p><b>Architecture Metadata:</b></p>
 * <ul>
 *   <li><b>Threading Model:</b> Background Executor - Copies streams and converts audio off the main thread</li>
 *   <li><b>Singleton / Scope:</b> ViewModel-Scoped helper (Owned by {@code MainViewModel})</li>
 *   <li><b>Architectural Role:</b> Audio Pipeline / Shared Media Ingestion &amp; Conversion</li>
 *   <li><b>Statefulness:</b> Stateless (Delegates storage and execution to injected collaborators)</li>
 * </ul>
 */
public class SharedMediaImporter {

    private static final String TAG = "SharedMediaImporter";

    public enum ImportStage {
        COPYING,
        CONVERTING
    }

    public enum ImportError {
        STREAM_READ_FAILED,
        MEDIACODEC_FAILED,
        CONVERSION_FAILED,
        REJECTED
    }

    public interface ImportCallback {
        void onImportStarting();

        void onImportRollback();

        void onStageChanged(@NonNull ImportStage stage);

        void onPrepared(@NonNull File preparedFile, boolean autoTranscribe);

        void onFailed(@NonNull ImportError error, @Nullable Throwable cause);

        void onPreparationFinished();

        void onWorkerFinished();
    }

    private final Context appContext;
    private final SharedHistoryStorage sharedHistoryStorage;
    private final ExecutorService executorService;
    private final Predicate<File> isFileBeingTranscribed;
    private final Set<String> inFlightPaths = ConcurrentHashMap.newKeySet();

    public SharedMediaImporter(
            @NonNull Context context,
            @NonNull SharedHistoryStorage sharedHistoryStorage,
            @NonNull ExecutorService executorService,
            @NonNull Predicate<File> isFileBeingTranscribed
    ) {
        this.appContext = context.getApplicationContext();
        this.sharedHistoryStorage = sharedHistoryStorage;
        this.executorService = executorService;
        this.isFileBeingTranscribed = isFileBeingTranscribed;
    }

    @Nullable
    private static String normalizeFilePath(@Nullable File file) {
        if (file == null) {
            return null;
        }
        try {
            return file.getCanonicalPath();
        } catch (IOException e) {
            return file.getAbsolutePath();
        }
    }

    public boolean isFileInFlight(@Nullable File file) {
        String normalized = normalizeFilePath(file);
        return normalized != null && inFlightPaths.contains(normalized);
    }

    public void markFileInFlight(@Nullable File file) {
        String normalized = normalizeFilePath(file);
        if (normalized != null) {
            inFlightPaths.add(normalized);
        }
    }

    public void clearFileInFlight(@Nullable File file) {
        String normalized = normalizeFilePath(file);
        if (normalized != null) {
            inFlightPaths.remove(normalized);
        }
    }

    public void importUri(
            @NonNull Uri uri,
            @Nullable String originalFileName,
            boolean autoTranscribe,
            @Nullable File tempSourceToDeleteAfterCopy,
            @NonNull ImportCallback callback
    ) {
        File initialFile = FileUtils.getFileFromUri(uri);
        boolean isTempSource = initialFile != null
                && tempSourceToDeleteAfterCopy != null
                && Objects.equals(normalizeFilePath(initialFile), normalizeFilePath(tempSourceToDeleteAfterCopy));
        File trackedSourceFile = isTempSource ? null : initialFile;
        markFileInFlight(trackedSourceFile);
        submitPreparation(
                executorService,
                callback::onImportStarting,
                () -> runImportWorker(uri, originalFileName, autoTranscribe, tempSourceToDeleteAfterCopy, trackedSourceFile, callback),
                tempSourceToDeleteAfterCopy,
                this::cleanupFileIfNotTranscribing,
                () -> {
                    clearFileInFlight(trackedSourceFile);
                    callback.onImportRollback();
                },
                e -> callback.onFailed(ImportError.REJECTED, e)
        );
    }

    private void runImportWorker(
            @NonNull Uri uri,
            @Nullable String originalFileName,
            boolean autoTranscribe,
            @Nullable File tempSourceToDeleteAfterCopy,
            @Nullable File trackedSourceFile,
            @NonNull ImportCallback callback
    ) {
        int originalPriority = Process.THREAD_PRIORITY_DEFAULT;
        try {
            originalPriority = Process.getThreadPriority(Process.myTid());
            Process.setThreadPriority(Process.THREAD_PRIORITY_DEFAULT);
        } catch (Throwable t) {
            Logger.w(TAG, "Failed to set thread priority for media handling: " + t.getMessage());
        }
        boolean completionHandledByCallback = false;
        try {
            completionHandledByCallback = processSharedUri(
                    uri,
                    originalFileName,
                    autoTranscribe,
                    tempSourceToDeleteAfterCopy,
                    trackedSourceFile,
                    callback
            );
        } catch (Throwable t) {
            Logger.e(TAG, "Uncaught error during shared media worker execution", t);
            callback.onFailed(ImportError.STREAM_READ_FAILED, t);
        } finally {
            if (!completionHandledByCallback) {
                clearFileInFlight(trackedSourceFile);
                callback.onPreparationFinished(); // Only run on failure/unhandled path
            }
            callback.onWorkerFinished(); // ✅ Always run when worker finishes (success or failure)
            try {
                Process.setThreadPriority(originalPriority);
            } catch (Throwable ignored) {
                // Best-effort thread priority restoration on worker exit.
            }
        }
    }

    private boolean processSharedUri(
            @NonNull Uri uri,
            @Nullable String originalFileName,
            boolean autoTranscribe,
            @Nullable File tempSourceToDeleteAfterCopy,
            @Nullable File trackedSourceFile,
            @NonNull ImportCallback callback
    ) {
        callback.onStageChanged(ImportStage.COPYING);
        File existingFileInSharedDir = FileUtils.resolveFileFromUriIfInDirectory(
                uri,
                sharedHistoryStorage.getSharedDir()
        );
        boolean wasAlreadyInDestination = existingFileInSharedDir != null;

        File sourceFile = copySharedSourceAndCleanupTempFile(
                () -> wasAlreadyInDestination ? existingFileInSharedDir : copyUriToSharedDir(uri, originalFileName),
                tempSourceToDeleteAfterCopy,
                this::cleanupFileIfNotTranscribing
        );
        if (sourceFile == null) {
            Logger.e(TAG, "importUri: copy failed for uri=" + uri);
            callback.onFailed(ImportError.STREAM_READ_FAILED, null);
            return false;
        }
        if (!wasAlreadyInDestination) {
            markFileInFlight(sourceFile);
        }

        File finalFile;
        try {
            if (FileUtils.isAudioVideoFile(sourceFile.getName()) && !WavHeaderValidator.is16kHzMonoWav(sourceFile)) {
                callback.onStageChanged(ImportStage.CONVERTING);
            }
            finalFile = prepareAudioFile(sourceFile, wasAlreadyInDestination);
        } catch (Exception e) {
            Logger.e(TAG, "importUri: processing failed", e);
            ImportError error = isMediaCodecError(e)
                    ? ImportError.MEDIACODEC_FAILED
                    : ImportError.CONVERSION_FAILED;
            callback.onFailed(error, e);
            if (!wasAlreadyInDestination) {
                clearFileInFlight(sourceFile);
                cleanupCopiedFileOnProcessingFailure(
                        sourceFile,
                        tempSourceToDeleteAfterCopy,
                        sharedHistoryStorage::deleteFileSync
                );
            }
            return false;
        }

        markFileInFlight(finalFile);
        if (!Objects.equals(normalizeFilePath(sourceFile), normalizeFilePath(finalFile))
                && !Objects.equals(normalizeFilePath(sourceFile), normalizeFilePath(trackedSourceFile))) {
            clearFileInFlight(sourceFile);
        }

        try {
            callback.onPrepared(finalFile, autoTranscribe);
        } catch (Throwable t) {
            clearFileInFlight(trackedSourceFile);
            clearFileInFlight(finalFile);
            Logger.e(TAG, "Uncaught error in onPrepared callback", t);
        }
        return true;
    }

    private void cleanupFileIfNotTranscribing(@Nullable File file) {
        if (file == null || isFileBeingTranscribed.test(file)) {
            return;
        }
        sharedHistoryStorage.deleteFileSync(file);
    }

    @Nullable
    File copyUriToSharedDir(@NonNull Uri uri, @Nullable String originalFileName) {
        String baseName = (originalFileName != null) ? originalFileName : "shared_file";
        String fileName = System.currentTimeMillis() + "_" + UUID.randomUUID().toString().substring(0, 8) + "_" + baseName;
        File rawFile = new File(sharedHistoryStorage.getSharedDir(), fileName);
        return AssetUtils.copyUriToFile(appContext, uri, rawFile);
    }

    @NonNull
    File prepareAudioFile(@NonNull File sourceFile, boolean wasAlreadyInDestination) throws IOException {
        if (FileUtils.isImageFile(sourceFile.getName()) || FileUtils.isTextFile(sourceFile.getName()) || WavHeaderValidator.is16kHzMonoWav(sourceFile)) {
            return sourceFile;
        }
        return convertToWavAndCleanUp(sourceFile, wasAlreadyInDestination);
    }

    @NonNull
    File convertToWavAndCleanUp(@NonNull File sourceFile, boolean preserveSource) throws IOException {
        File wavFile = createWavTargetFile(sharedHistoryStorage.getSharedDir(), sourceFile);
        markFileInFlight(wavFile);
        try {
            File convertedFile = AudioConverter.convertToWav(sourceFile, wavFile);
            markFileInFlight(convertedFile);
            if (!preserveSource && !Objects.equals(convertedFile, sourceFile)) {
                clearFileInFlight(sourceFile);
                sharedHistoryStorage.deleteFileSync(sourceFile);
            }
            if (!Objects.equals(normalizeFilePath(convertedFile), normalizeFilePath(wavFile))) {
                clearFileInFlight(wavFile);
            }
            return convertedFile;
        } catch (Exception e) {
            clearFileInFlight(wavFile);
            sharedHistoryStorage.deleteFileSync(wavFile);
            throw e;
        }
    }

    public static void submitPreparation(
            @NonNull ExecutorService executor,
            @NonNull Runnable onImportStarting,
            @NonNull Runnable backgroundTask,
            @Nullable File tempSourceToDeleteAfterCopy,
            @NonNull Consumer<File> directTempFileDeleter,
            @NonNull Runnable onRollbackStateAndProgress,
            @NonNull Consumer<RejectedExecutionException> onRejected
    ) {
        onImportStarting.run();
        try {
            executor.execute(backgroundTask);
        } catch (RejectedExecutionException e) {
            Logger.e(TAG, "Executor rejected shared URI preparation", e);
            if (tempSourceToDeleteAfterCopy != null) {
                directTempFileDeleter.accept(tempSourceToDeleteAfterCopy);
            }
            onRollbackStateAndProgress.run();
            onRejected.accept(e);
        } catch (Throwable t) {
            if (tempSourceToDeleteAfterCopy != null) {
                directTempFileDeleter.accept(tempSourceToDeleteAfterCopy);
            }
            onRollbackStateAndProgress.run();
            throw t;
        }
    }

    @Nullable
    public static File copySharedSourceAndCleanupTempFile(
            @NonNull Supplier<File> copyOperation,
            @Nullable File tempSourceToDeleteAfterCopy,
            @NonNull Consumer<File> tempFileDeleter
    ) {
        try {
            return copyOperation.get();
        } finally {
            if (tempSourceToDeleteAfterCopy != null) {
                tempFileDeleter.accept(tempSourceToDeleteAfterCopy);
            }
        }
    }

    public static void cleanupCopiedFileOnProcessingFailure(
            @Nullable File copiedFile,
            @Nullable File tempSourceToDeleteAfterCopy,
            @NonNull Consumer<File> fileDeleter
    ) {
        if (copiedFile != null && tempSourceToDeleteAfterCopy == null) {
            fileDeleter.accept(copiedFile);
        }
    }

    public static boolean isMediaCodecError(@Nullable Throwable throwable) {
        Throwable current = throwable;
        while (current != null) {
            if (current instanceof MediaCodec.CodecException) {
                return true;
            }
            String message = current.getMessage();
            if (message != null && message.contains("MediaCodec")) {
                return true;
            }
            current = current.getCause();
        }
        return false;
    }

    public static boolean isWavFile(@NonNull File file) {
        return file.getName().toLowerCase(Locale.ROOT).endsWith(".wav");
    }

    @NonNull
    public static File createWavTargetFile(@NonNull File sharedDir, @NonNull File sourceFile) {
        String baseName = sourceFile.getName();
        int dotIndex = baseName.lastIndexOf('.');
        String cleanBase = (dotIndex != -1 ? baseName.substring(0, dotIndex) : baseName);
        String wavName = System.currentTimeMillis() + "_" + UUID.randomUUID().toString().substring(0, 8) + "_" + cleanBase + ".wav";
        return new File(sharedDir, wavName);
    }
}
