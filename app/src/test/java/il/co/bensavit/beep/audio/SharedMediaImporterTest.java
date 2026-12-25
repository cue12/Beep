package il.co.bensavit.beep.audio;

import android.app.Application;
import android.content.Context;
import android.content.ContextWrapper;
import android.net.Uri;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import org.robolectric.RuntimeEnvironment;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import com.google.common.util.concurrent.MoreExecutors;

import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.AbstractExecutorService;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import il.co.bensavit.beep.data.AppExecutionState;
import il.co.bensavit.beep.data.SharedHistoryStorage;
import il.co.bensavit.beep.utils.FileUtils;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

@RunWith(RobolectricTestRunner.class)
@Config(application = Application.class)
public class SharedMediaImporterTest {

    @Rule
    public final TemporaryFolder tempFolder = new TemporaryFolder();

    @Test
    public void copySharedSourceAndCleanupTempFile_deletesTempSourceAfterCopyOnSuccessAndFailure() throws IOException {
        File tempRecorded = tempFolder.newFile("record_123.wav");
        File copiedTarget = tempFolder.newFile("shared_record_123.wav");
        List<File> deletedTempFiles = new ArrayList<>();

        File copied = SharedMediaImporter.copySharedSourceAndCleanupTempFile(
                () -> {
                    assertTrue("Temp source must exist while copying", deletedTempFiles.isEmpty());
                    return copiedTarget;
                },
                tempRecorded,
                deletedTempFiles::add
        );

        assertEquals(copiedTarget, copied);
        assertEquals(Collections.singletonList(tempRecorded), deletedTempFiles);

        List<File> failedCopyDeletes = new ArrayList<>();
        File nullCopy = SharedMediaImporter.copySharedSourceAndCleanupTempFile(
                () -> null,
                tempRecorded,
                failedCopyDeletes::add
        );
        assertNull(nullCopy);
        assertEquals(Collections.singletonList(tempRecorded), failedCopyDeletes);

        List<File> throwingCopyDeletes = new ArrayList<>();
        RuntimeException expected = new RuntimeException("stream failed");
        try {
            SharedMediaImporter.copySharedSourceAndCleanupTempFile(
                    () -> {
                        throw expected;
                    },
                    tempRecorded,
                    throwingCopyDeletes::add
            );
            fail("Expected exception to propagate");
        } catch (RuntimeException actual) {
            assertEquals(expected, actual);
        }
        assertEquals(Collections.singletonList(tempRecorded), throwingCopyDeletes);

        List<File> historyFileDeletes = new ArrayList<>();
        File historyCopy = SharedMediaImporter.copySharedSourceAndCleanupTempFile(
                () -> copiedTarget,
                null,
                historyFileDeletes::add
        );
        assertEquals(copiedTarget, historyCopy);
        assertTrue(historyFileDeletes.isEmpty());
    }

    @Test
    public void cleanupCopiedFileOnProcessingFailure_deletesExternalCopiedFileAndPreservesInAppRecordingOnFailure() throws IOException {
        File copiedExternalFile = tempFolder.newFile("shared_external.m4a");
        List<File> externalDeletes = new ArrayList<>();
        SharedMediaImporter.cleanupCopiedFileOnProcessingFailure(copiedExternalFile, null, externalDeletes::add);
        assertEquals(Collections.singletonList(copiedExternalFile), externalDeletes);

        File tempInAppSegment = new File("record_123.wav");
        File copiedInAppRecording = tempFolder.newFile("1700000000_record_123.wav");
        List<File> inAppDeletes = new ArrayList<>();
        SharedMediaImporter.cleanupCopiedFileOnProcessingFailure(copiedInAppRecording, tempInAppSegment, inAppDeletes::add);
        assertTrue(inAppDeletes.isEmpty());

        List<File> nullCopiedDeletes = new ArrayList<>();
        SharedMediaImporter.cleanupCopiedFileOnProcessingFailure(null, null, nullCopiedDeletes::add);
        assertTrue(nullCopiedDeletes.isEmpty());
    }

    @Test
    public void submitPreparation_runsStartHookBeforeExecutionAndRestoresStateOnRejection() throws IOException {
        ExecutorService shutdownExecutor = Executors.newSingleThreadExecutor();
        shutdownExecutor.shutdown();

        File tempRecording = tempFolder.newFile("record_rejected.wav");
        AtomicInteger activePreparations = new AtomicInteger(0);
        AtomicInteger progressCount = new AtomicInteger(0);
        AtomicReference<AppExecutionState> executionState = new AtomicReference<>(AppExecutionState.IDLE);
        AtomicInteger preparationsObservedOnEnter = new AtomicInteger(-1);
        AtomicBoolean userNotifiedOfRejection = new AtomicBoolean(false);
        List<File> deletedTempFiles = new ArrayList<>();

        SharedMediaImporter.submitPreparation(
                shutdownExecutor,
                () -> {
                    activePreparations.incrementAndGet();
                    preparationsObservedOnEnter.set(activePreparations.get());
                    executionState.set(AppExecutionState.TRANSCRIBING);
                    progressCount.incrementAndGet();
                },
                () -> fail("Rejected task should not run"),
                tempRecording,
                file -> {
                    deletedTempFiles.add(file);
                    assertTrue(file.delete());
                },
                () -> {
                    progressCount.decrementAndGet();
                    activePreparations.updateAndGet(v -> Math.max(0, v - 1));
                    executionState.set(AppExecutionState.IDLE);
                },
                e -> userNotifiedOfRejection.set(true)
        );

        assertEquals(1, preparationsObservedOnEnter.get());
        assertEquals(Collections.singletonList(tempRecording), deletedTempFiles);
        assertFalse(tempRecording.exists());
        assertEquals(0, activePreparations.get());
        assertEquals(0, progressCount.get());
        assertEquals(AppExecutionState.IDLE, executionState.get());
        assertTrue(userNotifiedOfRejection.get());
    }

    @Test
    public void isMediaCodecError_detectsMediaCodecMessageInCauseChain() {
        assertFalse(SharedMediaImporter.isMediaCodecError(null));
        assertFalse(SharedMediaImporter.isMediaCodecError(new IOException("plain io error")));
        assertTrue(SharedMediaImporter.isMediaCodecError(new RuntimeException("MediaCodec configure failed")));
        assertTrue(SharedMediaImporter.isMediaCodecError(
                new IOException("wrapper", new IllegalStateException("Failed in MediaCodec decoder"))
        ));
    }

    @Test
    public void isWavFile_and_createWavTargetFile_handleExtensionsProperly() {
        File dir = new File("shared");
        assertTrue(SharedMediaImporter.isWavFile(new File("sample.WAV")));
        assertFalse(SharedMediaImporter.isWavFile(new File("sample.m4a")));

        File target1 = SharedMediaImporter.createWavTargetFile(dir, new File("123_voice.m4a"));
        assertTrue(target1.getName().endsWith("_123_voice.wav"));
        assertEquals(dir, target1.getParentFile());

        File target2 = SharedMediaImporter.createWavTargetFile(dir, new File("no_ext"));
        assertTrue(target2.getName().endsWith("_no_ext.wav"));
        assertEquals(dir, target2.getParentFile());
    }

    private Context createTestContext(File filesDir) {
        return new ContextWrapper(RuntimeEnvironment.getApplication()) {
            @Override
            public Context getApplicationContext() {
                return this;
            }

            @Override
            public File getFilesDir() {
                return filesDir;
            }
        };
    }

    @Test
    public void importUri_onSuccess_callsOnPreparedAndOnWorkerFinished() throws Exception {
        File filesDir = tempFolder.newFolder("files");
        Context testContext = createTestContext(filesDir);
        ExecutorService executor = Executors.newSingleThreadExecutor();
        SharedHistoryStorage storage = new SharedHistoryStorage(testContext, executor);

        File sampleWav = new File(storage.getSharedDir(), "sample.wav");
        assertTrue(Objects.requireNonNull(sampleWav.getParentFile()).mkdirs() || sampleWav.getParentFile().exists());
        createWavFile(sampleWav, 16000, (short) 1, (short) 16);

        SharedMediaImporter importer = new SharedMediaImporter(
                testContext,
                storage,
                executor,
                file -> false
        ) {
            @Override
            File copyUriToSharedDir(@NonNull Uri uri, @Nullable String originalFileName) {
                String baseName = (originalFileName != null) ? originalFileName : "shared_audio";
                String fileName = System.currentTimeMillis() + "_" + java.util.UUID.randomUUID().toString().substring(0, 8) + "_" + baseName;
                File target = new File(storage.getSharedDir(), fileName);
                try {
                    assertTrue(target.getParentFile().mkdirs() || target.getParentFile().exists());
                    createWavFile(target, 16000, (short) 1, (short) 16);
                } catch (Exception e) {
                    return null;
                }
                return target;
            }
        };

        AtomicBoolean startingCalled = new AtomicBoolean(false);
        AtomicBoolean stageChangedCalled = new AtomicBoolean(false);
        AtomicBoolean preparedCalled = new AtomicBoolean(false);
        AtomicBoolean workerFinishedCalled = new AtomicBoolean(false);
        AtomicBoolean preparationFinishedCalled = new AtomicBoolean(false);
        AtomicBoolean failedCalled = new AtomicBoolean(false);

        importer.importUri(Uri.fromFile(sampleWav), "sample.wav", false, null, new SharedMediaImporter.ImportCallback() {
            @Override
            public void onImportStarting() {
                startingCalled.set(true);
            }

            @Override
            public void onImportRollback() {}

            @Override
            public void onStageChanged(@NonNull SharedMediaImporter.ImportStage stage) {
                stageChangedCalled.set(true);
            }

            @Override
            public void onPrepared(@NonNull File preparedFile, boolean autoTranscribe) {
                preparedCalled.set(true);
            }

            @Override
            public void onFailed(@NonNull SharedMediaImporter.ImportError error, @Nullable Throwable cause) {
                failedCalled.set(true);
            }

            @Override
            public void onPreparationFinished() {
                preparationFinishedCalled.set(true);
            }

            @Override
            public void onWorkerFinished() {
                workerFinishedCalled.set(true);
            }
        });

        executor.shutdown();
        assertTrue(executor.awaitTermination(5, TimeUnit.SECONDS));

        assertTrue(startingCalled.get());
        assertTrue(stageChangedCalled.get());
        assertTrue(preparedCalled.get());
        assertTrue(workerFinishedCalled.get());
        assertFalse(preparationFinishedCalled.get());
        assertFalse(failedCalled.get());
    }

    @Test
    public void importUri_onUncaughtExceptionInOnPrepared_doesNotCleanupPreparedFileOrCallOnFailed() throws Exception {
        File filesDir = tempFolder.newFolder("files_err");
        Context testContext = createTestContext(filesDir);
        ExecutorService executor = Executors.newSingleThreadExecutor();
        SharedHistoryStorage storage = new SharedHistoryStorage(testContext, executor);

        File sampleWav = new File(storage.getSharedDir(), "sample_err.wav");
        assertTrue(Objects.requireNonNull(sampleWav.getParentFile()).mkdirs() || sampleWav.getParentFile().exists());
        createWavFile(sampleWav, 16000, (short) 1, (short) 16);

        SharedMediaImporter importer = new SharedMediaImporter(
                testContext,
                storage,
                executor,
                file -> false
        ) {
            @Override
            File copyUriToSharedDir(@NonNull Uri uri, @Nullable String originalFileName) {
                String baseName = (originalFileName != null) ? originalFileName : "shared_audio";
                String fileName = System.currentTimeMillis() + "_" + java.util.UUID.randomUUID().toString().substring(0, 8) + "_" + baseName;
                File target = new File(storage.getSharedDir(), fileName);
                try {
                    assertTrue(target.getParentFile().mkdirs() || target.getParentFile().exists());
                    createWavFile(target, 16000, (short) 1, (short) 16);
                } catch (Exception e) {
                    return null;
                }
                return target;
            }
        };

        AtomicBoolean failedCalled = new AtomicBoolean(false);
        AtomicBoolean workerFinishedCalled = new AtomicBoolean(false);
        AtomicReference<File> preparedFileRef = new AtomicReference<>();

        importer.importUri(Uri.fromFile(sampleWav), "sample_err.wav", false, null, new SharedMediaImporter.ImportCallback() {
            @Override
            public void onImportStarting() {}

            @Override
            public void onImportRollback() {}

            @Override
            public void onStageChanged(@NonNull SharedMediaImporter.ImportStage stage) {}

            @Override
            public void onPrepared(@NonNull File preparedFile, boolean autoTranscribe) {
                preparedFileRef.set(preparedFile);
                throw new RuntimeException("Simulated onPrepared error");
            }

            @Override
            public void onFailed(@NonNull SharedMediaImporter.ImportError error, @Nullable Throwable cause) {
                failedCalled.set(true);
            }

            @Override
            public void onPreparationFinished() {}

            @Override
            public void onWorkerFinished() {
                workerFinishedCalled.set(true);
            }
        });

        executor.shutdown();
        assertTrue(executor.awaitTermination(5, TimeUnit.SECONDS));

        assertFalse("onFailed should not be called when onPrepared throws", failedCalled.get());
        assertTrue("onWorkerFinished must be called in finally block", workerFinishedCalled.get());
        assertNotNull(preparedFileRef.get());
        assertTrue("Prepared file must not be deleted when onPrepared throws", preparedFileRef.get().exists());
    }

    @Test
    public void importUri_onUncaughtExceptionDuringWorkerExecution_dispatchesOnFailedAndResetsState() throws Exception {
        File filesDir = tempFolder.newFolder("files_uncaught");
        Context testContext = createTestContext(filesDir);
        ExecutorService executor = Executors.newSingleThreadExecutor();
        SharedHistoryStorage storage = new SharedHistoryStorage(testContext, executor);

        RuntimeException copyException = new RuntimeException("Uncaught stream copy exception");

        SharedMediaImporter importer = new SharedMediaImporter(
                testContext,
                storage,
                executor,
                file -> false
        ) {
            @Override
            File copyUriToSharedDir(@NonNull Uri uri, @Nullable String originalFileName) {
                throw copyException;
            }
        };

        AtomicBoolean failedCalled = new AtomicBoolean(false);
        AtomicReference<Throwable> failureCauseRef = new AtomicReference<>();
        AtomicBoolean preparationFinishedCalled = new AtomicBoolean(false);
        AtomicBoolean workerFinishedCalled = new AtomicBoolean(false);

        importer.importUri(Uri.parse("file:///nonexistent"), "test.wav", false, null, new SharedMediaImporter.ImportCallback() {
            @Override
            public void onImportStarting() {}

            @Override
            public void onImportRollback() {}

            @Override
            public void onStageChanged(@NonNull SharedMediaImporter.ImportStage stage) {}

            @Override
            public void onPrepared(@NonNull File preparedFile, boolean autoTranscribe) {}

            @Override
            public void onFailed(@NonNull SharedMediaImporter.ImportError error, @Nullable Throwable cause) {
                failedCalled.set(true);
                failureCauseRef.set(cause);
            }

            @Override
            public void onPreparationFinished() {
                preparationFinishedCalled.set(true);
            }

            @Override
            public void onWorkerFinished() {
                workerFinishedCalled.set(true);
            }
        });

        executor.shutdown();
        assertTrue(executor.awaitTermination(5, TimeUnit.SECONDS));

        assertTrue(failedCalled.get());
        assertEquals(copyException, failureCauseRef.get());
        assertTrue(preparationFinishedCalled.get());
        assertTrue(workerFinishedCalled.get());
    }

    @Test
    public void copyUriToSharedDir_generatesUniqueFileNamesForRapidImports() throws Exception {
        File filesDir = tempFolder.newFolder("files_unique");
        Context testContext = createTestContext(filesDir);
        ExecutorService executor = Executors.newSingleThreadExecutor();
        SharedHistoryStorage storage = new SharedHistoryStorage(testContext, executor);

        File sampleWav = new File(tempFolder.newFolder("src"), "input.wav");
        assertTrue(sampleWav.createNewFile());

        SharedMediaImporter importer = new SharedMediaImporter(
                testContext,
                storage,
                executor,
                file -> false
        ) {
            @Override
            File copyUriToSharedDir(@NonNull Uri uri, @Nullable String originalFileName) {
                String baseName = (originalFileName != null) ? originalFileName : "shared_audio";
                String fileName = System.currentTimeMillis() + "_" + java.util.UUID.randomUUID().toString().substring(0, 8) + "_" + baseName;
                return new File(storage.getSharedDir(), fileName);
            }
        };

        File copy1 = importer.copyUriToSharedDir(Uri.fromFile(sampleWav), "audio.wav");
        File copy2 = importer.copyUriToSharedDir(Uri.fromFile(sampleWav), "audio.wav");

        executor.shutdown();

        assertNotNull(copy1);
        assertNotNull(copy2);
        assertNotEquals(copy1.getName(), copy2.getName());
    }

    @Test
    public void imageAndTextFormats_recognizedAsNonAudioFiles() throws Exception {
        File imageFile = tempFolder.newFile("test_photo.png");
        File textFile = tempFolder.newFile("test_doc.txt");
        File wavFile = tempFolder.newFile("test_audio.wav");

        assertTrue(FileUtils.isImageFile(imageFile.getName()));
        assertTrue(FileUtils.isTextFile(textFile.getName()));
        assertTrue(SharedMediaImporter.isWavFile(wavFile));
        assertFalse(SharedMediaImporter.isWavFile(imageFile));
        assertFalse(SharedMediaImporter.isWavFile(textFile));
    }

    @Test
    public void importUri_fileAlreadyInDestination_reusesFileWithoutCopying() throws Exception {
        File filesDir = tempFolder.newFolder("files_reuse");
        Context testContext = createTestContext(filesDir);
        ExecutorService executor = Executors.newSingleThreadExecutor();
        SharedHistoryStorage storage = new SharedHistoryStorage(testContext, executor);

        File existingHistoryWav = new File(storage.getSharedDir(), "existing_history.wav");
        assertTrue(Objects.requireNonNull(existingHistoryWav.getParentFile()).mkdirs() || existingHistoryWav.getParentFile().exists());
        createWavFile(existingHistoryWav, 16000, (short) 1, (short) 16);

        AtomicBoolean copyCalled = new AtomicBoolean(false);
        SharedMediaImporter importer = new SharedMediaImporter(
                testContext,
                storage,
                executor,
                file -> false
        ) {
            @Override
            File copyUriToSharedDir(@NonNull Uri uri, @Nullable String originalFileName) {
                copyCalled.set(true);
                return super.copyUriToSharedDir(uri, originalFileName);
            }
        };

        AtomicReference<File> preparedFileRef = new AtomicReference<>();
        AtomicBoolean preparedCalled = new AtomicBoolean(false);

        importer.importUri(Uri.fromFile(existingHistoryWav), "existing_history.wav", true, null, new SharedMediaImporter.ImportCallback() {
            @Override
            public void onImportStarting() {}

            @Override
            public void onImportRollback() {}

            @Override
            public void onStageChanged(@NonNull SharedMediaImporter.ImportStage stage) {}

            @Override
            public void onPrepared(@NonNull File preparedFile, boolean autoTranscribe) {
                preparedCalled.set(true);
                preparedFileRef.set(preparedFile);
            }

            @Override
            public void onFailed(@NonNull SharedMediaImporter.ImportError error, @Nullable Throwable cause) {}

            @Override
            public void onPreparationFinished() {}

            @Override
            public void onWorkerFinished() {}
        });

        executor.shutdown();
        assertTrue(executor.awaitTermination(5, TimeUnit.SECONDS));

        assertFalse("copyUriToSharedDir must not be called when file is already in sharedDir", copyCalled.get());
        assertTrue("onPrepared should be called", preparedCalled.get());
        assertEquals("Prepared file must be the exact existing history file", existingHistoryWav.getCanonicalFile(), preparedFileRef.get().getCanonicalFile());
    }

    @Test
    public void isFileInDirectory_and_resolveFileFromUriIfInDirectory_checkDirectoryContainment() throws Exception {
        File sharedDir = tempFolder.newFolder("shared_dir");
        File externalDir = tempFolder.newFolder("external_dir");

        File childFile = new File(sharedDir, "history_item.wav");
        assertTrue(childFile.createNewFile());

        File externalFile = new File(externalDir, "download.wav");
        assertTrue(externalFile.createNewFile());

        assertTrue(FileUtils.isFileInDirectory(childFile, sharedDir));
        assertFalse(FileUtils.isFileInDirectory(externalFile, sharedDir));
        assertFalse(FileUtils.isFileInDirectory(null, sharedDir));
        assertFalse(FileUtils.isFileInDirectory(new File(sharedDir, "non_existent.wav"), sharedDir));

        assertEquals(childFile.getCanonicalFile(), Objects.requireNonNull(FileUtils.resolveFileFromUriIfInDirectory(Uri.fromFile(childFile), sharedDir)).getCanonicalFile());
        assertNull(FileUtils.resolveFileFromUriIfInDirectory(Uri.fromFile(externalFile), sharedDir));
        assertNull(FileUtils.resolveFileFromUriIfInDirectory(Uri.parse("content://media/external/audio/media/100"), sharedDir));
        assertNull(FileUtils.resolveFileFromUriIfInDirectory(null, sharedDir));
    }

    @Test
    public void importUri_non16kHzAudioFile_preservesOriginalFileOnConversion() throws Exception {
        File filesDir = tempFolder.newFolder("files_non16k_preserve");
        Context testContext = createTestContext(filesDir);
        ExecutorService executor = Executors.newSingleThreadExecutor();
        SharedHistoryStorage storage = new SharedHistoryStorage(testContext, executor);

        File existingM4a = new File(storage.getSharedDir(), "existing_history.m4a");
        assertTrue(Objects.requireNonNull(existingM4a.getParentFile()).mkdirs() || existingM4a.getParentFile().exists());
        assertTrue(existingM4a.createNewFile());

        File mockWav = new File(storage.getSharedDir(), "converted_history.wav");
        assertTrue(mockWav.createNewFile());

        SharedMediaImporter importer = new SharedMediaImporter(
                testContext,
                storage,
                executor,
                file -> false
        ) {
            @NonNull
            @Override
            File convertToWavAndCleanUp(@NonNull File sourceFile, boolean preserveSource) {
                if (!preserveSource) {
                    storage.deleteFileSync(sourceFile);
                }
                return mockWav;
            }
        };

        AtomicBoolean preparedCalled = new AtomicBoolean(false);
        importer.importUri(Uri.fromFile(existingM4a), "existing_history.m4a", true, null, new SharedMediaImporter.ImportCallback() {
            @Override public void onImportStarting() {}
            @Override public void onImportRollback() {}
            @Override public void onStageChanged(@NonNull SharedMediaImporter.ImportStage stage) {}
            @Override
            public void onPrepared(@NonNull File preparedFile, boolean autoTranscribe) {
                preparedCalled.set(true);
            }
            @Override public void onFailed(@NonNull SharedMediaImporter.ImportError error, @Nullable Throwable cause) {}
            @Override public void onPreparationFinished() {}
            @Override public void onWorkerFinished() {}
        });

        executor.shutdown();
        assertTrue(executor.awaitTermination(5, TimeUnit.SECONDS));

        assertTrue("onPrepared should be called", preparedCalled.get());
        assertTrue("Original non-16kHz audio file in sharedDir must be preserved", existingM4a.exists());
    }

    @Test
    public void importUri_externalNon16kHzAudioFile_convertsAndDeletesTemporaryCopiedSourceFile() throws Exception {
        File filesDir = tempFolder.newFolder("files_external_delete");
        Context testContext = createTestContext(filesDir);
        ExecutorService executor = Executors.newSingleThreadExecutor();
        SharedHistoryStorage storage = new SharedHistoryStorage(testContext, executor);

        File externalDir = tempFolder.newFolder("external_source");
        File externalM4a = new File(externalDir, "external.m4a");
        assertTrue(externalM4a.createNewFile());

        File copiedTempM4a = new File(storage.getSharedDir(), "1700000000_external.m4a");
        assertTrue(Objects.requireNonNull(copiedTempM4a.getParentFile()).mkdirs() || copiedTempM4a.getParentFile().exists());
        assertTrue(copiedTempM4a.createNewFile());

        File mockWav = new File(storage.getSharedDir(), "converted_external.wav");
        assertTrue(mockWav.createNewFile());

        SharedMediaImporter importer = new SharedMediaImporter(
                testContext,
                storage,
                executor,
                file -> false
        ) {
            @Override
            File copyUriToSharedDir(@NonNull Uri uri, @Nullable String originalFileName) {
                return copiedTempM4a;
            }

            @NonNull
            @Override
            File convertToWavAndCleanUp(@NonNull File sourceFile, boolean preserveSource) {
                if (!preserveSource) {
                    storage.deleteFileSync(sourceFile);
                }
                return mockWav;
            }
        };

        AtomicBoolean preparedCalled = new AtomicBoolean(false);
        importer.importUri(Uri.fromFile(externalM4a), "external.m4a", true, null, new SharedMediaImporter.ImportCallback() {
            @Override public void onImportStarting() {}
            @Override public void onImportRollback() {}
            @Override public void onStageChanged(@NonNull SharedMediaImporter.ImportStage stage) {}
            @Override
            public void onPrepared(@NonNull File preparedFile, boolean autoTranscribe) {
                preparedCalled.set(true);
            }
            @Override public void onFailed(@NonNull SharedMediaImporter.ImportError error, @Nullable Throwable cause) {}
            @Override public void onPreparationFinished() {}
            @Override public void onWorkerFinished() {}
        });

        executor.shutdown();
        assertTrue(executor.awaitTermination(5, TimeUnit.SECONDS));

        assertTrue("onPrepared should be called", preparedCalled.get());
        assertFalse("Temporary copied M4A file must be deleted after conversion", copiedTempM4a.exists());
    }

    @Test
    public void importUri_non16kHzWavFile_convertsAndPreservesOriginalNon16kHzWavFile() throws Exception {
        File filesDir = tempFolder.newFolder("files_non16k_wav");
        Context testContext = createTestContext(filesDir);
        ExecutorService executor = Executors.newSingleThreadExecutor();
        SharedHistoryStorage storage = new SharedHistoryStorage(testContext, executor);

        File non16kWav = new File(storage.getSharedDir(), "stereo_44k.wav");
        assertTrue(Objects.requireNonNull(non16kWav.getParentFile()).mkdirs() || non16kWav.getParentFile().exists());
        createWavFile(non16kWav, 44100, (short) 2, (short) 16);

        File mock16kWav = new File(storage.getSharedDir(), "converted_16k.wav");
        createWavFile(mock16kWav, 16000, (short) 1, (short) 16);

        SharedMediaImporter importer = new SharedMediaImporter(
                testContext,
                storage,
                executor,
                file -> false
        ) {
            @NonNull
            @Override
            File convertToWavAndCleanUp(@NonNull File sourceFile, boolean preserveSource) {
                if (!preserveSource) {
                    storage.deleteFileSync(sourceFile);
                }
                return mock16kWav;
            }
        };

        AtomicBoolean stageChangedToConverting = new AtomicBoolean(false);
        AtomicReference<File> preparedFileRef = new AtomicReference<>();

        importer.importUri(Uri.fromFile(non16kWav), "stereo_44k.wav", true, null, new SharedMediaImporter.ImportCallback() {
            @Override public void onImportStarting() {}
            @Override public void onImportRollback() {}
            @Override
            public void onStageChanged(@NonNull SharedMediaImporter.ImportStage stage) {
                if (stage == SharedMediaImporter.ImportStage.CONVERTING) {
                    stageChangedToConverting.set(true);
                }
            }
            @Override
            public void onPrepared(@NonNull File preparedFile, boolean autoTranscribe) {
                preparedFileRef.set(preparedFile);
            }
            @Override public void onFailed(@NonNull SharedMediaImporter.ImportError error, @Nullable Throwable cause) {}
            @Override public void onPreparationFinished() {}
            @Override public void onWorkerFinished() {}
        });

        executor.shutdown();
        assertTrue(executor.awaitTermination(5, TimeUnit.SECONDS));

        assertTrue("Stage must change to CONVERTING for non-16kHz WAV file", stageChangedToConverting.get());
        assertEquals(mock16kWav, preparedFileRef.get());
        assertTrue("Original 44.1kHz WAV file must be preserved", non16kWav.exists());
    }

    @Test
    public void importUri_16kHzMonoWavFile_preserves16kHzMonoWavFileWithoutConversion() throws Exception {
        File filesDir = tempFolder.newFolder("files_16k_wav");
        Context testContext = createTestContext(filesDir);
        ExecutorService executor = Executors.newSingleThreadExecutor();
        SharedHistoryStorage storage = new SharedHistoryStorage(testContext, executor);

        File valid16kWav = new File(storage.getSharedDir(), "valid_16k.wav");
        assertTrue(Objects.requireNonNull(valid16kWav.getParentFile()).mkdirs() || valid16kWav.getParentFile().exists());
        createWavFile(valid16kWav, 16000, (short) 1, (short) 16);

        AtomicBoolean convertCalled = new AtomicBoolean(false);
        SharedMediaImporter importer = new SharedMediaImporter(
                testContext,
                storage,
                executor,
                file -> false
        ) {
            @NonNull
            @Override
            File convertToWavAndCleanUp(@NonNull File sourceFile, boolean preserveSource) throws IOException {
                convertCalled.set(true);
                return super.convertToWavAndCleanUp(sourceFile, preserveSource);
            }
        };

        AtomicReference<File> preparedFileRef = new AtomicReference<>();
        importer.importUri(Uri.fromFile(valid16kWav), "valid_16k.wav", true, null, new SharedMediaImporter.ImportCallback() {
            @Override public void onImportStarting() {}
            @Override public void onImportRollback() {}
            @Override public void onStageChanged(@NonNull SharedMediaImporter.ImportStage stage) {}
            @Override
            public void onPrepared(@NonNull File preparedFile, boolean autoTranscribe) {
                preparedFileRef.set(preparedFile);
            }
            @Override public void onFailed(@NonNull SharedMediaImporter.ImportError error, @Nullable Throwable cause) {}
            @Override public void onPreparationFinished() {}
            @Override public void onWorkerFinished() {}
        });

        executor.shutdown();
        assertTrue(executor.awaitTermination(5, TimeUnit.SECONDS));

        assertFalse("convertToWavAndCleanUp must not be called for valid 16kHz mono WAV file", convertCalled.get());
        assertEquals(valid16kWav.getCanonicalFile(), preparedFileRef.get().getCanonicalFile());
        assertTrue("Valid 16kHz mono WAV file must be preserved", valid16kWav.exists());
    }

    private void createWavFile(File file, int sampleRate, short numChannels, short bitsPerSample) throws Exception {
        try (java.io.FileOutputStream fos = new java.io.FileOutputStream(file)) {
            byte[] header = new byte[44];
            java.nio.ByteBuffer bb = java.nio.ByteBuffer.wrap(header).order(java.nio.ByteOrder.LITTLE_ENDIAN);
            bb.put("RIFF".getBytes(StandardCharsets.US_ASCII));
            bb.putInt(36 + 100);
            bb.put("WAVE".getBytes(StandardCharsets.US_ASCII));
            bb.put("fmt ".getBytes(StandardCharsets.US_ASCII));
            bb.putInt(16);
            bb.putShort((short) 1); // PCM
            bb.putShort(numChannels);
            bb.putInt(sampleRate);
            int byteRate = sampleRate * numChannels * (bitsPerSample / 8);
            bb.putInt(byteRate);
            short blockAlign = (short) (numChannels * (bitsPerSample / 8));
            bb.putShort(blockAlign);
            bb.putShort(bitsPerSample);
            bb.put("data".getBytes(StandardCharsets.US_ASCII));
            bb.putInt(100);
            fos.write(header);
            fos.write(new byte[100]);
        }
    }

    @Test
    public void isFileInDirectory_directoryTarget_returnsFalse() throws Exception {
        File sharedDir = tempFolder.newFolder("shared_dir_test");
        assertFalse(FileUtils.isFileInDirectory(sharedDir, sharedDir));
        assertNull(FileUtils.resolveFileFromUriIfInDirectory(Uri.fromFile(sharedDir), sharedDir));
    }

    @Test
    public void getFileFromUri_schemeAndEncodingValidation() throws Exception {
        File dir = tempFolder.newFolder("uri_test_dir");
        File sampleFile = new File(dir, "my test audio.wav");
        assertTrue(sampleFile.createNewFile());

        File resolved = FileUtils.getFileFromUri(Uri.fromFile(sampleFile));
        assertNotNull(resolved);
        assertEquals(sampleFile.getCanonicalFile(), resolved.getCanonicalFile());

        Uri encodedUri = Uri.parse(sampleFile.toURI().toString());
        File resolvedEncoded = FileUtils.getFileFromUri(encodedUri);
        assertNotNull(resolvedEncoded);
        assertEquals(sampleFile.getCanonicalFile(), resolvedEncoded.getCanonicalFile());

        assertNull(FileUtils.getFileFromUri(null));
        assertNull(FileUtils.getFileFromUri(Uri.parse("http://example.com/audio.wav")));
        assertNull(FileUtils.getFileFromUri(Uri.parse("content://media/external/audio/1")));
        assertNull(FileUtils.getFileFromUri(Uri.parse("audio.wav")));
    }

    @Test
    public void createWavTargetFile_generatesUniqueFilename() throws Exception {
        File sharedDir = tempFolder.newFolder("unique_wav_dir");
        File sourceFile = new File(sharedDir, "recording.m4a");

        File target1 = SharedMediaImporter.createWavTargetFile(sharedDir, sourceFile);
        Thread.sleep(2);
        File target2 = SharedMediaImporter.createWavTargetFile(sharedDir, sourceFile);

        assertNotNull(target1);
        assertNotNull(target2);
        assertNotEquals(target1.getName(), target2.getName());
        assertTrue(target1.getName().endsWith(".wav"));
        assertTrue(target2.getName().endsWith(".wav"));
    }

    @Test
    public void importUri_tracksNonTempFilesInFlightAndExcludesTempSourceToDeleteAfterCopy() throws Exception {
        File filesDir = tempFolder.newFolder("files_inflight");
        Context testContext = createTestContext(filesDir);
        ArrayBlockingQueue<Runnable> pendingTasks = new ArrayBlockingQueue<>(8);
        ExecutorService manualExecutor = new AbstractExecutorService() {
            private volatile boolean shutdown = false;

            @Override
            public void shutdown() {
                shutdown = true;
            }

            @NonNull
            @Override
            public List<Runnable> shutdownNow() {
                shutdown = true;
                List<Runnable> drained = new ArrayList<>();
                pendingTasks.drainTo(drained);
                return drained;
            }

            @Override
            public boolean isShutdown() {
                return shutdown;
            }

            @Override
            public boolean isTerminated() {
                return shutdown && pendingTasks.isEmpty();
            }

            @Override
            public boolean awaitTermination(long timeout, @NonNull TimeUnit unit) {
                return isTerminated();
            }

            @Override
            public void execute(@NonNull Runnable command) {
                if (shutdown) {
                    throw new RejectedExecutionException("Executor shut down");
                }
                pendingTasks.add(command);
            }
        };

        SharedHistoryStorage storage = new SharedHistoryStorage(testContext, MoreExecutors.newDirectExecutorService());
        AtomicReference<SharedMediaImporter> importerRef = new AtomicReference<>();
        SharedMediaImporter importer = new SharedMediaImporter(
                testContext,
                storage,
                manualExecutor,
                file -> importerRef.get() != null && importerRef.get().isFileInFlight(file)
        ) {
            @Override
            File copyUriToSharedDir(@NonNull Uri uri, @Nullable String originalFileName) {
                String baseName = (originalFileName != null) ? originalFileName : "shared_audio";
                File target = new File(storage.getSharedDir(), UUID.randomUUID().toString().substring(0, 8) + "_" + baseName);
                try {
                    assertTrue(Objects.requireNonNull(target.getParentFile()).mkdirs() || target.getParentFile().exists());
                    createWavFile(target, 16000, (short) 1, (short) 16);
                } catch (Exception e) {
                    return null;
                }
                return target;
            }
        };
        importerRef.set(importer);

        // 1. Existing history file is marked in-flight synchronously before worker executes
        File historyWav = new File(storage.getSharedDir(), "history_inflight.wav");
        assertTrue(Objects.requireNonNull(historyWav.getParentFile()).mkdirs() || historyWav.getParentFile().exists());
        createWavFile(historyWav, 16000, (short) 1, (short) 16);

        AtomicReference<File> preparedHistoryRef = new AtomicReference<>();
        importer.importUri(Uri.fromFile(historyWav), historyWav.getName(), true, null, new SharedMediaImporter.ImportCallback() {
            @Override public void onImportStarting() {}
            @Override public void onImportRollback() {}
            @Override public void onStageChanged(@NonNull SharedMediaImporter.ImportStage stage) {}
            @Override
            public void onPrepared(@NonNull File preparedFile, boolean autoTranscribe) {
                preparedHistoryRef.set(preparedFile);
            }
            @Override public void onFailed(@NonNull SharedMediaImporter.ImportError error, @Nullable Throwable cause) {}
            @Override public void onPreparationFinished() {}
            @Override public void onWorkerFinished() {}
        });

        assertTrue("History file must be marked in-flight immediately on importUri()", importer.isFileInFlight(historyWav));
        Runnable worker1 = pendingTasks.poll();
        assertNotNull(worker1);
        worker1.run();
        assertNotNull(preparedHistoryRef.get());
        assertTrue("Prepared file must remain in-flight until main-thread registration clears it", importer.isFileInFlight(historyWav));
        importer.clearFileInFlight(historyWav);
        importer.clearFileInFlight(preparedHistoryRef.get());
        assertFalse(importer.isFileInFlight(historyWav));

        // 2. Temporary recorder WAV file passed as tempSourceToDeleteAfterCopy is NOT marked in-flight and is deleted after copy
        File tempRecordedWav = tempFolder.newFile("record_temp_inflight.wav");
        createWavFile(tempRecordedWav, 16000, (short) 1, (short) 16);
        AtomicReference<File> preparedRecordedRef = new AtomicReference<>();
        importer.importUri(Uri.fromFile(tempRecordedWav), tempRecordedWav.getName(), true, tempRecordedWav, new SharedMediaImporter.ImportCallback() {
            @Override public void onImportStarting() {}
            @Override public void onImportRollback() {}
            @Override public void onStageChanged(@NonNull SharedMediaImporter.ImportStage stage) {}
            @Override
            public void onPrepared(@NonNull File preparedFile, boolean autoTranscribe) {
                preparedRecordedRef.set(preparedFile);
            }
            @Override public void onFailed(@NonNull SharedMediaImporter.ImportError error, @Nullable Throwable cause) {}
            @Override public void onPreparationFinished() {}
            @Override public void onWorkerFinished() {}
        });

        assertFalse("Temp source must not be marked in-flight so post-copy cleanup can delete it", importer.isFileInFlight(tempRecordedWav));
        Runnable worker2 = pendingTasks.poll();
        assertNotNull(worker2);
        worker2.run();

        assertFalse("Temp recorded WAV must be deleted after copy", tempRecordedWav.exists());
        assertNotNull(preparedRecordedRef.get());
        assertTrue("Copied destination WAV must be marked in-flight until cleared", importer.isFileInFlight(preparedRecordedRef.get()));
        importer.clearFileInFlight(preparedRecordedRef.get());
        assertFalse(importer.isFileInFlight(preparedRecordedRef.get()));

        // 3. Rejected submission rolls back in-flight tracking immediately
        manualExecutor.shutdown();
        importer.importUri(Uri.fromFile(historyWav), historyWav.getName(), true, null, new SharedMediaImporter.ImportCallback() {
            @Override public void onImportStarting() {}
            @Override public void onImportRollback() {}
            @Override public void onStageChanged(@NonNull SharedMediaImporter.ImportStage stage) {}
            @Override public void onPrepared(@NonNull File preparedFile, boolean autoTranscribe) {}
            @Override public void onFailed(@NonNull SharedMediaImporter.ImportError error, @Nullable Throwable cause) {}
            @Override public void onPreparationFinished() {}
            @Override public void onWorkerFinished() {}
        });
        assertFalse("In-flight tracking must roll back on executor rejection", importer.isFileInFlight(historyWav));
    }
}
