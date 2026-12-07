package il.co.bensavit.beep.utils;

import android.media.MediaCodec;
import android.media.MediaExtractor;
import android.media.MediaFormat;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.io.BufferedOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.RandomAccessFile;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.ShortBuffer;
import java.util.Arrays;

/**
 * MediaCodec & MediaExtractor audio decoding pipeline converting compressed audio to 16kHz mono PCM WAV format.
 *
 * <p><b>Architecture Metadata:</b></p>
 * <ul>
 *   <li><b>Threading Model:</b> Background Thread - Executes heavy audio decoding off main thread</li>
 *   <li><b>Singleton / Scope:</b> N/A (Utility Class)</li>
 *   <li><b>Architectural Role:</b> Utility / MediaCodec Audio Converter</li>
 *   <li><b>Statefulness:</b> Stateful during active conversion execution</li>
 * </ul>
 */
public class AudioConverter {
    private static final String TAG = "AudioConverter";
    private static final int TARGET_SAMPLE_RATE = 16000;

    public static File convertToWav(File inputFile, File outputFile) throws IOException {
        Logger.d(TAG, "Converting " + inputFile.getName() + " to WAV...");
        
        MediaExtractor extractor = new MediaExtractor();
        MediaCodec decoder = null;
        int totalBytesWritten = 0;
        boolean success = false;

        try {
            extractor.setDataSource(inputFile.getAbsolutePath());

            int trackIndex = findAudioTrack(extractor);
            if (trackIndex < 0) {
                throw new IOException("No audio track found in file");
            }

            extractor.selectTrack(trackIndex);
            MediaFormat inputFormat = extractor.getTrackFormat(trackIndex);
            if (!inputFormat.containsKey(MediaFormat.KEY_SAMPLE_RATE) || !inputFormat.containsKey(MediaFormat.KEY_CHANNEL_COUNT)) {
                throw new IOException("Invalid audio format: missing sample rate or channel count in audio track");
            }
            int inputSampleRate = inputFormat.getInteger(MediaFormat.KEY_SAMPLE_RATE);
            int inputChannels = inputFormat.getInteger(MediaFormat.KEY_CHANNEL_COUNT);
            if (inputSampleRate <= 0 || inputChannels <= 0) {
                throw new IOException("Invalid audio format: sampleRate=" + inputSampleRate + ", channels=" + inputChannels);
            }

            Logger.d(TAG, "Source: " + inputSampleRate + "Hz, " + inputChannels + " channels");

            String mimeType = inputFormat.getString(MediaFormat.KEY_MIME);
            if (mimeType == null) {
                throw new IOException("Mime type not found in audio track");
            }

            try (BufferedOutputStream bos = new BufferedOutputStream(new FileOutputStream(outputFile))) {
                writeWavHeaderPlaceholder(bos);

                try {
                    decoder = MediaCodec.createDecoderByType(mimeType);
                    decoder.configure(inputFormat, null, null, 0);
                    decoder.start();
                } catch (Exception e) {
                    throw new IOException("MediaCodec decoder error: Failed to initialize decoder for " + mimeType + ". Codec resources may be busy or unavailable.", e);
                }

                StatefulAudioProcessor audioProcessor = new StatefulAudioProcessor(inputSampleRate, inputChannels);
                MediaCodec.BufferInfo info = new MediaCodec.BufferInfo();
                boolean isExtractorDone = false;
                boolean isDecoderDone = false;

                do {
                    if (!isExtractorDone) {
                        int inputBufferIndex = decoder.dequeueInputBuffer(10000);
                        if (inputBufferIndex >= 0) {
                            ByteBuffer inputBuffer = decoder.getInputBuffer(inputBufferIndex);
                            if (inputBuffer != null) {
                                int chunkSize = extractor.readSampleData(inputBuffer, 0);
                                if (chunkSize < 0) {
                                    decoder.queueInputBuffer(inputBufferIndex, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM);
                                    isExtractorDone = true;
                                } else {
                                    decoder.queueInputBuffer(inputBufferIndex, 0, chunkSize, extractor.getSampleTime(), 0);
                                    extractor.advance();
                                }
                            }
                        }
                    }

                    int outputBufferIndex = decoder.dequeueOutputBuffer(info, 10000);
                    if (outputBufferIndex == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                        MediaFormat newFormat = decoder.getOutputFormat();
                        int newSampleRate = newFormat.containsKey(MediaFormat.KEY_SAMPLE_RATE) ? newFormat.getInteger(MediaFormat.KEY_SAMPLE_RATE) : inputSampleRate;
                        int newChannels = newFormat.containsKey(MediaFormat.KEY_CHANNEL_COUNT) ? newFormat.getInteger(MediaFormat.KEY_CHANNEL_COUNT) : inputChannels;
                        if (newSampleRate > 0 && newChannels > 0) {
                            Logger.d(TAG, "Decoder format changed: " + newSampleRate + "Hz, " + newChannels + " channels");
                            short[] flushedChunk = audioProcessor.flush();
                            if (flushedChunk.length > 0) {
                                byte[] bytes = new byte[flushedChunk.length * 2];
                                ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer().put(flushedChunk);
                                bos.write(bytes);
                                totalBytesWritten += bytes.length;
                            }
                            audioProcessor = new StatefulAudioProcessor(newSampleRate, newChannels);
                        }
                    } else if (outputBufferIndex >= 0) {
                        ByteBuffer outputBuffer = decoder.getOutputBuffer(outputBufferIndex);
                        if (outputBuffer != null) {
                            outputBuffer.position(info.offset);
                            outputBuffer.limit(info.offset + info.size);
                            ShortBuffer shortBuffer = outputBuffer.order(ByteOrder.LITTLE_ENDIAN).asShortBuffer();
                            
                            short[] chunk = new short[shortBuffer.remaining()];
                            shortBuffer.get(chunk);
                            
                            // Process chunk statefully: Mono and Resample
                            short[] processedChunk = audioProcessor.process(chunk);
                            if (processedChunk.length > 0) {
                                byte[] bytes = new byte[processedChunk.length * 2];
                                ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer().put(processedChunk);
                                bos.write(bytes);
                                totalBytesWritten += bytes.length;
                            }
                        }
                        decoder.releaseOutputBuffer(outputBufferIndex, false);
                        if ((info.flags & MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) {
                            isDecoderDone = true;
                        }
                    }
                } while (!isDecoderDone);

                short[] flushedChunk = audioProcessor.flush();
                if (flushedChunk.length > 0) {
                    byte[] bytes = new byte[flushedChunk.length * 2];
                    ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer().put(flushedChunk);
                    bos.write(bytes);
                    totalBytesWritten += bytes.length;
                }

                bos.flush();
            }

            updateWavHeader(outputFile, totalBytesWritten);
            success = true;
        } finally {
            if (decoder != null) {
                try {
                    decoder.stop();
                } catch (Exception ignored) {}
                try {
                    decoder.release();
                } catch (Exception ignored) {}
            }
            try {
                extractor.release();
            } catch (Exception ignored) {}

            if (!success && outputFile != null && outputFile.exists()) {
                boolean deleted = outputFile.delete();
                if (!deleted) {
                    Logger.w(TAG, "Failed to delete incomplete target file: " + outputFile.getAbsolutePath());
                }
            }
        }

        Logger.d(TAG, "Conversion complete: " + outputFile.getAbsolutePath() + " (size: " + outputFile.length() + " bytes)");
        return outputFile;
    }

    private static int findAudioTrack(MediaExtractor extractor) {
        int trackCount = extractor.getTrackCount();
        if (trackCount <= 0) return -1;
        int i = 0;
        do {
            MediaFormat format = extractor.getTrackFormat(i);
            String mime = format.getString(MediaFormat.KEY_MIME);
            if (mime != null && mime.startsWith("audio/")) {
                return i;
            }
            i++;
        } while (i < trackCount);
        return -1;
    }

    private static class StatefulAudioProcessor {
        private final int sampleRate;
        private final int channels;
        private short[] leftoverSamples = new short[0];
        private double sourceIndex = 0.0;
        private short lastSample = 0;
        private boolean hasLastSample = false;

        StatefulAudioProcessor(int sampleRate, int channels) {
            this.sampleRate = sampleRate;
            this.channels = channels;
        }

        short[] process(short[] input) {
            // 1. Downmix to mono if needed
            short[] mono;
            if (channels > 1) {
                short[] fullInput;
                if (leftoverSamples.length > 0) {
                    fullInput = new short[leftoverSamples.length + input.length];
                    System.arraycopy(leftoverSamples, 0, fullInput, 0, leftoverSamples.length);
                    System.arraycopy(input, 0, fullInput, leftoverSamples.length, input.length);
                } else {
                    fullInput = input;
                }

                int usableFrames = fullInput.length / channels;
                int usableShorts = usableFrames * channels;
                int leftoverCount = fullInput.length - usableShorts;

                if (leftoverCount > 0) {
                    leftoverSamples = new short[leftoverCount];
                    System.arraycopy(fullInput, usableShorts, leftoverSamples, 0, leftoverCount);
                } else {
                    leftoverSamples = new short[0];
                }

                mono = new short[usableFrames];
                for (int i = 0; i < usableFrames; i++) {
                    int sum = 0;
                    for (int c = 0; c < channels; c++) {
                        sum += fullInput[i * channels + c];
                    }
                    mono[i] = (short) (sum / channels);
                }
            } else {
                mono = input;
            }

            if (mono.length == 0) {
                return new short[0];
            }

            return resampleMono(mono);
        }

        private short[] resampleMono(short[] mono) {
            if (mono.length == 0 && !hasLastSample) {
                return new short[0];
            }

            // 2. Resample to 16kHz if needed (Linear interpolation)
            if (sampleRate == TARGET_SAMPLE_RATE) {
                return mono;
            }

            short[] buf;
            if (mono.length == 0) {
                // Flush call: duplicate lastSample so linear interpolation can finish
                buf = new short[] { lastSample, lastSample };
            } else if (hasLastSample) {
                buf = new short[mono.length + 1];
                buf[0] = lastSample;
                System.arraycopy(mono, 0, buf, 1, mono.length);
            } else {
                buf = new short[mono.length];
                System.arraycopy(mono, 0, buf, 0, mono.length);
            }

            if (mono.length > 0) {
                lastSample = mono[mono.length - 1];
                hasLastSample = true;
            }

            if (sourceIndex >= buf.length - 1) {
                sourceIndex -= (buf.length - 1);
                return new short[0];
            }

            double ratio = (double) sampleRate / TARGET_SAMPLE_RATE;
            int maxOutputLength = (int) Math.ceil((buf.length - 1 - sourceIndex) / ratio) + 2;

            short[] output = new short[maxOutputLength];
            int outIdx = 0;

            while (sourceIndex < buf.length - 1) {
                int index1 = (int) Math.floor(sourceIndex);
                int index2 = Math.min(index1 + 1, buf.length - 1);
                double weight = sourceIndex - index1;

                output[outIdx++] = (short) ((1.0 - weight) * buf[index1] + weight * buf[index2]);
                sourceIndex += ratio;
            }

            sourceIndex -= (buf.length - 1);

            return (outIdx == output.length) ? output : Arrays.copyOf(output, outIdx);
        }

        short[] flush() {
            leftoverSamples = new short[0];

            if (sampleRate == TARGET_SAMPLE_RATE) {
                hasLastSample = false;
                lastSample = 0;
                sourceIndex = 0.0;
                return new short[0];
            }

            short[] monoTail = new short[0];
            short[] resampledTail = resampleMono(monoTail);

            hasLastSample = false;
            lastSample = 0;
            sourceIndex = 0.0;

            return resampledTail;
        }
    }

    private static void writeWavHeaderPlaceholder(BufferedOutputStream bos) throws IOException {
        byte[] header = new byte[44];
        ByteBuffer buffer = ByteBuffer.wrap(header);
        buffer.order(ByteOrder.LITTLE_ENDIAN);

        buffer.put((byte) 'R'); buffer.put((byte) 'I'); buffer.put((byte) 'F'); buffer.put((byte) 'F');
        buffer.putInt(0); // Placeholder for RIFF chunk size
        buffer.put((byte) 'W'); buffer.put((byte) 'A'); buffer.put((byte) 'V'); buffer.put((byte) 'E');
        buffer.put((byte) 'f'); buffer.put((byte) 'm'); buffer.put((byte) 't'); buffer.put((byte) ' ');
        buffer.putInt(16); // Subchunk1Size for PCM
        buffer.putShort((short) 1); // AudioFormat (1 = PCM)
        buffer.putShort((short) 1); // NumChannels (1 = Mono)
        buffer.putInt(TARGET_SAMPLE_RATE); // SampleRate (16000)
        buffer.putInt(TARGET_SAMPLE_RATE * 2); // ByteRate (32000)
        buffer.putShort((short) 2); // BlockAlign (2)
        buffer.putShort((short) 16); // BitsPerSample (16)
        buffer.put((byte) 'd'); buffer.put((byte) 'a'); buffer.put((byte) 't'); buffer.put((byte) 'a');
        buffer.putInt(0); // Placeholder for data subchunk size

        bos.write(header);
    }

    static void updateWavHeader(File file, int totalBytesWritten) throws IOException {
        try (RandomAccessFile raf = new RandomAccessFile(file, "rw")) {
            raf.seek(4);
            byte[] riffSize = new byte[4];
            ByteBuffer.wrap(riffSize).order(ByteOrder.LITTLE_ENDIAN).putInt(totalBytesWritten + 36);
            raf.write(riffSize);

            raf.seek(40);
            byte[] dataSize = new byte[4];
            ByteBuffer.wrap(dataSize).order(ByteOrder.LITTLE_ENDIAN).putInt(totalBytesWritten);
            raf.write(dataSize);
        }
    }

    public static class WavHeaderInfo {
        public final long dataOffset;
        public final long dataSize;

        public WavHeaderInfo(long dataOffset, long dataSize) {
            this.dataOffset = dataOffset;
            this.dataSize = dataSize;
        }
    }

    public static WavHeaderInfo parseWavHeader(File wavFile) {
        if (wavFile == null || !wavFile.exists()) {
            return new WavHeaderInfo(44, 0);
        }
        long fileSize = wavFile.length();
        if (fileSize < 12) {
            return new WavHeaderInfo(44, Math.max(0, fileSize - 44));
        }

        try (FileInputStream fis = new FileInputStream(wavFile)) {
            byte[] header = new byte[12];
            if (fis.read(header) < 12) {
                return new WavHeaderInfo(44, Math.max(0, fileSize - 44));
            }

            if (header[0] != 'R' || header[1] != 'I' || header[2] != 'F' || header[3] != 'F' ||
                header[8] != 'W' || header[9] != 'A' || header[10] != 'V' || header[11] != 'E') {
                return new WavHeaderInfo(44, Math.max(0, fileSize - 44));
            }

            long currentOffset = 12;
            byte[] chunkHeader = new byte[8];
            while (currentOffset + 8 <= fileSize) {
                int read = fis.read(chunkHeader);
                if (read < 8) break;

                long chunkSize = ((long) (chunkHeader[4] & 0xFF)) |
                                (((long) (chunkHeader[5] & 0xFF)) << 8) |
                                (((long) (chunkHeader[6] & 0xFF)) << 16) |
                                (((long) (chunkHeader[7] & 0xFF)) << 24);

                if (chunkHeader[0] == 'd' && chunkHeader[1] == 'a' && chunkHeader[2] == 't' && chunkHeader[3] == 'a') {
                    long dataOffset = currentOffset + 8;
                    long actualDataSize = Math.min(chunkSize, fileSize - dataOffset);
                    return new WavHeaderInfo(dataOffset, Math.max(0, actualDataSize));
                }

                long paddedSize = (chunkSize % 2 != 0) ? chunkSize + 1 : chunkSize;
                skipExactBytes(fis, paddedSize);
                currentOffset += 8 + paddedSize;
            }
        } catch (Exception e) {
            Logger.w(TAG, "Failed to parse WAV subchunks, falling back to 44-byte header: " + e.getMessage());
        }
        return new WavHeaderInfo(44, Math.max(0, fileSize - 44));
    }

    public static File stitchAudioFiles(@Nullable File prefixFile, long prefixCutoffMs, @NonNull File newSegmentFile, @NonNull File cacheDir) {
        File newSegmentWav = null;
        File prefixWav = null;
        File resultWav = null;
        try {
            newSegmentWav = new File(cacheDir, "temp_seg_" + System.currentTimeMillis() + ".wav");
            convertToWav(newSegmentFile, newSegmentWav);

            WavHeaderInfo newSegmentHeader = parseWavHeader(newSegmentWav);
            long newPcmSize = newSegmentHeader.dataSize;

            long prefixPcmSize = 0;
            WavHeaderInfo prefixHeader = null;
            if (prefixFile != null && prefixFile.exists() && prefixFile.length() > 44 && prefixCutoffMs > 0) {
                prefixWav = new File(cacheDir, "temp_prefix_" + System.currentTimeMillis() + ".wav");
                convertToWav(prefixFile, prefixWav);
                prefixHeader = parseWavHeader(prefixWav);

                long calculatedBytes = prefixCutoffMs * 32L;
                prefixPcmSize = Math.min(prefixHeader.dataSize, Math.max(0L, calculatedBytes));
                prefixPcmSize = (prefixPcmSize / 2L) * 2L; // Align to 16-bit PCM frame boundary (2 bytes)
            }

            long totalPcmSize = prefixPcmSize + newPcmSize;

            resultWav = new File(cacheDir, "record_" + System.currentTimeMillis() + ".wav");

            try (FileOutputStream fos = new FileOutputStream(resultWav)) {
                writeWavHeader(fos, totalPcmSize);

                if (prefixWav != null && prefixPcmSize > 0 && prefixHeader != null) {
                    try (FileInputStream fis = new FileInputStream(prefixWav)) {
                        skipExactBytes(fis, prefixHeader.dataOffset);
                        streamPcmData(fis, fos, prefixPcmSize);
                    }
                }

                try (FileInputStream fis = new FileInputStream(newSegmentWav)) {
                    skipExactBytes(fis, newSegmentHeader.dataOffset);
                    streamPcmData(fis, fos, newPcmSize);
                }
            }

            long actualPcmSize = resultWav.length() - 44;
            if (actualPcmSize >= 0 && actualPcmSize != totalPcmSize) {
                actualPcmSize = (actualPcmSize / 2L) * 2L;
                updateWavHeader(resultWav, (int) Math.min(Integer.MAX_VALUE, actualPcmSize));
            }

            return resultWav;
        } catch (Exception e) {
            Logger.e(TAG, "Failed to stitch audio files", e);
            if (resultWav != null && resultWav.exists()) {
                if (!resultWav.delete()) {
                    Logger.w(TAG, "Failed to delete incomplete resultWav");
                }
            }
            return null;
        } finally {
            if (newSegmentWav != null && newSegmentWav.exists()) {
                if (!newSegmentWav.delete()) {
                    Logger.w(TAG, "Failed to delete temp newSegmentWav");
                }
            }
            if (prefixWav != null && prefixWav.exists()) {
                if (!prefixWav.delete()) {
                    Logger.w(TAG, "Failed to delete temp prefixWav");
                }
            }
        }
    }

    public static void writeWavHeader(OutputStream out, long pcmDataSize) throws IOException {
        long totalDataLen = pcmDataSize + 36;
        ByteBuffer buffer = ByteBuffer.allocate(44);
        buffer.order(ByteOrder.LITTLE_ENDIAN);

        buffer.put((byte) 'R'); buffer.put((byte) 'I'); buffer.put((byte) 'F'); buffer.put((byte) 'F');
        buffer.putInt((int) Math.min(Integer.MAX_VALUE, totalDataLen));
        buffer.put((byte) 'W'); buffer.put((byte) 'A'); buffer.put((byte) 'V'); buffer.put((byte) 'E');
        buffer.put((byte) 'f'); buffer.put((byte) 'm'); buffer.put((byte) 't'); buffer.put((byte) ' ');
        buffer.putInt(16);
        buffer.putShort((short) 1);
        buffer.putShort((short) 1);
        buffer.putInt(16000);
        buffer.putInt(32000);
        buffer.putShort((short) 2);
        buffer.putShort((short) 16);
        buffer.put((byte) 'd'); buffer.put((byte) 'a'); buffer.put((byte) 't'); buffer.put((byte) 'a');
        buffer.putInt((int) Math.min(Integer.MAX_VALUE, pcmDataSize));

        out.write(buffer.array());
    }

    public static void skipExactBytes(InputStream in, long bytesToSkip) throws IOException {
        long remaining = bytesToSkip;
        while (remaining > 0) {
            long skipped = in.skip(remaining);
            if (skipped <= 0) {
                if (in.read() == -1) break;
                remaining--;
            } else {
                remaining -= skipped;
            }
        }
    }

    public static void streamPcmData(InputStream in, OutputStream out, long maxBytes) throws IOException {
        byte[] buffer = new byte[8192];
        long remaining = maxBytes;
        while (remaining > 0) {
            int readLen = (int) Math.min(buffer.length, remaining);
            int bytesRead = in.read(buffer, 0, readLen);
            if (bytesRead == -1) break;
            out.write(buffer, 0, bytesRead);
            remaining -= bytesRead;
        }
    }
}
