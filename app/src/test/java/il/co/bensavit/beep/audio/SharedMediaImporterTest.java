package il.co.bensavit.beep.audio;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import il.co.bensavit.beep.data.AppExecutionState;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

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

        assertEquals(
                new File(dir, "123_voice.wav"),
                SharedMediaImporter.createWavTargetFile(dir, new File("123_voice.m4a"))
        );
        assertEquals(
                new File(dir, "no_ext.wav"),
                SharedMediaImporter.createWavTargetFile(dir, new File("no_ext"))
        );
    }
}
