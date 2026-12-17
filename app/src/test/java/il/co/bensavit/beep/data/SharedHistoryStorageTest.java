package il.co.bensavit.beep.data;

import androidx.annotation.NonNull;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.AbstractExecutorService;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

public class SharedHistoryStorageTest {

    @Rule
    public final TemporaryFolder tempFolder = new TemporaryFolder();

    @Test
    public void deleteFileWithExecutor_handlesRejectedExecutionAndPropagatesUnexpectedRuntimeExceptions() {
        File file = new File("temp.wav");
        ExecutorService shutdownExecutor = Executors.newSingleThreadExecutor();
        shutdownExecutor.shutdown();

        List<File> mainThreadFallbackDeletes = new ArrayList<>();
        SharedHistoryStorage.deleteFileWithExecutor(shutdownExecutor, file, true, mainThreadFallbackDeletes::add);
        assertTrue(mainThreadFallbackDeletes.isEmpty());

        List<File> bgThreadFallbackDeletes = new ArrayList<>();
        SharedHistoryStorage.deleteFileWithExecutor(shutdownExecutor, file, false, bgThreadFallbackDeletes::add);
        assertEquals(Collections.singletonList(file), bgThreadFallbackDeletes);

        IllegalStateException unexpected = new IllegalStateException("executor bug");
        ExecutorService failingExecutor = new AbstractExecutorService() {
            @Override
            public void shutdown() {}

            @NonNull
            @Override
            public List<Runnable> shutdownNow() {
                return Collections.emptyList();
            }

            @Override
            public boolean isShutdown() {
                return false;
            }

            @Override
            public boolean isTerminated() {
                return false;
            }

            @Override
            public boolean awaitTermination(long timeout, @NonNull TimeUnit unit) {
                return true;
            }

            @Override
            public void execute(@NonNull Runnable command) {
                throw unexpected;
            }
        };

        try {
            SharedHistoryStorage.deleteFileWithExecutor(failingExecutor, file, false, f -> fail("Should not fall back"));
            fail("Expected non-RejectedExecutionException RuntimeException to propagate");
        } catch (IllegalStateException actual) {
            assertEquals(unexpected, actual);
        }
    }

    @Test
    public void pruneOldHistoryFiles_keepsNewestFilesAndAlwaysPreservesSampleFile() throws IOException {
        File sharedDir = tempFolder.newFolder("shared");
        File sample = new File(sharedDir, SharedHistoryStorage.SAMPLE_FILE_NAME);
        assertTrue(sample.createNewFile());
        assertTrue(sample.setLastModified(1_000L));

        File oldest = new File(sharedDir, "oldest.wav");
        assertTrue(oldest.createNewFile());
        assertTrue(oldest.setLastModified(2_000L));

        File middle = new File(sharedDir, "middle.wav");
        assertTrue(middle.createNewFile());
        assertTrue(middle.setLastModified(3_000L));

        File newest = new File(sharedDir, "newest.wav");
        assertTrue(newest.createNewFile());
        assertTrue(newest.setLastModified(4_000L));

        File supportedText = new File(sharedDir, "notes.txt");
        assertTrue(supportedText.createNewFile());
        assertTrue(supportedText.setLastModified(500L));

        File unsupportedFile = new File(sharedDir, "app.exe");
        assertTrue(unsupportedFile.createNewFile());
        assertTrue(unsupportedFile.setLastModified(400L));

        SharedHistoryStorage.pruneOldHistoryFiles(sharedDir, 2);

        assertTrue("Sample file must never be pruned", sample.exists());
        assertTrue("Newest audio file must be kept", newest.exists());
        assertTrue("Second newest audio file must be kept", middle.exists());
        assertFalse("Oldest audio file beyond limit must be deleted", oldest.exists());
        assertFalse("Supported text file beyond limit must be pruned", supportedText.exists());
        assertTrue("Unsupported files must be untouched", unsupportedFile.exists());
    }

    @Test
    public void isOnMainThread_returnsFalseWhenMainLooperIsNullInUnitTests() {
        assertFalse(SharedHistoryStorage.isOnMainThread());
    }

    @Test
    public void isReadOnlyFile_identifiesSampleAndNonWritableFiles() throws IOException {
        assertFalse("Null file should not be read-only", SharedHistoryStorage.isReadOnlyFile(null));

        File nonexistentFile = new File(tempFolder.getRoot(), "nonexistent.wav");
        assertFalse("Non-existent file must not be read-only", SharedHistoryStorage.isReadOnlyFile(nonexistentFile));

        File sampleFile = new File(tempFolder.getRoot(), SharedHistoryStorage.SAMPLE_FILE_NAME);
        assertTrue("Sample file must be identified as read-only", SharedHistoryStorage.isReadOnlyFile(sampleFile));

        File writableFile = tempFolder.newFile("writable.wav");
        assertFalse("Normal writable file must not be read-only", SharedHistoryStorage.isReadOnlyFile(writableFile));

        File readOnlyFile = tempFolder.newFile("readonly.wav");
        if (readOnlyFile.setReadOnly()) {
            assertTrue("Non-writable file must be identified as read-only", SharedHistoryStorage.isReadOnlyFile(readOnlyFile));
        }
    }

    @Test
    public void historyItem_exposesReadOnlyStatus() throws IOException {
        File sampleFile = new File(tempFolder.getRoot(), SharedHistoryStorage.SAMPLE_FILE_NAME);
        HistoryItem sampleItem = new HistoryItem(sampleFile, "10 sec", System.currentTimeMillis());
        assertTrue("Sample HistoryItem should default to read-only", sampleItem.isReadOnly());

        File regularFile = tempFolder.newFile("regular.wav");
        HistoryItem regularItem = new HistoryItem(regularFile, "5 sec", System.currentTimeMillis());
        assertFalse("Regular HistoryItem should default to false", regularItem.isReadOnly());

        HistoryItem customReadOnlyItem = new HistoryItem(regularFile, "5 sec", System.currentTimeMillis(), true);
        assertTrue("Custom readOnly value should be preserved", customReadOnlyItem.isReadOnly());
    }

    @Test
    public void pruneOldHistoryFiles_prunesOldWritableFilesEvenWhenOlderReadOnlyFilesExist() throws IOException {
        File sharedDir = tempFolder.newFolder("sharedPruneTest");

        File sample = new File(sharedDir, SharedHistoryStorage.SAMPLE_FILE_NAME);
        assertTrue(sample.createNewFile());
        assertTrue(sample.setLastModified(100L));

        File oldestWritable = new File(sharedDir, "oldest_writable.wav");
        assertTrue(oldestWritable.createNewFile());
        assertTrue(oldestWritable.setLastModified(1_000L));

        File middleWritable = new File(sharedDir, "middle_writable.wav");
        assertTrue(middleWritable.createNewFile());
        assertTrue(middleWritable.setLastModified(2_000L));

        File newestWritable = new File(sharedDir, "newest_writable.wav");
        assertTrue(newestWritable.createNewFile());
        assertTrue(newestWritable.setLastModified(3_000L));

        SharedHistoryStorage.pruneOldHistoryFiles(sharedDir, 2);

        assertTrue("Sample file must be preserved", sample.exists());
        assertTrue("Newest writable file must be kept", newestWritable.exists());
        assertTrue("Second newest writable file must be kept", middleWritable.exists());
        assertFalse("Oldest writable file beyond limit must be deleted", oldestWritable.exists());
    }

    @Test
    public void emptyWritableMediaFiles_deletesAllWritableMediaTypesAndPreservesReadOnlyAndUnsupported() throws IOException {
        File sharedDir = tempFolder.newFolder("sharedEmptyTest");

        File sample = new File(sharedDir, SharedHistoryStorage.SAMPLE_FILE_NAME);
        assertTrue(sample.createNewFile());

        File writableAudio = new File(sharedDir, "recording.wav");
        assertTrue(writableAudio.createNewFile());

        File writableVideo = new File(sharedDir, "clip.mp4");
        assertTrue(writableVideo.createNewFile());

        File writableImage = new File(sharedDir, "photo.jpg");
        assertTrue(writableImage.createNewFile());

        File writableText = new File(sharedDir, "notes.txt");
        assertTrue(writableText.createNewFile());

        File unsupportedFile = new File(sharedDir, "archive.bin");
        assertTrue(unsupportedFile.createNewFile());

        File mediaNamedSubdir = new File(sharedDir, "nested.wav");
        assertTrue(mediaNamedSubdir.mkdir());

        File osReadOnly = new File(sharedDir, "locked.mp3");
        assertTrue(osReadOnly.createNewFile());
        boolean osReadOnlySupported = osReadOnly.setReadOnly() && !osReadOnly.canWrite();

        try {
            SharedHistoryStorage.EmptyResult result = SharedHistoryStorage.emptyWritableMediaFiles(sharedDir);

            assertTrue("Sample file must be preserved", sample.exists());
            assertTrue("Unsupported file must remain untouched", unsupportedFile.exists());
            assertTrue("Subdirectory matching media extension must remain untouched", mediaNamedSubdir.exists());

            assertFalse("Writable audio file must be deleted", writableAudio.exists());
            assertFalse("Writable video file must be deleted", writableVideo.exists());
            assertFalse("Writable image file must be deleted", writableImage.exists());
            assertFalse("Writable text file must be deleted", writableText.exists());

            if (osReadOnlySupported) {
                assertTrue("OS read-only media file must be preserved", osReadOnly.exists());
                assertEquals(4, result.getDeletedCount());
                assertEquals(2, result.getSkippedReadOnlyCount());
            } else {
                assertEquals(5, result.getDeletedCount());
                assertEquals(1, result.getSkippedReadOnlyCount());
            }
            assertEquals(0, result.getSkippedActiveCount());
            assertEquals(0, result.getFailedCount());
        } finally {
            if (osReadOnly.exists()) {
                boolean ignored = osReadOnly.setWritable(true);
                assertTrue(ignored || osReadOnly.canWrite());
            }
        }
    }

    @Test
    public void emptyWritableMediaFiles_skipsActiveInUseFilesAndHandlesInvalidDirs() throws IOException {
        SharedHistoryStorage.EmptyResult nullResult = SharedHistoryStorage.emptyWritableMediaFiles(null);
        assertEquals(0, nullResult.getDeletedCount());
        assertEquals(0, nullResult.getSkippedReadOnlyCount());
        assertEquals(0, nullResult.getSkippedActiveCount());
        assertEquals(0, nullResult.getFailedCount());

        File missingDir = new File(tempFolder.getRoot(), "does_not_exist");
        SharedHistoryStorage.EmptyResult missingResult = SharedHistoryStorage.emptyWritableMediaFiles(missingDir);
        assertEquals(0, missingResult.getDeletedCount());

        File sharedDir = tempFolder.newFolder("sharedActiveFilterTest");
        File activeAudio = new File(sharedDir, "transcribing.wav");
        assertTrue(activeAudio.createNewFile());
        File idleAudio = new File(sharedDir, "idle.wav");
        assertTrue(idleAudio.createNewFile());

        SharedHistoryStorage.EmptyResult result = SharedHistoryStorage.emptyWritableMediaFiles(
                sharedDir,
                file -> activeAudio.getAbsolutePath().equals(file.getAbsolutePath())
        );

        assertTrue("Actively transcribing file must be preserved", activeAudio.exists());
        assertFalse("Idle writable media file must be deleted", idleAudio.exists());
        assertEquals(1, result.getDeletedCount());
        assertEquals(1, result.getSkippedActiveCount());
        assertEquals(0, result.getFailedCount());
    }
}

