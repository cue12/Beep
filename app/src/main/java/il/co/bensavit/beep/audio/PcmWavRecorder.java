package il.co.bensavit.beep.audio;

import android.annotation.SuppressLint;
import android.media.AudioFormat;
import android.media.AudioRecord;
import android.media.MediaRecorder;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.util.Objects;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;

import il.co.bensavit.beep.utils.AudioConverter;
import il.co.bensavit.beep.utils.Logger;

/**
 * Direct 16kHz mono 16-bit PCM WAV audio recorder backed by {@link AudioRecord}.
 *
 * <p>Supports append-only pause/resume directly into a single WAV file without MediaCodec
 * encoding, transcoding, or background stitching.</p>
 */
public class PcmWavRecorder {

    private static final String TAG = "PcmWavRecorder";

    public static final int SAMPLE_RATE_HZ = 16000;
    public static final int BYTES_PER_SAMPLE = 2;
    public static final int BYTES_PER_SECOND = SAMPLE_RATE_HZ * BYTES_PER_SAMPLE;
    public static final int WAV_HEADER_SIZE = 44;
    static final long MAX_PCM_BYTES = ((long) (Integer.MAX_VALUE - WAV_HEADER_SIZE) / BYTES_PER_SAMPLE) * BYTES_PER_SAMPLE;

    interface PcmCaptureSource {
        int read(@NonNull byte[] buffer, int offset, int size) throws Exception;

        boolean isRecordingActive();
    }

    private final Object lifecycleLock = new Object();
    private final AtomicBoolean recording = new AtomicBoolean(false);
    private final AtomicBoolean captureFailed = new AtomicBoolean(false);
    private final AtomicLong totalPcmBytes = new AtomicLong(0L);

    @Nullable
    private AudioRecord audioRecord;
    @Nullable
    private RandomAccessFile outputRaf;
    @Nullable
    private Thread recordingThread;
    @Nullable
    private File activeFile;
    @Nullable
    private CountDownLatch stopCompletionLatch;

    public static long alignPcmByteCount(long rawBytes) {
        if (rawBytes <= 0L) {
            return 0L;
        }
        long capped = Math.min(rawBytes, MAX_PCM_BYTES);
        return (capped / BYTES_PER_SAMPLE) * BYTES_PER_SAMPLE;
    }

    public static long pcmBytesToDurationMs(long pcmBytes) {
        long aligned = alignPcmByteCount(pcmBytes);
        return (aligned * 1000L) / BYTES_PER_SECOND;
    }

    public static long getWavDurationMs(@Nullable File wavFile) {
        if (wavFile == null || !wavFile.exists() || wavFile.length() <= WAV_HEADER_SIZE) {
            return 0L;
        }
        AudioConverter.WavHeaderInfo info = AudioConverter.parseWavHeader(wavFile);
        return pcmBytesToDurationMs(info.dataSize);
    }

    static long prepareWavFileForAppend(@NonNull RandomAccessFile raf) throws IOException {
        long fileLength = raf.length();
        if (fileLength < WAV_HEADER_SIZE) {
            raf.setLength(0L);
            ByteArrayOutputStream headerBuffer = new ByteArrayOutputStream(WAV_HEADER_SIZE);
            AudioConverter.writeWavHeader(headerBuffer, 0L);
            raf.write(headerBuffer.toByteArray());
            return 0L;
        }
        long existingPcmBytes = alignPcmByteCount(fileLength - WAV_HEADER_SIZE);
        long alignedLength = WAV_HEADER_SIZE + existingPcmBytes;
        if (fileLength != alignedLength) {
            raf.setLength(alignedLength);
        }
        raf.seek(alignedLength);
        return existingPcmBytes;
    }

    static boolean finalizeWavFile(@NonNull File wavFile) throws IOException {
        if (!wavFile.exists()) {
            return false;
        }
        long fileLength = wavFile.length();
        long alignedPcmBytes = alignPcmByteCount(fileLength - WAV_HEADER_SIZE);
        if (alignedPcmBytes <= 0L) {
            if (!wavFile.delete()) {
                Logger.w(TAG, "Failed to delete empty WAV stub: " + wavFile.getName());
            }
            return false;
        }
        long expectedLength = WAV_HEADER_SIZE + alignedPcmBytes;
        if (fileLength != expectedLength) {
            try (RandomAccessFile raf = new RandomAccessFile(wavFile, "rw")) {
                raf.setLength(expectedLength);
            }
        }
        AudioConverter.updateWavHeader(wavFile, (int) alignedPcmBytes);
        return true;
    }

    public boolean isRecording() {
        return recording.get();
    }

    public boolean hasCaptureFailed() {
        return captureFailed.get();
    }

    public long getRecordedDurationMs() {
        return pcmBytesToDurationMs(totalPcmBytes.get());
    }

    @SuppressLint("MissingPermission")
    public boolean start(@NonNull File targetWavFile) {
        synchronized (lifecycleLock) {
            if (recording.get() || activeFile != null || stopCompletionLatch != null || recordingThread != null) {
                return false;
            }

            int minBufferSize = AudioRecord.getMinBufferSize(
                    SAMPLE_RATE_HZ,
                    AudioFormat.CHANNEL_IN_MONO,
                    AudioFormat.ENCODING_PCM_16BIT
            );
            if (minBufferSize <= 0) {
                Logger.e(TAG, "Invalid AudioRecord minBufferSize: " + minBufferSize);
                return false;
            }

            int rawBufferSize = Math.max(minBufferSize * 2, BYTES_PER_SECOND / 5);
            int bufferSizeInBytes = (rawBufferSize / BYTES_PER_SAMPLE) * BYTES_PER_SAMPLE;

            boolean existedBefore = targetWavFile.exists() && targetWavFile.length() > WAV_HEADER_SIZE;
            AudioRecord candidateRecord = null;
            try {
                candidateRecord = new AudioRecord(
                        MediaRecorder.AudioSource.MIC,
                        SAMPLE_RATE_HZ,
                        AudioFormat.CHANNEL_IN_MONO,
                        AudioFormat.ENCODING_PCM_16BIT,
                        bufferSizeInBytes
                );
                if (candidateRecord.getState() != AudioRecord.STATE_INITIALIZED) {
                    Logger.e(TAG, "AudioRecord failed to initialize");
                    safeReleaseRecord(candidateRecord);
                    return false;
                }

                candidateRecord.startRecording();
                if (candidateRecord.getRecordingState() != AudioRecord.RECORDSTATE_RECORDING) {
                    Logger.e(TAG, "AudioRecord did not enter RECORDSTATE_RECORDING");
                    safeStopAndReleaseRecord(candidateRecord);
                    return false;
                }

                final AudioRecord loopRecord = candidateRecord;
                return beginCaptureSession(
                        targetWavFile,
                        existedBefore,
                        candidateRecord,
                        new PcmCaptureSource() {
                            @Override
                            public int read(@NonNull byte[] buffer, int offset, int size) {
                                return loopRecord.read(buffer, offset, size);
                            }

                            @Override
                            public boolean isRecordingActive() {
                                return loopRecord.getRecordingState() == AudioRecord.RECORDSTATE_RECORDING;
                            }
                        },
                        true
                );
            } catch (Exception e) {
                Logger.e(TAG, "Failed to start PcmWavRecorder", e);
                safeStopAndReleaseRecord(candidateRecord);
                return false;
            }
        }
    }

    boolean beginCaptureSession(
            @NonNull File targetWavFile,
            boolean existedBefore,
            @Nullable AudioRecord candidateRecord,
            @NonNull PcmCaptureSource captureSource,
            boolean async
    ) {
        final RandomAccessFile loopRaf;
        synchronized (lifecycleLock) {
            if (recording.get() || activeFile != null || stopCompletionLatch != null || recordingThread != null) {
                safeStopAndReleaseRecord(candidateRecord);
                return false;
            }
            RandomAccessFile candidateRaf = null;
            try {
                candidateRaf = new RandomAccessFile(targetWavFile, "rw");
                long existingPcmBytes = prepareWavFileForAppend(candidateRaf);

                activeFile = targetWavFile;
                audioRecord = candidateRecord;
                outputRaf = candidateRaf;
                stopCompletionLatch = new CountDownLatch(1);
                totalPcmBytes.set(existingPcmBytes);
                captureFailed.set(false);
                recording.set(true);
                loopRaf = candidateRaf;

                if (async) {
                    Thread worker = new Thread(
                            () -> runCaptureLoop(captureSource, loopRaf),
                            "Beep-PcmWavRecorder"
                    );
                    worker.setDaemon(true);
                    recordingThread = worker;
                    worker.start();
                    return true;
                } else {
                    recordingThread = Thread.currentThread();
                }
            } catch (Exception e) {
                Logger.e(TAG, "Failed to start PcmWavRecorder", e);
                recording.set(false);
                activeFile = null;
                audioRecord = null;
                outputRaf = null;
                recordingThread = null;
                stopCompletionLatch = null;
                safeCloseRaf(candidateRaf);
                safeStopAndReleaseRecord(candidateRecord);
                if (!existedBefore && targetWavFile.exists() && targetWavFile.length() <= WAV_HEADER_SIZE) {
                    if (!targetWavFile.delete()) {
                        Logger.w(TAG, "Failed to clean up newly created empty WAV file after start error");
                    }
                }
                return false;
            }
        }

        runCaptureLoop(captureSource, loopRaf);
        return true;
    }

    public void stop() {
        final AudioRecord recordToStop;
        final RandomAccessFile rafToClose;
        final Thread threadToJoin;
        final File fileToFinalize;
        final CountDownLatch latchToSignal;
        final CountDownLatch latchToAwait;
        final Thread existingRecordingThread;

        synchronized (lifecycleLock) {
            if (activeFile == null && !recording.get()) {
                latchToAwait = stopCompletionLatch;
                existingRecordingThread = recordingThread;
                recordToStop = null;
                rafToClose = null;
                threadToJoin = null;
                fileToFinalize = null;
                latchToSignal = null;
            } else {
                recording.set(false);
                recordToStop = audioRecord;
                rafToClose = outputRaf;
                threadToJoin = recordingThread;
                fileToFinalize = activeFile;
                latchToSignal = stopCompletionLatch;
                latchToAwait = null;
                existingRecordingThread = null;

                audioRecord = null;
                outputRaf = null;
                activeFile = null;
            }
        }

        if (latchToSignal == null) {
            if (latchToAwait != null && existingRecordingThread != Thread.currentThread()) {
                try {
                    if (!latchToAwait.await(2000L, TimeUnit.MILLISECONDS)) {
                        Logger.w(TAG, "Timed out awaiting concurrent recorder stop completion");
                    }
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            }
            return;
        }

        try {
            if (recordToStop != null) {
                try {
                    if (recordToStop.getRecordingState() == AudioRecord.RECORDSTATE_RECORDING) {
                        recordToStop.stop();
                    }
                } catch (Exception e) {
                    Logger.w(TAG, "Failed stopping AudioRecord: " + e.getMessage());
                }
            }

            if (threadToJoin != null && threadToJoin != Thread.currentThread()) {
                try {
                    threadToJoin.join(2000L);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            }

            safeCloseRaf(rafToClose);
            safeReleaseRecord(recordToStop);

            if (fileToFinalize != null) {
                try {
                    finalizeWavFile(fileToFinalize);
                } catch (IOException e) {
                    Logger.e(TAG, "Failed finalizing WAV header for " + fileToFinalize.getName(), e);
                }
            }
        } finally {
            synchronized (lifecycleLock) {
                if (Objects.equals(stopCompletionLatch, latchToSignal)) {
                    stopCompletionLatch = null;
                    recordingThread = null;
                }
            }
            latchToSignal.countDown();
        }
    }

    private void runCaptureLoop(
            @NonNull PcmCaptureSource source,
            @NonNull RandomAccessFile raf
    ) {
        byte[] buffer = new byte[4096];
        boolean loopTerminatedAbnormally = false;
        try {
            while (recording.get()) {
                int bytesRead;
                try {
                    bytesRead = source.read(buffer, 0, buffer.length);
                } catch (Exception e) {
                    if (recording.get()) {
                        Logger.e(TAG, "Exception reading from AudioRecord", e);
                        captureFailed.set(true);
                        loopTerminatedAbnormally = true;
                    }
                    break;
                }
                if (bytesRead > 0) {
                    long currentTotal = totalPcmBytes.get();
                    long remainingCapacity = MAX_PCM_BYTES - currentTotal;
                    int bytesToWrite = (int) alignPcmByteCount(Math.min(bytesRead, remainingCapacity));
                    if (bytesToWrite > 0) {
                        try {
                            raf.write(buffer, 0, bytesToWrite);
                            totalPcmBytes.addAndGet(bytesToWrite);
                        } catch (IOException e) {
                            if (recording.get()) {
                                Logger.e(TAG, "Failed writing PCM audio to WAV file", e);
                                captureFailed.set(true);
                                loopTerminatedAbnormally = true;
                            }
                            break;
                        }
                    }
                    if (remainingCapacity <= bytesToWrite) {
                        Logger.w(TAG, "Maximum WAV recording size reached; stopping capture loop");
                        loopTerminatedAbnormally = true;
                        break;
                    }
                } else if (bytesRead == 0) {
                    if (recording.get() && !source.isRecordingActive()) {
                        Logger.e(TAG, "AudioRecord left RECORDSTATE_RECORDING unexpectedly");
                        captureFailed.set(true);
                        loopTerminatedAbnormally = true;
                        break;
                    }
                    if (!recording.get()) {
                        break;
                    }
                    try {
                        Thread.sleep(10);
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                        break;
                    }
                } else {
                    if (recording.get()) {
                        Logger.e(TAG, "AudioRecord.read returned error code: " + bytesRead);
                        captureFailed.set(true);
                        loopTerminatedAbnormally = true;
                    }
                    break;
                }
            }
        } finally {
            if (loopTerminatedAbnormally) {
                stop();
            } else {
                recording.set(false);
            }
        }
    }

    private static void safeStopAndReleaseRecord(@Nullable AudioRecord record) {
        if (record == null) {
            return;
        }
        try {
            if (record.getRecordingState() == AudioRecord.RECORDSTATE_RECORDING) {
                record.stop();
            }
        } catch (Exception ignored) {
            // Best-effort stop during recorder teardown.
        }
        safeReleaseRecord(record);
    }

    private static void safeReleaseRecord(@Nullable AudioRecord record) {
        if (record == null) {
            return;
        }
        try {
            record.release();
        } catch (Exception ignored) {
            // Best-effort release during recorder teardown.
        }
    }

    private static void safeCloseRaf(@Nullable RandomAccessFile raf) {
        if (raf == null) {
            return;
        }
        try {
            raf.close();
        } catch (Exception ignored) {
            // Best-effort close during recorder teardown.
        }
    }
}
