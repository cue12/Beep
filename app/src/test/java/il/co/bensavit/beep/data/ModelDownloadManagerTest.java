package il.co.bensavit.beep.data;

import android.os.Handler;
import android.os.Looper;

import androidx.annotation.NonNull;
import androidx.arch.core.executor.ArchTaskExecutor;
import androidx.arch.core.executor.TaskExecutor;
import androidx.core.os.HandlerCompat;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

public class ModelDownloadManagerTest {

    private static final class TestDownloadEventListener implements ModelDownloadManager.DownloadEventListener {
        final List<String> messages = new ArrayList<>();
        int incrementCount = 0;
        int decrementCount = 0;

        @Override
        public void showUserMessage(@NonNull String message) {
            messages.add(message);
        }

        @Override
        public void incrementProgress() {
            incrementCount++;
        }

        @Override
        public void decrementProgress() {
            decrementCount++;
        }
    }

    private static final class FakeModelRepository extends ModelRepository {
        boolean cancelDownloadCalled = false;
        String resolvedModelName = null;
        String resolvedDirectUrl = null;
        String resolvedCookies = null;
        String deletedModelName = null;

        FakeModelRepository() {
            super(null);
        }

        @Override
        public void cancelDownload() {
            cancelDownloadCalled = true;
        }

        @Override
        public void onDriveUrlResolved(String modelName, String directUrl, String cookies) {
            this.resolvedModelName = modelName;
            this.resolvedDirectUrl = directUrl;
            this.resolvedCookies = cookies;
        }

        @Override
        public void deleteDownloadedModel(String modelName) {
            this.deletedModelName = modelName;
        }
    }

    @Before
    public void setUp() {
        ArchTaskExecutor.getInstance().setDelegate(new TaskExecutor() {
            @Override
            public void executeOnDiskIO(@NonNull Runnable runnable) {
                runnable.run();
            }

            @Override
            public void postToMainThread(@NonNull Runnable runnable) {
                runnable.run();
            }

            @Override
            public boolean isMainThread() {
                return true;
            }
        });
    }

    @After
    public void tearDown() {
        ArchTaskExecutor.getInstance().setDelegate(null);
    }

    @Test
    public void loadLocalModel_whenTranscriptionRunning_showsMessageAndReturns() {
        TestDownloadEventListener listener = new TestDownloadEventListener();
        FakeModelRepository repository = new FakeModelRepository();
        Handler mainHandler = HandlerCompat.createAsync(Looper.getMainLooper());

        ModelDownloadManager manager = new ModelDownloadManager(
                new android.content.ContextWrapper(null),
                repository,
                null,
                listener,
                () -> true,
                mainHandler
        );

        AtomicBoolean completed = new AtomicBoolean(false);
        manager.loadLocalModel("test-model", () -> completed.set(true));

        assertEquals(1, listener.messages.size());
        assertEquals("Cannot change model while transcription is running", listener.messages.get(0));
        assertTrue(completed.get());
    }

    @Test
    public void cancelDownload_resetsLiveDataStateAndCallsRepository() {
        TestDownloadEventListener listener = new TestDownloadEventListener();
        FakeModelRepository repository = new FakeModelRepository();
        Handler mainHandler = HandlerCompat.createAsync(Looper.getMainLooper());

        ModelDownloadManager manager = new ModelDownloadManager(
                new android.content.ContextWrapper(null),
                repository,
                null,
                listener,
                () -> false,
                mainHandler
        );

        manager.cancelDownload();

        assertEquals(Integer.valueOf(-1), manager.downloadProgress.getValue());
        assertNull(manager.downloadingModelName.getValue());
        assertNull(manager.driveConfirmationRequest.getValue());
        assertTrue(repository.cancelDownloadCalled);
    }

    @Test
    public void onDriveUrlResolved_updatesDownloadingModelNameAndDelegatesToRepository() {
        TestDownloadEventListener listener = new TestDownloadEventListener();
        FakeModelRepository repository = new FakeModelRepository();
        Handler mainHandler = HandlerCompat.createAsync(Looper.getMainLooper());

        ModelDownloadManager manager = new ModelDownloadManager(
                new android.content.ContextWrapper(null),
                repository,
                null,
                listener,
                () -> false,
                mainHandler
        );

        manager.onDriveUrlResolved("test-model", "https://example.com/file", "cookies");

        assertEquals("test-model", manager.downloadingModelName.getValue());
        assertNull(manager.driveConfirmationRequest.getValue());
        assertEquals("test-model", repository.resolvedModelName);
        assertEquals("https://example.com/file", repository.resolvedDirectUrl);
        assertEquals("cookies", repository.resolvedCookies);
    }

    @Test
    public void deleteDownloadedModel_delegatesToRepository() {
        TestDownloadEventListener listener = new TestDownloadEventListener();
        FakeModelRepository repository = new FakeModelRepository();
        Handler mainHandler = HandlerCompat.createAsync(Looper.getMainLooper());

        ModelDownloadManager manager = new ModelDownloadManager(
                new android.content.ContextWrapper(null),
                repository,
                null,
                listener,
                () -> false,
                mainHandler
        );

        manager.deleteDownloadedModel("test-model");

        assertEquals("test-model", repository.deletedModelName);
    }
}
