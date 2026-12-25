package il.co.bensavit.beep.data;

import android.app.Application;
import android.app.DownloadManager;
import android.content.Context;
import android.database.Cursor;
import android.net.Uri;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

import il.co.bensavit.beep.app.App;
import il.co.bensavit.beep.single.LocalWhisper;
import il.co.bensavit.beep.utils.DownloadManagerHelper;
import il.co.bensavit.beep.utils.DriveDownloadManagerHelper;
import il.co.bensavit.beep.utils.Logger;
import il.co.bensavit.beep.utils.ModelUtils;
import il.co.bensavit.beep.utils.StorageUtils;

/**
 * Single Source of Truth (SSOT) for Whisper AI model catalog metadata, remote download endpoints,
 * local file status, SHA-1 checksum verification, and download lifecycles.
 * All model existence checks, download progress tracking, and file verification MUST be routed
 * through this repository. UI components and ViewModels should query ModelRepository directly
 * rather than performing ad-hoc file inspection.
 *
 * <p><b>Architecture Metadata:</b></p>
 * <ul>
 *   <li><b>Threading Model:</b> Multiple Threads / Thread-Safe - Uses ExecutorService background thread pool and CountDownLatch thread synchronization</li>
 *   <li><b>Singleton / Scope:</b> Application-Scoped (Instantiated via `App.getInstance().getModelRepository()`)</li>
 *   <li><b>Architectural Role:</b> Data Layer / Model Storage & Download Repository (SSOT)</li>
 *   <li><b>Statefulness:</b> Stateful (Manages download statuses, URI mappings, and cancellation flags)</li>
 * </ul>
 */
public class ModelRepository {
    private static final String TAG = "ModelRepository";

    /**
     * Base URL for direct remote model hosting (e.g. Hugging Face, S3, R2, or custom web server).
     */
    public static final String MODEL_HOST_BASE_URL = "https://huggingface.co/ggerganov/whisper.cpp/resolve/main/";

    /**
     * Base URL for OCI (Oracle Cloud Infrastructure) object storage hosting.
     */
    public static final String OCI_BASE_URL = "https://axkx8ogwzsi4.objectstorage.il-jerusalem-1.oci.customer-oci.com/n/axkx8ogwzsi4/b/beep-app-storage/o/";

    public enum HostType {
        DIRECT_URL,
        GOOGLE_DRIVE,
        OCI
    }

    public static class ModelInfo {
        private final HostType hostType;
        private final String location; // Direct URL/relative path OR Google Drive file ID OR OCI relative path
        private final String sha1;

        public static ModelInfo direct(String relativePathOrUrl, String sha1) {
            return new ModelInfo(HostType.DIRECT_URL, relativePathOrUrl, sha1);
        }

        public static ModelInfo drive(String fileId, String sha1) {
            return new ModelInfo(HostType.GOOGLE_DRIVE, fileId, sha1);
        }

        public static ModelInfo oci(String relativePathOrUrl, String sha1) {
            return new ModelInfo(HostType.OCI, relativePathOrUrl, sha1);
        }

        public ModelInfo(HostType hostType, String location, String sha1) {
            this.hostType = hostType;
            this.location = location;
            this.sha1 = sha1;
        }

        public HostType getHostType() {
            return hostType;
        }

        public String getLocation() {
            return location;
        }

        public String getSha1() {
            return sha1;
        }

        public String getFullDownloadUrl() {
            if (hostType == HostType.OCI) {
                if (location != null && (location.startsWith("http://") || location.startsWith("https://"))) {
                    return location;
                }
                return OCI_BASE_URL + location;
            }
            if (hostType == HostType.DIRECT_URL) {
                if (location != null && (location.startsWith("http://") || location.startsWith("https://"))) {
                    return location;
                }
                return MODEL_HOST_BASE_URL + location;
            }
            return location;
        }
    }

    private static final Map<String, ModelInfo> REMOTE_MODEL_IDS;

    static {
        Map<String, ModelInfo> models = new LinkedHashMap<>();
        // OCI Storage hosts:
        models.put("ggml-tiny.bin", ModelInfo.oci("ggml-tiny.bin", "bd577a113a864445d4c299885e0cb97d4ba92b5f"));
        models.put("ggml-tiny.en.bin", ModelInfo.oci("ggml-tiny.en.bin", "c78c86eb1a8faa21b369bcd33207cc90d64ae9df"));
        models.put("ggml-base.bin", ModelInfo.oci("ggml-base.bin", "465707469ff3a37a2b9b8d8f89f2f99de7299dac"));
        models.put("ggml-small.bin", ModelInfo.oci("ggml-small.bin", "55356645c2b361a969dfd0ef2c5a50d530afd8d5"));
        models.put("ggml-large.bin", ModelInfo.oci("ggml-large-v3-turbo-q5_0.bin", "e050f7970618a659205450ad97eb95a18d69c9ee"));

        // Google Drive host support is also fully available:
        // models.put("ggml-medium.bin", ModelInfo.drive("1ejXxgcByOOivap4v6h-O9R47mbKHvgx4", "fd9727b6e1217c2f614f9b698455c4ffd82463b4"));
        REMOTE_MODEL_IDS = Collections.unmodifiableMap(models);
    }

    public static final String SUFFIX_CORRUPTED = "_CORRUPTED";

    public static List<String> getRemoteModelNames() {
        return new ArrayList<>(REMOTE_MODEL_IDS.keySet());
    }

    public static boolean isModelAvailable(String modelName) {
        return REMOTE_MODEL_IDS.get(modelName) != null;
    }

    public static String getExpectedSHA(String modelName) {
        ModelInfo info = REMOTE_MODEL_IDS.get(modelName);
        return info != null ? info.getSha1() : null;
    }

    public static boolean isCorrupted(Context context, String modelName) {
        File corruptedFile = new File(StorageUtils.getModelsDir(context), modelName + SUFFIX_CORRUPTED);
        return corruptedFile.exists();
    }

    public static boolean verifyModel(Context context, String modelName) {
        File modelFile = new File(StorageUtils.getModelsDir(context), modelName);
        return modelFile.exists() && modelFile.length() > 0 && !isCorrupted(context, modelName);
    }

    public static boolean performFullVerification(String modelName, File file) {
        String expectedSha = getExpectedSHA(modelName);
        if (expectedSha == null) return true; // No SHA to check against
        String actualSha = ModelUtils.getFileSha1(file);
        return expectedSha.equalsIgnoreCase(actualSha);
    }

    private final Application application;
    @Nullable
    private final SettingsManager settingsManager;
    private final ExecutorService executorService;
    private final AtomicBoolean downloadCancelled = new AtomicBoolean(false);
    private volatile long currentDownloadId = -1;

    public static class ResolvedDownloadInfo {
        public final String url;
        public final String cookies;

        public ResolvedDownloadInfo(String url, String cookies) {
            this.url = url;
            this.cookies = cookies;
        }
    }

    private final Object pendingResolutionLock = new Object();
    private volatile ResolvedDownloadInfo pendingResolvedInfo = null;
    private volatile java.util.concurrent.CountDownLatch pendingLatch = null;

    public interface ModelLoadCallback {
        void onProgress(int progress);

        void onDownloadStarted(String modelName);

        default void onHtmlConfirmationRequired(String modelName, String driveUrl) {}

        void onDownloadFinished();

        void onError(String modelName, boolean isDownloadError, boolean alreadyExists);

        void onSuccess(String modelName);

        default void onComplete(boolean success) {
            onComplete();
        }

        void onComplete();
    }

    public ModelRepository(Application application) {
        this(application, null);
    }

    public ModelRepository(Application application, @Nullable SettingsManager settingsManager) {
        this(application, settingsManager, Executors.newSingleThreadExecutor());
    }

    public ModelRepository(Application application, @Nullable SettingsManager settingsManager, @NonNull ExecutorService executorService) {
        this.application = application;
        this.settingsManager = settingsManager;
        this.executorService = executorService;
    }

    public void onDriveUrlResolved(String modelName, String directUrl, String cookies) {
        synchronized (pendingResolutionLock) {
            pendingResolvedInfo = new ResolvedDownloadInfo(directUrl, cookies);
            if (pendingLatch != null) {
                pendingLatch.countDown();
            }
        }
    }

    public static String resolveFileNameFromUri(Context context, Uri uri) {
        String fileName = null;
        if (uri != null && "content".equals(uri.getScheme())) {
            try (Cursor cursor = context.getContentResolver().query(uri, null, null, null, null)) {
                if (cursor != null && cursor.moveToFirst()) {
                    int nameIndex = cursor.getColumnIndex(android.provider.OpenableColumns.DISPLAY_NAME);
                    if (nameIndex != -1) {
                        fileName = cursor.getString(nameIndex);
                    }
                }
            } catch (Throwable t) {
                Logger.w(TAG, "Failed to resolve display name from ContentResolver for URI: " + uri + " - " + t.getMessage());
            }
        }
        if ((fileName == null || fileName.trim().isEmpty()) && uri != null) {
            fileName = uri.getLastPathSegment();
        }
        if (fileName == null || fileName.trim().isEmpty()) {
            fileName = "imported_model.bin";
        }
        try {
            @SuppressWarnings("JdkObsolete") // URLDecoder.decode(String, Charset) requires API 33+.
            String decoded = java.net.URLDecoder.decode(fileName, java.nio.charset.StandardCharsets.UTF_8.name());
            fileName = decoded;
        } catch (Throwable ignored) {
            // Keep raw filename if URL decoding fails on malformed percent-escapes.
        }
        if (fileName.contains("/")) {
            fileName = fileName.substring(fileName.lastIndexOf('/') + 1);
        }
        if (fileName.contains("\\")) {
            fileName = fileName.substring(fileName.lastIndexOf('\\') + 1);
        }
        fileName = fileName.replaceAll("[\\\\/:*?\"<>|]", "_");
        if (!fileName.toLowerCase(Locale.ROOT).endsWith(".bin")) {
            fileName = fileName + ".bin";
        }
        return fileName;
    }

    public void importModelFromUri(@NonNull Uri uri, ModelLoadCallback callback) {
        importModelFromUri(uri, null, true, callback);
    }

    public void importModelFromUri(@NonNull Uri uri, boolean initializeNativeContext, ModelLoadCallback callback) {
        importModelFromUri(uri, null, initializeNativeContext, callback);
    }

    public void importModelFromUri(
            @NonNull Uri uri,
            @Nullable String customTargetFileName,
            boolean initializeNativeContext,
            ModelLoadCallback callback
    ) {
        executorService.execute(() -> {
            boolean importSuccess = false;
            String modelName = (customTargetFileName != null && !customTargetFileName.trim().isEmpty())
                    ? customTargetFileName.trim()
                    : resolveFileNameFromUri(application, uri);

            if (!modelName.toLowerCase(Locale.ROOT).endsWith(".bin")) {
                modelName = modelName + ".bin";
            }

            File modelsDir = StorageUtils.getModelsDir(application);
            if (!modelsDir.exists() && !modelsDir.mkdirs()) {
                Logger.w(TAG, "Failed to create models directory: " + modelsDir.getAbsolutePath());
            }

            File dstFile = new File(modelsDir, modelName);
            File corruptedFile = new File(modelsDir, modelName + SUFFIX_CORRUPTED);

            if (corruptedFile.exists()) {
                corruptedFile.delete();
            }

            downloadCancelled.set(false);
            if (callback != null) {
                callback.onDownloadStarted(modelName);
                callback.onProgress(0);
            }

            long totalBytes = -1;
            try (android.content.res.AssetFileDescriptor afd = application.getContentResolver().openAssetFileDescriptor(uri, "r")) {
                if (afd != null) {
                    totalBytes = afd.getLength();
                }
            } catch (Throwable ignored) {
                // Content provider may not expose file length; progress will stay indeterminate.
            }

            try (java.io.InputStream in = application.getContentResolver().openInputStream(uri);
                 java.io.OutputStream out = new java.io.FileOutputStream(dstFile)) {
                if (in == null) {
                    throw new IOException("Failed to open input stream for URI: " + uri);
                }
                byte[] buf = new byte[65536];
                int len;
                long bytesReadSoFar = 0;
                while ((len = in.read(buf)) > 0) {
                    if (downloadCancelled.get()) {
                        throw new IOException("Import cancelled by user");
                    }
                    out.write(buf, 0, len);
                    bytesReadSoFar += len;
                    if (totalBytes > 0 && callback != null) {
                        int progress = (int) (bytesReadSoFar * 100L / totalBytes);
                        callback.onProgress(Math.min(progress, 100));
                    }
                }
                out.flush();
            } catch (Throwable t) {
                Logger.e(TAG, "Error streaming local model file from URI: " + uri, t);
                if (dstFile.exists()) {
                    dstFile.delete();
                }
                if (callback != null) {
                    callback.onDownloadFinished();
                    callback.onError(modelName, true, false);
                    callback.onComplete(false);
                }
                return;
            }

            if (callback != null) {
                callback.onDownloadFinished();
            }

            if (!dstFile.exists() || dstFile.length() == 0) {
                Logger.e(TAG, "Imported file is empty or does not exist: " + dstFile.getAbsolutePath());
                if (dstFile.exists()) {
                    dstFile.delete();
                }
                if (callback != null) {
                    callback.onError(modelName, true, false);
                    callback.onComplete(false);
                }
                return;
            }

            String expectedSha = getExpectedSHA(modelName);
            if (expectedSha != null) {
                String actualSha = ModelUtils.getFileSha1(dstFile);
                if (!expectedSha.equalsIgnoreCase(actualSha)) {
                    Logger.e(TAG, "SHA-1 verification failed for imported model " + modelName + ". Expected: " + expectedSha + ", Actual: " + actualSha);
                    if (dstFile.renameTo(corruptedFile)) {
                        Logger.i(TAG, "Renamed corrupted imported model to: " + corruptedFile.getName());
                    } else {
                        dstFile.delete();
                    }
                    if (callback != null) {
                        callback.onError(modelName, true, false);
                        callback.onComplete(false);
                    }
                    return;
                }
            }

            String selectedModel = StorageUtils.MODELS_DIR + "/" + modelName;
            if (initializeNativeContext) {
                try {
                    Logger.i(TAG, "Initializing native Whisper context for imported model: " + modelName);
                    LocalWhisper.INSTANCE.setModelPath(selectedModel);
                    LocalWhisper.INSTANCE.init(application);
                    Logger.i(TAG, "Imported local model loaded successfully: " + modelName);
                    updateBareState();
                    importSuccess = true;
                    if (callback != null) callback.onSuccess(modelName);
                } catch (Throwable e) {
                    Logger.e(TAG, "Error initializing native Whisper context for imported model: " + modelName, e);
                    if (!performFullVerification(modelName, dstFile) || dstFile.length() == 0) {
                        if (dstFile.exists()) {
                            dstFile.delete();
                        }
                    }
                    if (settingsManager != null && modelName.equals(settingsManager.getModelName())) {
                        settingsManager.setModelName("");
                    }
                    updateBareState();
                    if (callback != null) callback.onError(modelName, false, false);
                }
            } else {
                Logger.i(TAG, "Verified imported local model on disk (deferred native JNI init): " + modelName);
                updateBareState();
                importSuccess = true;
                if (callback != null) callback.onSuccess(modelName);
            }

            if (callback != null) callback.onComplete(importSuccess);
        });
    }

    public void loadLocalModel(String modelName, ModelLoadCallback callback) {
        loadLocalModel(modelName, true, callback);
    }

    public void loadLocalModel(String modelName, boolean initializeNativeContext, ModelLoadCallback callback) {
        executorService.execute(() -> {
            boolean loadSuccess = false;
            String selectedModel = StorageUtils.MODELS_DIR + "/" + modelName;
            ModelInfo modelInfo = REMOTE_MODEL_IDS.get(modelName);

            if (modelInfo != null) {
                File modelFile = new File(StorageUtils.getModelsDir(application), modelName);
                File corruptedFile = new File(StorageUtils.getModelsDir(application), modelName + SUFFIX_CORRUPTED);

                // If file exists, verify it's not empty and check SHA
                boolean existsAndValid = verifyModel(application, modelName);

                if (existsAndValid) {
                    Logger.i(TAG, "Model already exists and is valid: " + modelName);
                } else {
                    if (modelFile.exists()) {
                        Logger.w(TAG, "Found invalid or empty model file, deleting and re-downloading: " + modelName);
                        modelFile.delete();
                    }
                    if (corruptedFile.exists()) {
                        Logger.w(TAG, "Found corrupted model file, deleting and re-downloading: " + modelName);
                        corruptedFile.delete();
                    }

                    downloadCancelled.set(false);
                    if (callback != null) {
                        callback.onDownloadStarted(modelName);
                        callback.onProgress(0);
                    }

                    long downloadId = -1;

                    if (modelInfo.getHostType() == HostType.GOOGLE_DRIVE) {
                        String fileId = modelInfo.getLocation();
                        DriveDownloadManagerHelper.ResolvedUrlInfo resolvedInfo = DriveDownloadManagerHelper.resolveDirectUrl(fileId);

                        if (resolvedInfo.requiresHtmlConfirmation) {
                            if (callback != null) {
                                callback.onHtmlConfirmationRequired(modelName, resolvedInfo.url);
                            }
                            CountDownLatch latch;
                            synchronized (pendingResolutionLock) {
                                pendingResolvedInfo = null;
                                latch = new CountDownLatch(1);
                                pendingLatch = latch;
                            }
                            boolean timedOut = false;
                            try {
                                if (!latch.await(30, TimeUnit.SECONDS)) {
                                    timedOut = true;
                                }
                            } catch (InterruptedException e) {
                                Thread.currentThread().interrupt();
                                if (callback != null) {
                                    callback.onDownloadFinished();
                                    callback.onComplete(false);
                                }
                                return;
                            }
                            ResolvedDownloadInfo resolved;
                            synchronized (pendingResolutionLock) {
                                resolved = pendingResolvedInfo;
                                pendingLatch = null;
                            }
                            if (timedOut || downloadCancelled.get() || resolved == null) {
                                if (callback != null) {
                                    callback.onDownloadFinished();
                                    if (!downloadCancelled.get()) {
                                        callback.onError(modelName, true, false);
                                    }
                                    callback.onComplete(false);
                                }
                                return;
                            }
                            downloadId = DriveDownloadManagerHelper.enqueueDirectDownload(application, resolved.url, resolved.cookies, modelName);
                        } else {
                            downloadId = DriveDownloadManagerHelper.enqueueDirectDownload(application, resolvedInfo.url, resolvedInfo.cookies, modelName);
                        }
                    } else {
                        String downloadUrl = modelInfo.getFullDownloadUrl();
                        downloadId = DownloadManagerHelper.enqueueDownload(application, downloadUrl, modelName);
                    }

                    currentDownloadId = downloadId;

                    if (downloadCancelled.get()) {
                        cancelDownload();
                        if (callback != null) {
                            callback.onDownloadFinished();
                            callback.onComplete(false);
                        }
                        return;
                    }

                    if (!waitForDownloadManager(downloadId, modelName, modelFile, callback)) {
                        if (callback != null) {
                            callback.onDownloadFinished();
                            if (!downloadCancelled.get()) {
                                callback.onError(modelName, true, false);
                            }
                            callback.onComplete(false);
                        }
                        currentDownloadId = -1;
                        return;
                    }
                    currentDownloadId = -1;
                    if (callback != null) callback.onDownloadFinished();
                }
            }

            if (initializeNativeContext) {
                try {
                    Logger.i(TAG, "Loading local model: " + modelName);
                    LocalWhisper.INSTANCE.setModelPath(selectedModel);
                    LocalWhisper.INSTANCE.init(application);
                    Logger.i(TAG, "Local model loaded successfully: " + modelName);
                    updateBareState();
                    loadSuccess = true;
                    if (callback != null) callback.onSuccess(modelName);
                } catch (Throwable e) {
                    Logger.e(TAG, "Error initializing native Whisper context for model: " + modelName, e);
                    File modelFile = new File(StorageUtils.getModelsDir(application), modelName);
                    // Only delete modelFile if it fails SHA verification or is empty! Do NOT delete a valid, SHA-verified file.
                    if (modelFile.exists() && (!performFullVerification(modelName, modelFile) || modelFile.length() == 0)) {
                        Logger.w(TAG, "Deleting invalid/corrupted model file after init failure: " + modelFile.getAbsolutePath());
                        if (!modelFile.delete()) {
                            Logger.w(TAG, "Failed to delete corrupted model file: " + modelFile.getAbsolutePath());
                        }
                    } else if (modelFile.exists()) {
                        Logger.w(TAG, "Native initialization failed, but model file is intact and verified on disk: " + modelFile.getAbsolutePath() + " (size: " + modelFile.length() + " bytes)");
                    }
                    if (settingsManager != null && modelName.equals(settingsManager.getModelName())) {
                        settingsManager.setModelName("");
                    }
                    updateBareState();
                    if (callback != null) callback.onError(modelName, false, false);
                }
            } else if (verifyModel(application, modelName)) {
                Logger.i(TAG, "Verified local model on disk (deferred native JNI init): " + modelName);
                updateBareState();
                loadSuccess = true;
                if (callback != null) callback.onSuccess(modelName);
            } else {
                Logger.e(TAG, "Model file missing or invalid after deferred verification: " + modelName);
                updateBareState();
                if (callback != null) callback.onError(modelName, false, false);
            }

            if (callback != null) callback.onComplete(loadSuccess);
        });
    }

    public void cancelDownload() {
        downloadCancelled.set(true);
        synchronized (pendingResolutionLock) {
            if (pendingLatch != null) {
                pendingLatch.countDown();
            }
        }
        if (currentDownloadId != -1) {
            DownloadManager manager = (DownloadManager) application.getSystemService(Context.DOWNLOAD_SERVICE);
            manager.remove(currentDownloadId);
            currentDownloadId = -1;
        }
    }

    public void deleteDownloadedModel(String modelName) {
        File modelFile = new File(StorageUtils.getModelsDir(application), modelName);
        if (modelFile.exists()) {
            if (!modelFile.delete()) {
                Logger.w(TAG, "Failed to delete model file: " + modelFile.getAbsolutePath());
            }
        }
        File corruptedFile = new File(StorageUtils.getModelsDir(application), modelName + SUFFIX_CORRUPTED);
        if (corruptedFile.exists()) {
            if (!corruptedFile.delete()) {
                Logger.w(TAG, "Failed to delete corrupted model file: " + corruptedFile.getAbsolutePath());
            }
        }
        updateBareState();
    }

    public void clearDownloadedModels() {
        cancelDownload();
        executorService.execute(() -> {
            File modelsDir = StorageUtils.getModelsDir(application);
            if (modelsDir.exists() && modelsDir.isDirectory()) {
                File[] files = modelsDir.listFiles();
                if (files != null) {
                    for (File file : files) {
                        if (file.isFile()) {
                            if (!file.delete()) {
                                Logger.w(TAG, "Failed to delete model file: " + file.getAbsolutePath());
                            }
                        }
                    }
                }
            }
            updateBareState();
        });
    }

    private void updateBareState() {
        if (settingsManager != null) {
            settingsManager.updateBareState();
        } else if (application instanceof App app) {
            app.getSettingsManager().updateBareState();
        }
    }

    private boolean waitForDownloadManager(long downloadId, String modelName, File dstFile, ModelLoadCallback callback) {
        if (downloadId == -1) {
            Logger.e(TAG, "Cannot wait for download of " + modelName + ": DownloadManager enqueue failed (downloadId = -1)");
            return false;
        }
        DownloadManager manager = (DownloadManager) application.getSystemService(Context.DOWNLOAD_SERVICE);
        if (manager == null) {
            Logger.e(TAG, "Cannot wait for download of " + modelName + ": DownloadManager service is null");
            return false;
        }
        while (!downloadCancelled.get()) {
            DownloadManager.Query query = new DownloadManager.Query();
            query.setFilterById(downloadId);
            try (Cursor cursor = manager.query(query)) {
                if (cursor != null && cursor.moveToFirst()) {
                    int statusColumn = cursor.getColumnIndex(DownloadManager.COLUMN_STATUS);
                    if (statusColumn != -1) {
                        int status = cursor.getInt(statusColumn);

                        if (status == DownloadManager.STATUS_SUCCESSFUL) {
                            int uriIdx = cursor.getColumnIndex(DownloadManager.COLUMN_LOCAL_URI);
                            if (uriIdx != -1) {
                                String uriString = cursor.getString(uriIdx);
                                if (uriString != null) {
                                    Uri uri = Uri.parse(uriString);
                                    File parentDir = dstFile.getParentFile();
                                    if (parentDir != null && !parentDir.exists()) {
                                        if (!parentDir.mkdirs()) {
                                            Logger.w(TAG, "Failed to create directory: " + parentDir.getAbsolutePath());
                                        }
                                    }
                                    try (InputStream in = application.getContentResolver().openInputStream(uri);
                                         OutputStream out = new FileOutputStream(dstFile)) {
                                        if (in == null) {
                                            throw new IOException("Failed to open input stream for URI: " + uriString);
                                        }
                                        byte[] buf = new byte[8192];
                                        int len;
                                        while ((len = in.read(buf)) > 0) {
                                            if (downloadCancelled.get()) {
                                                throw new IOException("Download cancelled by user");
                                            }
                                            out.write(buf, 0, len);
                                        }
                                    } catch (IOException e) {
                                        Logger.e(TAG, "Failed to copy downloaded file from " + uriString + " to " + dstFile.getAbsolutePath(), e);
                                        if (dstFile.exists() && !dstFile.delete()) {
                                            Logger.w(TAG, "Failed to delete partial downloaded model file: " + dstFile.getAbsolutePath());
                                        }
                                        safeRemoveDownload(manager, downloadId);
                                        return false;
                                    }

                                    Logger.i(TAG, "Successfully copied downloaded model to: " + dstFile.getAbsolutePath() + " (size: " + dstFile.length() + " bytes)");
                                    // Verify SHA once upon downloading
                                    String expectedSha = getExpectedSHA(modelName);
                                    String actualSha = ModelUtils.getFileSha1(dstFile);
                                    if (expectedSha != null && !expectedSha.equalsIgnoreCase(actualSha)) {
                                        Logger.e(TAG, "SHA-1 verification failed for model " + modelName + ". Expected: " + expectedSha + ", Actual: " + actualSha);
                                        File corruptedFile = new File(dstFile.getParent(), dstFile.getName() + SUFFIX_CORRUPTED);
                                        if (dstFile.renameTo(corruptedFile)) {
                                            Logger.i(TAG, "Renamed corrupted file to: " + corruptedFile.getName());
                                        }
                                        safeRemoveDownload(manager, downloadId);
                                        return false;
                                    }
                                    safeRemoveDownload(manager, downloadId);
                                    return true;
                                } else {
                                    Logger.e(TAG, "DownloadManager status SUCCESSFUL for " + modelName + ", but COLUMN_LOCAL_URI string was null");
                                }
                            } else {
                                Logger.e(TAG, "DownloadManager status SUCCESSFUL for " + modelName + ", but COLUMN_LOCAL_URI index was -1");
                            }
                            safeRemoveDownload(manager, downloadId);
                            return false;
                        } else if (status == DownloadManager.STATUS_FAILED) {
                            int reasonIdx = cursor.getColumnIndex(DownloadManager.COLUMN_REASON);
                            int reasonCode = (reasonIdx != -1) ? cursor.getInt(reasonIdx) : -1;
                            Logger.e(TAG, "DownloadManager failed for model " + modelName + " (downloadId: " + downloadId + ", reason code: " + reasonCode + ")");
                            safeRemoveDownload(manager, downloadId);
                            return false;
                        } else {
                            int downloadedIdx = cursor.getColumnIndex(DownloadManager.COLUMN_BYTES_DOWNLOADED_SO_FAR);
                            int totalIdx = cursor.getColumnIndex(DownloadManager.COLUMN_TOTAL_SIZE_BYTES);
                            if (downloadedIdx != -1 && totalIdx != -1) {
                                int bytesDownloaded = cursor.getInt(downloadedIdx);
                                int bytesTotal = cursor.getInt(totalIdx);
                                if (bytesTotal > 0) {
                                    int progress = (int) (bytesDownloaded * 100L / bytesTotal);
                                    if (callback != null) callback.onProgress(progress);
                                }
                            }
                        }
                    }
                } else {
                    Logger.e(TAG, "DownloadManager query returned empty cursor for downloadId: " + downloadId);
                    return false;
                }
            } catch (Throwable t) {
                Logger.e(TAG, "Error querying DownloadManager for downloadId: " + downloadId, t);
                return false;
            }
            try {
                Thread.sleep(500);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                Logger.w(TAG, "Download poll thread interrupted for model: " + modelName);
                return false;
            }
        }
        Logger.i(TAG, "Download wait cancelled for model: " + modelName);
        return false;
    }

    private static void safeRemoveDownload(@NonNull DownloadManager manager, long downloadId) {
        try {
            manager.remove(downloadId);
        } catch (Throwable ignored) {
            // Best-effort cleanup of completed/failed DownloadManager entry.
        }
    }
}
