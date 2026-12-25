package il.co.bensavit.beep.audio;

import java.io.File;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.util.Arrays;
import java.util.concurrent.atomic.AtomicInteger;

import androidx.annotation.NonNull;

import il.co.bensavit.beep.utils.AudioConverter;
import il.co.bensavit.beep.utils.WavHeaderValidator;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class PcmWavRecorderTest {

    @Rule
    public final TemporaryFolder tempFolder = new TemporaryFolder();

    @Test
    public void alignPcmByteCount_handlesNegativeZeroOddAndMaxBounds() {
        assertEquals(0L, PcmWavRecorder.alignPcmByteCount(-100L));
        assertEquals(0L, PcmWavRecorder.alignPcmByteCount(0L));
        assertEquals(0L, PcmWavRecorder.alignPcmByteCount(1L));
        assertEquals(2L, PcmWavRecorder.alignPcmByteCount(2L));
        assertEquals(2L, PcmWavRecorder.alignPcmByteCount(3L));
        assertEquals(32000L, PcmWavRecorder.alignPcmByteCount(32001L));
        assertEquals(
                PcmWavRecorder.MAX_PCM_BYTES,
                PcmWavRecorder.alignPcmByteCount(PcmWavRecorder.MAX_PCM_BYTES + 1024L)
        );
    }

    @Test
    public void pcmBytesToDurationMs_converts16kHzMono16BitPcmBytesToMilliseconds() {
        assertEquals(0L, PcmWavRecorder.pcmBytesToDurationMs(-10L));
        assertEquals(0L, PcmWavRecorder.pcmBytesToDurationMs(0L));
        assertEquals(20L, PcmWavRecorder.pcmBytesToDurationMs(640L));
        assertEquals(500L, PcmWavRecorder.pcmBytesToDurationMs(16000L));
        assertEquals(1000L, PcmWavRecorder.pcmBytesToDurationMs(32000L));
        assertEquals(1000L, PcmWavRecorder.pcmBytesToDurationMs(32001L));
    }

    @Test
    public void prepareAndFinalizeWavFile_createsValid16kHzMonoWavRecognizedByValidator() throws IOException {
        File wavFile = new File(tempFolder.getRoot(), "record_initial.wav");
        byte[] firstSegmentPcm = buildPatternPcm(640, 1);

        try (RandomAccessFile raf = new RandomAccessFile(wavFile, "rw")) {
            long existingBytes = PcmWavRecorder.prepareWavFileForAppend(raf);
            assertEquals(0L, existingBytes);
            assertEquals(PcmWavRecorder.WAV_HEADER_SIZE, raf.getFilePointer());
            raf.write(firstSegmentPcm);
        }

        assertTrue(PcmWavRecorder.finalizeWavFile(wavFile));
        assertTrue(wavFile.exists());
        assertEquals(PcmWavRecorder.WAV_HEADER_SIZE + 640L, wavFile.length());
        assertTrue(WavHeaderValidator.is16kHzMonoWav(wavFile));

        AudioConverter.WavHeaderInfo headerInfo = AudioConverter.parseWavHeader(wavFile);
        assertEquals(PcmWavRecorder.WAV_HEADER_SIZE, headerInfo.dataOffset);
        assertEquals(640L, headerInfo.dataSize);
        assertEquals(20L, PcmWavRecorder.getWavDurationMs(wavFile));
    }

    @Test
    public void prepareAndFinalizeWavFile_pauseAndResumeAppendsPcmAndUpdatesHeaderSizes() throws IOException {
        File wavFile = new File(tempFolder.getRoot(), "record_append.wav");
        byte[] firstTake = buildPatternPcm(640, 10);
        byte[] resumedTake = buildPatternPcm(960, 50);

        // Initial take (20 ms)
        try (RandomAccessFile raf = new RandomAccessFile(wavFile, "rw")) {
            assertEquals(0L, PcmWavRecorder.prepareWavFileForAppend(raf));
            raf.write(firstTake);
        }
        assertTrue(PcmWavRecorder.finalizeWavFile(wavFile));
        assertEquals(20L, PcmWavRecorder.getWavDurationMs(wavFile));

        // Resumed take (+30 ms -> 50 ms total)
        try (RandomAccessFile raf = new RandomAccessFile(wavFile, "rw")) {
            long existingPcm = PcmWavRecorder.prepareWavFileForAppend(raf);
            assertEquals(640L, existingPcm);
            assertEquals(PcmWavRecorder.WAV_HEADER_SIZE + 640L, raf.getFilePointer());
            raf.write(resumedTake);
        }
        assertTrue(PcmWavRecorder.finalizeWavFile(wavFile));

        assertTrue(WavHeaderValidator.is16kHzMonoWav(wavFile));
        assertEquals(PcmWavRecorder.WAV_HEADER_SIZE + 1600L, wavFile.length());
        assertEquals(50L, PcmWavRecorder.getWavDurationMs(wavFile));

        byte[] combinedPcmOnDisk = new byte[1600];
        try (RandomAccessFile raf = new RandomAccessFile(wavFile, "r")) {
            raf.seek(PcmWavRecorder.WAV_HEADER_SIZE);
            raf.readFully(combinedPcmOnDisk);
        }
        byte[] expectedCombined = new byte[1600];
        System.arraycopy(firstTake, 0, expectedCombined, 0, firstTake.length);
        System.arraycopy(resumedTake, 0, expectedCombined, firstTake.length, resumedTake.length);
        assertArrayEquals(expectedCombined, combinedPcmOnDisk);
    }

    @Test
    public void prepareWavFileForAppend_truncatesTrailingUnalignedByteBeforeAppending() throws IOException {
        File wavFile = new File(tempFolder.getRoot(), "record_unaligned.wav");
        try (RandomAccessFile raf = new RandomAccessFile(wavFile, "rw")) {
            PcmWavRecorder.prepareWavFileForAppend(raf);
            raf.write(new byte[] {1, 2, 3, 4, 99}); // 5 bytes (odd trailing byte)
        }

        try (RandomAccessFile raf = new RandomAccessFile(wavFile, "rw")) {
            long alignedExisting = PcmWavRecorder.prepareWavFileForAppend(raf);
            assertEquals(4L, alignedExisting);
            assertEquals(PcmWavRecorder.WAV_HEADER_SIZE + 4L, raf.length());
            assertEquals(PcmWavRecorder.WAV_HEADER_SIZE + 4L, raf.getFilePointer());
            raf.write(new byte[] {5, 6});
        }

        assertTrue(PcmWavRecorder.finalizeWavFile(wavFile));
        assertTrue(WavHeaderValidator.is16kHzMonoWav(wavFile));
        assertEquals(PcmWavRecorder.WAV_HEADER_SIZE + 6L, wavFile.length());
    }

    @Test
    public void finalizeWavFile_headerOnlyOrMissingFile_returnsFalseAndDeletesEmptyStub() throws IOException {
        File missing = new File(tempFolder.getRoot(), "missing.wav");
        assertFalse(PcmWavRecorder.finalizeWavFile(missing));
        assertEquals(0L, PcmWavRecorder.getWavDurationMs(missing));
        assertEquals(0L, PcmWavRecorder.getWavDurationMs(null));

        File headerOnlyStub = new File(tempFolder.getRoot(), "empty_stub.wav");
        try (RandomAccessFile raf = new RandomAccessFile(headerOnlyStub, "rw")) {
            assertEquals(0L, PcmWavRecorder.prepareWavFileForAppend(raf));
        }
        assertTrue(headerOnlyStub.exists());
        assertEquals(PcmWavRecorder.WAV_HEADER_SIZE, headerOnlyStub.length());
        assertEquals(0L, PcmWavRecorder.getWavDurationMs(headerOnlyStub));

        assertFalse(PcmWavRecorder.finalizeWavFile(headerOnlyStub));
        assertFalse(headerOnlyStub.exists());
    }

    @Test
    public void beginCaptureSession_negativeReadErrorCode_clearsRecordingFinalizesPartialWavAndAllowsRestart() {
        File wavFile = new File(tempFolder.getRoot(), "record_dead_object.wav");
        PcmWavRecorder recorder = new PcmWavRecorder();
        byte[] chunk = buildPatternPcm(640, 21);
        AtomicInteger callCount = new AtomicInteger(0);

        boolean started = recorder.beginCaptureSession(
                wavFile,
                false,
                null,
                new PcmWavRecorder.PcmCaptureSource() {
                    @Override
                    public int read(@NonNull byte[] buffer, int offset, int size) {
                        if (callCount.getAndIncrement() == 0) {
                            System.arraycopy(chunk, 0, buffer, offset, chunk.length);
                            return chunk.length;
                        }
                        return -6; // ERROR_DEAD_OBJECT
                    }

                    @Override
                    public boolean isRecordingActive() {
                        return true;
                    }
                },
                false
        );

        assertTrue(started);
        assertFalse(recorder.isRecording());
        assertTrue(recorder.hasCaptureFailed());
        assertTrue(wavFile.exists());
        assertTrue(WavHeaderValidator.is16kHzMonoWav(wavFile));
        assertEquals(20L, PcmWavRecorder.getWavDurationMs(wavFile));

        // Verify active session state was cleaned up so a subsequent resume session succeeds
        boolean resumed = recorder.beginCaptureSession(
                wavFile,
                true,
                null,
                new PcmWavRecorder.PcmCaptureSource() {
                    @Override
                    public int read(@NonNull byte[] buffer, int offset, int size) {
                        recorder.stop();
                        return 0;
                    }

                    @Override
                    public boolean isRecordingActive() {
                        return false;
                    }
                },
                false
        );
        assertTrue(resumed);
        assertFalse(recorder.isRecording());
        assertFalse(recorder.hasCaptureFailed());
    }

    @Test
    public void beginCaptureSession_readThrowsExceptionWithNoPcm_clearsRecordingAndDeletesEmptyStub() {
        File emptyWavFile = new File(tempFolder.getRoot(), "record_throw_empty.wav");
        PcmWavRecorder recorder = new PcmWavRecorder();

        boolean started = recorder.beginCaptureSession(
                emptyWavFile,
                false,
                null,
                new PcmWavRecorder.PcmCaptureSource() {
                    @Override
                    public int read(@NonNull byte[] buffer, int offset, int size) {
                        throw new IllegalStateException("Microphone disconnected");
                    }

                    @Override
                    public boolean isRecordingActive() {
                        return true;
                    }
                },
                false
        );

        assertTrue(started);
        assertFalse(recorder.isRecording());
        assertTrue(recorder.hasCaptureFailed());
        assertFalse(emptyWavFile.exists());
    }

    @Test
    public void beginCaptureSession_zeroBytesReadWhenRecorderInactive_abortsWithoutSpinning() {
        File wavFile = new File(tempFolder.getRoot(), "record_inactive_zero.wav");
        PcmWavRecorder recorder = new PcmWavRecorder();
        AtomicInteger readCalls = new AtomicInteger(0);

        boolean started = recorder.beginCaptureSession(
                wavFile,
                false,
                null,
                new PcmWavRecorder.PcmCaptureSource() {
                    @Override
                    public int read(@NonNull byte[] buffer, int offset, int size) {
                        readCalls.incrementAndGet();
                        return 0;
                    }

                    @Override
                    public boolean isRecordingActive() {
                        return false;
                    }
                },
                false
        );

        assertTrue(started);
        assertEquals(1, readCalls.get());
        assertFalse(recorder.isRecording());
        assertTrue(recorder.hasCaptureFailed());
        assertFalse(wavFile.exists());
    }

    @Test
    public void beginCaptureSession_zeroBytesReadWhenRecorderActive_yieldsAndTerminatesWhenStopped() throws Exception {
        File wavFile = new File(tempFolder.getRoot(), "record_active_zero.wav");
        PcmWavRecorder recorder = new PcmWavRecorder();
        AtomicInteger readCalls = new AtomicInteger(0);

        Thread recordingWorker = new Thread(() -> {
            recorder.beginCaptureSession(
                    wavFile,
                    false,
                    null,
                    new PcmWavRecorder.PcmCaptureSource() {
                        @Override
                        public int read(@NonNull byte[] buffer, int offset, int size) {
                            if (readCalls.incrementAndGet() >= 3) {
                                recorder.stop();
                            }
                            return 0;
                        }

                        @Override
                        public boolean isRecordingActive() {
                            return true;
                        }
                    },
                    false
            );
        });

        recordingWorker.start();
        recordingWorker.join(2000L);

        assertFalse(recordingWorker.isAlive());
        assertTrue(readCalls.get() >= 3);
        assertFalse(recorder.isRecording());
    }

    @Test
    public void beginCaptureSession_calledWhilePreviousSessionStoppingInFlight_returnsFalse() throws Exception {
        File wavFile1 = new File(tempFolder.getRoot(), "record_stop_in_flight1.wav");
        File wavFile2 = new File(tempFolder.getRoot(), "record_stop_in_flight2.wav");
        PcmWavRecorder recorder = new PcmWavRecorder();

        recorder.beginCaptureSession(
                wavFile1,
                false,
                null,
                new PcmWavRecorder.PcmCaptureSource() {
                    @Override
                    public int read(@NonNull byte[] buffer, int offset, int size) {
                        try {
                            Thread.sleep(100);
                        } catch (InterruptedException e) {
                            Thread.currentThread().interrupt();
                        }
                        return 0;
                    }

                    @Override
                    public boolean isRecordingActive() {
                        return true;
                    }
                },
                true
        );

        assertTrue(recorder.isRecording());

        Thread stopThread = new Thread(recorder::stop);
        stopThread.start();

        boolean startedNew = recorder.beginCaptureSession(
                wavFile2,
                false,
                null,
                new PcmWavRecorder.PcmCaptureSource() {
                    @Override
                    public int read(@NonNull byte[] buffer, int offset, int size) {
                        return 0;
                    }

                    @Override
                    public boolean isRecordingActive() {
                        return false;
                    }
                },
                false
        );

        assertFalse("New session must be rejected while previous session is stopping", startedNew);
        stopThread.join(2000L);
    }

    @Test
    public void start_calledWhilePreviousSessionStoppingInFlight_returnsFalse() throws Exception {
        File wavFile1 = new File(tempFolder.getRoot(), "record_stop_start1.wav");
        File wavFile2 = new File(tempFolder.getRoot(), "record_stop_start2.wav");
        PcmWavRecorder recorder = new PcmWavRecorder();

        recorder.beginCaptureSession(
                wavFile1,
                false,
                null,
                new PcmWavRecorder.PcmCaptureSource() {
                    @Override
                    public int read(@NonNull byte[] buffer, int offset, int size) {
                        try {
                            Thread.sleep(100);
                        } catch (InterruptedException e) {
                            Thread.currentThread().interrupt();
                        }
                        return 0;
                    }

                    @Override
                    public boolean isRecordingActive() {
                        return true;
                    }
                },
                true
        );

        assertTrue(recorder.isRecording());

        Thread stopThread = new Thread(recorder::stop);
        stopThread.start();

        boolean startedNew = recorder.start(wavFile2);

        assertFalse("New start() call must be rejected while previous session is stopping", startedNew);
        stopThread.join(2000L);
    }

    private static byte[] buildPatternPcm(int byteCount, int fillValue) {
        byte[] pcm = new byte[byteCount];
        Arrays.fill(pcm, (byte) (fillValue & 0x7F));
        return pcm;
    }
}
