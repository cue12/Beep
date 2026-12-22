package il.co.bensavit.beep.data;

import android.app.Application;
import android.net.Uri;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

@RunWith(RobolectricTestRunner.class)
@Config(application = Application.class)
public class ModelRepositoryTest {

    private Application app;

    @Before
    public void setUp() {
        app = RuntimeEnvironment.getApplication();
    }

    @Test
    public void resolveFileNameFromUri_sanitizesAndEnsuresBinExtension() {
        Uri uriWithExt = Uri.parse("content://com.android.providers.downloads.documents/document/raw%3A%2Fstorage%2Femulated%2F0%2FDownload%2Fmy_custom_model.bin");
        String resolvedWithExt = ModelRepository.resolveFileNameFromUri(app, uriWithExt);
        assertEquals("my_custom_model.bin", resolvedWithExt);

        Uri uriWithoutExt = Uri.parse("content://com.android.providers.downloads.documents/document/raw%3A%2Fstorage%2Femulated%2F0%2FDownload%2Fcustom_model");
        String resolvedWithoutExt = ModelRepository.resolveFileNameFromUri(app, uriWithoutExt);
        assertEquals("custom_model.bin", resolvedWithoutExt);

        Uri nullUri = null;
        String resolvedNull = ModelRepository.resolveFileNameFromUri(app, nullUri);
        assertEquals("imported_model.bin", resolvedNull);
    }

    @Test
    public void loadLocalModel_whenDeferredInitAndFileDoesNotExist_failsVerification() throws Exception {
        ModelRepository repository = new ModelRepository(app);
        AtomicBoolean successResult = new AtomicBoolean(true);
        AtomicBoolean errorResult = new AtomicBoolean(false);
        CountDownLatch latch = new CountDownLatch(1);

        repository.loadLocalModel("non_existent_model.bin", false, new ModelRepository.ModelLoadCallback() {
            @Override
            public void onProgress(int progress) {}

            @Override
            public void onDownloadStarted(String modelName) {}

            @Override
            public void onDownloadFinished() {}

            @Override
            public void onError(String modelName, boolean isDownloadError, boolean alreadyExists) {
                errorResult.set(true);
            }

            @Override
            public void onSuccess(String modelName) {}

            @Override
            public void onComplete(boolean success) {
                successResult.set(success);
                latch.countDown();
            }

            @Override
            public void onComplete() {}
        });

        assertTrue("Callback should complete within timeout", latch.await(5, TimeUnit.SECONDS));
        assertFalse("loadLocalModel with deferred native init must fail when model file does not exist", successResult.get());
        assertTrue("onError must be called when model file does not exist", errorResult.get());
    }

    @Test
    public void remoteModelCatalog_containsLargeV3TurboWithMatchingSha() {
        assertTrue(ModelRepository.isModelAvailable("large-v3-turbo-q5_0.bin"));
        assertEquals("e050f7970618a659205450ad97eb95a18d69c9ee", ModelRepository.getExpectedSHA("large-v3-turbo-q5_0.bin"));
    }
}
