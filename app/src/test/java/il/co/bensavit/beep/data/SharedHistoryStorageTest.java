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
}
