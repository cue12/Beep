package il.co.bensavit.beep.utils;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;

public class AudioConverterTest {

    @Rule
    public TemporaryFolder folder = new TemporaryFolder();

    @Test
    public void parseWavHeader_nullFile_returnsDefaultOffsetAndZeroSize() {
        AudioConverter.WavHeaderInfo info = AudioConverter.parseWavHeader(null);
        assertNotNull(info);
        assertEquals(44, info.dataOffset);
        assertEquals(0, info.dataSize);
    }

    @Test
    public void parseWavHeader_nonExistentFile_returnsDefaultOffsetAndZeroSize() {
        File missingFile = new File(folder.getRoot(), "missing.wav");
        AudioConverter.WavHeaderInfo info = AudioConverter.parseWavHeader(missingFile);
        assertNotNull(info);
        assertEquals(44, info.dataOffset);
        assertEquals(0, info.dataSize);
    }

    @Test
    public void parseWavHeader_validWav_parsesDataOffsetAndSize() throws Exception {
        File wavFile = folder.newFile("sample.wav");
        byte[] pcmData = new byte[320]; // 10ms of 16kHz 16-bit mono PCM
        createWavFile(wavFile, 16000, (short) 1, (short) 16, pcmData);

        AudioConverter.WavHeaderInfo info = AudioConverter.parseWavHeader(wavFile);
        assertNotNull(info);
        assertEquals(44, info.dataOffset);
        assertEquals(320, info.dataSize);
    }

    @Test
    public void writeWavHeader_writesCorrect44ByteHeader() throws Exception {
        ByteArrayOutputStream baos = new ByteArrayOutputStream();
        long pcmDataSize = 640;
        AudioConverter.writeWavHeader(baos, pcmDataSize);

        byte[] header = baos.toByteArray();
        assertEquals(44, header.length);

        ByteBuffer bb = ByteBuffer.wrap(header).order(ByteOrder.LITTLE_ENDIAN);
        byte[] riff = new byte[4];
        bb.get(riff);
        assertEquals("RIFF", new String(riff, StandardCharsets.US_ASCII));

        int riffSize = bb.getInt();
        assertEquals(640 + 36, riffSize);

        byte[] wave = new byte[4];
        bb.get(wave);
        assertEquals("WAVE", new String(wave, StandardCharsets.US_ASCII));
    }

    @Test
    public void skipExactBytes_skipsRequestedBytes() throws Exception {
        byte[] inputData = new byte[]{10, 20, 30, 40, 50, 60, 70, 80};
        ByteArrayInputStream bais = new ByteArrayInputStream(inputData);

        AudioConverter.skipExactBytes(bais, 3);
        assertEquals(40, bais.read());
    }

    @Test
    public void parseWavHeader_wavWithExtraSubchunk_parsesCorrectDataOffset() throws Exception {
        File wavFile = folder.newFile("sample_extra.wav");
        byte[] pcmData = new byte[320];
        try (FileOutputStream fos = new FileOutputStream(wavFile)) {
            byte[] header = new byte[60];
            ByteBuffer bb = ByteBuffer.wrap(header).order(ByteOrder.LITTLE_ENDIAN);
            bb.put("RIFF".getBytes(StandardCharsets.US_ASCII));
            bb.putInt(52 + pcmData.length);
            bb.put("WAVE".getBytes(StandardCharsets.US_ASCII));
            bb.put("fmt ".getBytes(StandardCharsets.US_ASCII));
            bb.putInt(16);
            bb.putShort((short) 1);
            bb.putShort((short) 1);
            bb.putInt(16000);
            bb.putInt(32000);
            bb.putShort((short) 2);
            bb.putShort((short) 16);
            bb.put("JUNK".getBytes(StandardCharsets.US_ASCII));
            bb.putInt(8);
            bb.put(new byte[8]);
            bb.put("data".getBytes(StandardCharsets.US_ASCII));
            bb.putInt(pcmData.length);
            fos.write(header);
            fos.write(pcmData);
        }

        AudioConverter.WavHeaderInfo info = AudioConverter.parseWavHeader(wavFile);
        assertNotNull(info);
        assertEquals(60, info.dataOffset);
        assertEquals(320, info.dataSize);
    }

    @Test
    public void updateWavHeader_oddByteCount_alignsToEvenFrameBoundary() throws Exception {
        File wavFile = folder.newFile("test_odd.wav");
        byte[] pcmData = new byte[321];
        createWavFile(wavFile, 16000, (short) 1, (short) 16, pcmData);

        long actualPcmSize = wavFile.length() - 44;
        long alignedPcmSize = (actualPcmSize / 2L) * 2L;
        AudioConverter.updateWavHeader(wavFile, (int) alignedPcmSize);

        AudioConverter.WavHeaderInfo info = AudioConverter.parseWavHeader(wavFile);
        assertNotNull(info);
        assertEquals(320, info.dataSize);
        assertEquals(0, info.dataSize % 2);
    }

    private void createWavFile(File file, int sampleRate, short numChannels, short bitsPerSample, byte[] pcmData) throws Exception {
        try (FileOutputStream fos = new FileOutputStream(file)) {
            byte[] header = new byte[44];
            ByteBuffer bb = ByteBuffer.wrap(header).order(ByteOrder.LITTLE_ENDIAN);
            bb.put("RIFF".getBytes(StandardCharsets.US_ASCII));
            bb.putInt(36 + pcmData.length);
            bb.put("WAVE".getBytes(StandardCharsets.US_ASCII));
            bb.put("fmt ".getBytes(StandardCharsets.US_ASCII));
            bb.putInt(16);
            bb.putShort((short) 1); // PCM format
            bb.putShort(numChannels);
            bb.putInt(sampleRate);
            int byteRate = sampleRate * numChannels * (bitsPerSample / 8);
            bb.putInt(byteRate);
            short blockAlign = (short) (numChannels * (bitsPerSample / 8));
            bb.putShort(blockAlign);
            bb.putShort(bitsPerSample);
            bb.put("data".getBytes(StandardCharsets.US_ASCII));
            bb.putInt(pcmData.length);
            fos.write(header);
            fos.write(pcmData);
        }
    }
}
