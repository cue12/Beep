package il.co.bensavit.beep.services.gemini;

import android.app.Application;
import android.content.Context;

import androidx.annotation.Nullable;

import com.google.ai.client.generativeai.type.RequestTimeoutException;
import com.google.ai.client.generativeai.type.ServerException;
import com.google.ai.client.generativeai.type.UnknownException;
import com.google.common.util.concurrent.Futures;
import com.google.common.util.concurrent.ListenableFuture;
import com.google.common.util.concurrent.MoreExecutors;

import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;

import java.io.File;
import java.net.SocketTimeoutException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Queue;
import java.util.Set;
import java.util.concurrent.CancellationException;
import java.util.function.Consumer;

import il.co.bensavit.beep.R;
import il.co.bensavit.beep.services.TranscriptionCallback;
import il.co.bensavit.beep.utils.FileUtils;
import il.co.bensavit.beep.utils.TaskProgressProtocol;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

@RunWith(RobolectricTestRunner.class)
@Config(application = Application.class)
public class TranscribeWithGeminiUseCaseTest {

  @Rule
  public final TemporaryFolder tempFolder = new TemporaryFolder();

  private Context context;
  private File audioFile;
  private FakeGateway gateway;
  private TranscribeWithGeminiUseCase useCase;

  @Before
  public void setUp() throws Exception {
    context = RuntimeEnvironment.getApplication();
    audioFile = tempFolder.newFile("sample.wav");
    Files.write(audioFile.toPath(), "fake-wav-bytes".getBytes(StandardCharsets.UTF_8));
    gateway = new FakeGateway();
    useCase = new TranscribeWithGeminiUseCase(
        gateway,
        MoreExecutors::newDirectExecutorService,
        Runnable::run);
  }

  @Test
  public void fileCategoryDetection_correctlyCategorizesMediaImageAndTextFiles() throws Exception {
    File wavFile = tempFolder.newFile("sample_audio.wav");
    File imageFile = tempFolder.newFile("sample_photo.jpg");
    File textFile = tempFolder.newFile("sample_text.txt");

    assertTrue(FileUtils.isAudioVideoFile(wavFile.getName()));
    assertFalse(FileUtils.isImageFile(wavFile.getName()));
    assertFalse(FileUtils.isTextFile(wavFile.getName()));

    assertTrue(FileUtils.isImageFile(imageFile.getName()));
    assertFalse(FileUtils.isAudioVideoFile(imageFile.getName()));
    assertFalse(FileUtils.isTextFile(imageFile.getName()));

    assertTrue(FileUtils.isTextFile(textFile.getName()));
    assertFalse(FileUtils.isAudioVideoFile(textFile.getName()));
    assertFalse(FileUtils.isImageFile(textFile.getName()));
  }

  @Test
  public void autoMode_onlyAttemptsSelectableModelsInVersionOrder() {
    gateway.cachedModels = Arrays.asList(
        "gemini-2.0-flash",
        "gemini-2.5-pro",
        "other-provider-flash",
        "auto",
        "gemini-2.5-flash-lite",
        "gemini-2.5-flash",
        "gemini-flash-latest"
    );
    gateway.enqueueFailure("gemini-2.5-flash", new RuntimeException("429 Too Many Requests"));
    gateway.enqueueFailure("gemini-2.5-flash-lite", new RuntimeException("503 Service Unavailable"));
    gateway.enqueueFailure("gemini-2.0-flash", new RuntimeException("{\"error\": {\"code\": 500, \"status\": \"INTERNAL\"}}"));
    gateway.enqueueSuccess("gemini-flash-latest", "Hello world");

    RecordingCallback cb = execute("auto");

    assertNull(cb.error);
    assertTrue(cb.result.contains("Hello world"));
    assertEquals(Arrays.asList(
        "gemini-2.5-flash",
        "gemini-2.5-flash-lite",
        "gemini-2.0-flash",
        "gemini-flash-latest"
    ), gateway.attemptedModels);
    assertEquals(0, gateway.fetchCount);
  }

  @Test
  public void autoMode_isCaseInsensitive() {
    gateway.cachedModels = Collections.singletonList("gemini-2.5-flash");
    gateway.enqueueSuccess("gemini-2.5-flash", "Transcript");

    RecordingCallback cb = execute("AUTO");

    assertNull(cb.error);
    assertEquals(Collections.singletonList("gemini-2.5-flash"), gateway.attemptedModels);
  }

  @Test
  public void autoMode_on404_clearsCacheAndRefreshesOnce() {
    gateway.cachedModels = Arrays.asList("gemini-3.0-flash", "gemini-2.0-flash");
    gateway.fetchedModels = Arrays.asList("gemini-2.5-flash", "gemini-2.5-pro");
    gateway.enqueueFailure("gemini-3.0-flash", new RuntimeException("{\"error\": {\"code\": 404, \"status\": \"NOT_FOUND\"}}"));
    gateway.enqueueSuccess("gemini-2.5-flash", "Recovered");

    RecordingCallback cb = execute("auto");

    assertNull(cb.error);
    assertTrue(cb.result.contains("Recovered"));
    assertEquals(1, gateway.clearCacheCount);
    assertEquals(1, gateway.fetchCount);
    assertEquals(Arrays.asList("gemini-3.0-flash", "gemini-2.5-flash"), gateway.attemptedModels);
  }

  @Test
  public void autoMode_doesNotFallbackOn400() {
    gateway.cachedModels = Arrays.asList("gemini-2.5-flash", "gemini-2.0-flash");
    gateway.enqueueFailure("gemini-2.5-flash", new RuntimeException("{\"error\": {\"code\": 400, \"message\": \"Bad request\"}}"));

    RecordingCallback cb = execute("auto");

    assertNotNull(cb.error);
    assertEquals(Collections.singletonList("gemini-2.5-flash"), gateway.attemptedModels);
    assertEquals(0, gateway.clearCacheCount);
  }

  @Test
  public void autoMode_withNoSelectableModels_reportsNoSuitableModel() {
    gateway.cachedModels = Arrays.asList("gemini-2.5-pro", "text-embedding-004");

    RecordingCallback cb = execute("auto");

    assertEquals(context.getString(R.string.error_no_suitable_model), cb.error);
    assertTrue(gateway.attemptedModels.isEmpty());
  }

  @Test
  public void explicitModel_fallsBackOnQuotaToSelectableModelsExcludingSelf() {
    gateway.cachedModels = Arrays.asList("gemini-2.5-flash", "gemini-2.5-pro", "gemini-2.0-flash");
    gateway.enqueueFailure("models/gemini-2.5-flash", new RuntimeException("429 Too Many Requests"));
    gateway.enqueueSuccess("gemini-2.0-flash", "Fallback transcript");

    RecordingCallback cb = execute("models/gemini-2.5-flash");

    assertNull(cb.error);
    assertTrue(cb.result.contains("Fallback transcript"));
    assertEquals(Arrays.asList("models/gemini-2.5-flash", "gemini-2.0-flash"), gateway.attemptedModels);
    assertEquals(0, gateway.fetchCount);
  }

  @Test
  public void explicitModel_fallsBackOn404_clearsCacheAndRefreshes() {
    gateway.cachedModels = Collections.singletonList("gemini-1.5-flash");
    gateway.fetchedModels = Arrays.asList("gemini-2.5-flash", "gemini-2.5-pro");
    gateway.enqueueFailure("gemini-1.0-pro", new RuntimeException("{\"error\": {\"code\": 404, \"status\": \"NOT_FOUND\"}}"));
    gateway.enqueueSuccess("gemini-2.5-flash", "Fresh fallback");

    RecordingCallback cb = execute("gemini-1.0-pro");

    assertNull(cb.error);
    assertTrue(cb.result.contains("Fresh fallback"));
    assertEquals(1, gateway.clearCacheCount);
    assertEquals(1, gateway.fetchCount);
    assertEquals(Arrays.asList("gemini-1.0-pro", "gemini-2.5-flash"), gateway.attemptedModels);
  }

  @Test
  public void explicitModel_doesNotFallbackOn500() {
    gateway.cachedModels = Arrays.asList("gemini-2.5-flash", "gemini-2.0-flash");
    gateway.enqueueFailure("gemini-2.5-flash", new RuntimeException("{\"error\": {\"code\": 500, \"status\": \"INTERNAL\"}}"));

    RecordingCallback cb = execute("gemini-2.5-flash");

    assertNotNull(cb.error);
    assertEquals(Collections.singletonList("gemini-2.5-flash"), gateway.attemptedModels);
  }

  @Test
  public void summaryFailure_returnsTranscriptionOnlyWithoutFallback() {
    gateway.summaryEnabled = true;
    gateway.cachedModels = Arrays.asList("gemini-2.5-flash", "gemini-2.0-flash");
    gateway.enqueueSuccess("gemini-2.5-flash", "Main transcript");
    gateway.enqueueFailure("gemini-2.5-flash", new RuntimeException("429 Too Many Requests"));

    RecordingCallback cb = execute("auto");

    assertNull(cb.error);
    assertTrue(cb.result.contains("Main transcript"));
    assertFalse(cb.result.contains("Summary"));
    assertEquals(Collections.singletonList("gemini-2.5-flash"), gateway.attemptedModels);
  }

  @Test
  public void exhaustedFallbacks_terminatesWithoutRetryingSameModel() {
    gateway.cachedModels = Arrays.asList("gemini-2.5-flash", "gemini-2.0-flash");
    gateway.enqueueFailure("gemini-2.5-flash", new RuntimeException("429 Too Many Requests"));
    gateway.enqueueFailure("gemini-2.0-flash", new RuntimeException("429 Still exhausted"));

    RecordingCallback cb = execute("auto");

    assertNotNull(cb.error);
    assertTrue(cb.error.contains("429 Still exhausted"));
    assertEquals(Arrays.asList("gemini-2.5-flash", "gemini-2.0-flash"), gateway.attemptedModels);
  }

  @Test
  public void missingFile_reportsReadErrorWithoutCallingModel() {
    gateway.cachedModels = Collections.singletonList("gemini-2.5-flash");
    File missing = new File(tempFolder.getRoot(), "does_not_exist.wav");
    RecordingCallback cb = new RecordingCallback();

    useCase.execute(missing, "test-key", "auto", cb, context, "req-missing");

    assertEquals(context.getString(R.string.error_failed_to_read_audio), cb.error);
    assertTrue(gateway.attemptedModels.isEmpty());
  }

  @Test
  public void chatSessionInitFailure_doesNotReportReadAudioError() {
    gateway.cachedModels = Collections.singletonList("gemini-2.5-flash");
    gateway.throwOnCreateSession = new IllegalStateException("SDK init boom");

    RecordingCallback cb = execute("auto");

    assertNotNull(cb.error);
    assertNotEquals(context.getString(R.string.error_failed_to_read_audio), cb.error);
    assertTrue(cb.error.contains("SDK init boom"));
  }

  @Test
  public void explicitModel_on404_whenRefreshFails_fallsBackToCachedModels() {
    gateway.cachedModels = Collections.singletonList("gemini-2.0-flash");
    gateway.fetchError = "Network down";
    gateway.enqueueFailure("gemini-1.0-pro", new RuntimeException("{\"error\": {\"code\": 404, \"status\": \"NOT_FOUND\"}}"));
    gateway.enqueueSuccess("gemini-2.0-flash", "Cached fallback");

    RecordingCallback cb = execute("gemini-1.0-pro");

    assertNull(cb.error);
    assertTrue(cb.result.contains("Cached fallback"));
    assertEquals(1, gateway.clearCacheCount);
    assertEquals(1, gateway.fetchCount);
    assertEquals(Arrays.asList("gemini-1.0-pro", "gemini-2.0-flash"), gateway.attemptedModels);
  }

  @Test
  public void autoMode_on404_whenRefreshFails_fallsBackToRemainingCachedModels() {
    gateway.cachedModels = Arrays.asList("gemini-3.0-flash", "gemini-2.0-flash");
    gateway.fetchError = "Network down";
    gateway.enqueueFailure("gemini-3.0-flash", new RuntimeException("{\"error\": {\"code\": 404}}"));
    gateway.enqueueSuccess("gemini-2.0-flash", "Recovered from cache");

    RecordingCallback cb = execute("auto");

    assertNull(cb.error);
    assertTrue(cb.result.contains("Recovered from cache"));
    assertEquals(1, gateway.clearCacheCount);
    assertEquals(1, gateway.fetchCount);
    assertEquals(Arrays.asList("gemini-3.0-flash", "gemini-2.0-flash"), gateway.attemptedModels);
  }

  @Test
  public void autoMode_second404AfterFreshFetch_doesNotReclearCacheOrRefetch() {
    gateway.cachedModels = Collections.singletonList("gemini-3.0-flash");
    gateway.fetchedModels = Arrays.asList("gemini-2.5-flash", "gemini-2.0-flash");
    gateway.enqueueFailure("gemini-3.0-flash", new RuntimeException("{\"error\": {\"code\": 404}}"));
    gateway.enqueueFailure("gemini-2.5-flash", new RuntimeException("{\"error\": {\"code\": 404}}"));
    gateway.enqueueSuccess("gemini-2.0-flash", "Third model succeeded");

    RecordingCallback cb = execute("auto");

    assertNull(cb.error);
    assertTrue(cb.result.contains("Third model succeeded"));
    assertEquals(1, gateway.clearCacheCount);
    assertEquals(1, gateway.fetchCount);
    assertEquals(Arrays.asList("gemini-3.0-flash", "gemini-2.5-flash", "gemini-2.0-flash"), gateway.attemptedModels);
  }

  @Test
  public void autoMode_initialFetchFailureOrEmpty_reportsFetchingErrorOnMainExecutor() {
    List<Runnable> mainTasks = new ArrayList<>();
    TranscribeWithGeminiUseCase queuedUseCase = new TranscribeWithGeminiUseCase(
        gateway,
        MoreExecutors::newDirectExecutorService,
        mainTasks::add);

    gateway.fetchError = "Unauthorized";
    RecordingCallback errCb = new RecordingCallback();
    queuedUseCase.execute(audioFile, "test-key", "auto", errCb, context, "req-fetch-err");
    assertNull(errCb.error);
    mainTasks.forEach(Runnable::run);
    assertEquals(context.getString(R.string.error_fetching_models, "Unauthorized"), errCb.error);

    mainTasks.clear();
    gateway.fetchError = null;
    gateway.fetchedModels = Collections.emptyList();
    RecordingCallback emptyCb = new RecordingCallback();
    queuedUseCase.execute(audioFile, "test-key", "auto", emptyCb, context, "req-fetch-empty");
    assertNull(emptyCb.error);
    mainTasks.forEach(Runnable::run);
    assertEquals(context.getString(R.string.error_fetching_models, "No models found"), emptyCb.error);
  }

  @Test
  public void autoMode_deduplicatesCaseVariantModels() {
    gateway.cachedModels = Arrays.asList("gemini-2.5-flash", "GEMINI-2.5-FLASH", "gemini-2.0-flash");
    gateway.enqueueFailure("gemini-2.5-flash", new RuntimeException("429 Too Many Requests"));
    gateway.enqueueSuccess("gemini-2.0-flash", "Done");

    RecordingCallback cb = execute("auto");

    assertNull(cb.error);
    assertEquals(Arrays.asList("gemini-2.5-flash", "gemini-2.0-flash"), gateway.attemptedModels);
  }

  @Test
  public void cancelledRequest_reportsCancellationWithoutCallingModel() {
    gateway.cachedModels = Collections.singletonList("gemini-2.5-flash");
    String requestId = "req-cancelled-" + System.nanoTime();
    GeminiRequestManager.RequestHandle handle = GeminiRequestManager.INSTANCE.getOrStartRequest(requestId);
    GeminiRequestManager.INSTANCE.addCancellationCallback(handle, () -> {});
    GeminiRequestManager.INSTANCE.stopCurrentTranscription();

    RecordingCallback cb = new RecordingCallback();
    useCase.execute(audioFile, "test-key", "auto", cb, context, requestId);

    assertEquals(context.getString(R.string.transcription_cancelled), cb.error);
    assertTrue(gateway.attemptedModels.isEmpty());
  }

  @Test
  public void includeSummaryOverride_overridesGlobalGatewaySettingIndependentOfGlobalChanges() {
    // Global gateway says summaryEnabled = true, but task config explicitly disables summary
    gateway.summaryEnabled = true;
    gateway.cachedModels = Collections.singletonList("gemini-2.5-flash");
    gateway.enqueueSuccess("gemini-2.5-flash", "Raw transcript only");

    RecordingCallback noSummaryCb = new RecordingCallback();
    useCase.execute(audioFile, "task-key-1", "gemini-2.5-flash", Boolean.FALSE, noSummaryCb, context, "req-nosum-" + System.nanoTime());

    assertNull(noSummaryCb.error);
    assertNotNull(noSummaryCb.result);
    assertTrue(noSummaryCb.result.contains("Raw transcript only"));
    assertFalse("Turn 2 summary must not run when includeSummaryOverride is false", noSummaryCb.result.contains("Summary"));

    // Global gateway says summaryEnabled = false, but task config explicitly enables summary
    gateway.summaryEnabled = false;
    gateway.enqueueSuccess("gemini-2.5-flash", "Transcript body");
    gateway.enqueueSuccess("gemini-2.5-flash", "Key takeaways");

    RecordingCallback withSummaryCb = new RecordingCallback();
    useCase.execute(audioFile, "task-key-2", "gemini-2.5-flash", Boolean.TRUE, withSummaryCb, context, "req-sum-" + System.nanoTime());

    assertNull(withSummaryCb.error);
    assertNotNull(withSummaryCb.result);
    assertTrue(withSummaryCb.result.contains("Transcript body"));
    assertTrue("Turn 2 summary must run when includeSummaryOverride is true", withSummaryCb.result.contains("Key takeaways"));
  }

  @Test
  public void autoMode_emitsStructuredStagesFallbackReasonsTurn2SummaryAndTaskLogs() {
    gateway.summaryEnabled = true;
    gateway.fetchedModels = Arrays.asList(
        "gemini-2.5-flash",
        "gemini-2.5-flash-lite",
        "gemini-2.0-flash"
    );
    gateway.enqueueFailure("gemini-2.5-flash", new RuntimeException("429 Too Many Requests"));
    gateway.enqueueFailure("gemini-2.5-flash-lite", new RuntimeException("503 Service Unavailable"));
    gateway.enqueueSuccess("gemini-2.0-flash", "Final transcript");
    gateway.enqueueSuccess("gemini-2.0-flash", "Concise summary");

    RecordingCallback cb = execute("auto");

    assertNull(cb.error);
    assertTrue(cb.result.contains("Final transcript"));
    assertTrue(cb.result.contains("Concise summary"));

    // Cold fetch progress emitted before first model selection
    assertTrue(cb.progressMessages.contains(
        TaskProgressProtocol.FETCHING_MODELS_PREFIX + context.getString(R.string.fetching_models)));
    assertTrue(cb.progressMessages.contains("MODEL_SELECTED:gemini-2.5-flash"));
    assertTrue(cb.progressMessages.contains("GEMINI_STAGE:1/3|" + context.getString(R.string.gemini_stage_transcribing_step)));
    assertTrue(cb.progressMessages.contains("MODEL_SELECTED:gemini-2.5-flash-lite|2/3"));
    assertTrue(cb.progressMessages.stream().anyMatch(
        m -> m.startsWith("GEMINI_STAGE:2/3|") && m.contains("quota")));
    assertTrue(cb.progressMessages.contains("MODEL_SELECTED:gemini-2.0-flash|3/3"));
    assertTrue(cb.progressMessages.stream().anyMatch(
        m -> m.startsWith("GEMINI_STAGE:3/3|") && m.contains("busy")));
    assertTrue(cb.progressMessages.contains(
        "GEMINI_STAGE:1/1|" + context.getString(R.string.gemini_stage_generating_summary)));

    // Per-task diagnostic logs emitted for failures
    assertTrue(cb.logMessages.stream().anyMatch(l -> l.contains("gemini-2.5-flash") && l.contains("QUOTA_OR_RATE_LIMIT")));
    assertTrue(cb.logMessages.stream().anyMatch(l -> l.contains("gemini-2.5-flash-lite") && l.contains("SERVER_ERROR")));

    // Cooldown tracking recorded failures and success
    assertTrue(gateway.recordedFailures.contains("gemini-2.5-flash"));
    assertTrue(gateway.recordedFailures.contains("gemini-2.5-flash-lite"));
    assertTrue(gateway.recordedSuccesses.contains("gemini-2.0-flash"));
  }

  @Test
  public void autoMode_capsFallbackAttemptsAtMaxLimitAndDeprioritizesCooledDownModels() {
    gateway.cachedModels = Arrays.asList(
        "gemini-3.5-flash",
        "gemini-3.0-flash",
        "gemini-2.5-flash",
        "gemini-2.5-flash-lite",
        "gemini-2.0-flash",
        "gemini-2.0-flash-lite",
        "gemini-1.5-flash"
    );
    gateway.cooledDownModels.add("gemini-3.5-flash");
    for (String m : gateway.cachedModels) {
      gateway.enqueueFailure(m, new RuntimeException("429 Too Many Requests"));
    }

    RecordingCallback cb = execute("auto");

    assertNotNull(cb.error);
    assertEquals(TranscribeWithGeminiUseCase.MAX_AUTO_MODEL_ATTEMPTS, gateway.attemptedModels.size());
    assertEquals("gemini-3.0-flash", gateway.attemptedModels.get(0));
    assertFalse("Cooled-down top model should be deprioritized past the 5-attempt cap when 6 healthy models exist",
        gateway.attemptedModels.contains("gemini-3.5-flash"));
    assertEquals(
        Collections.nCopies(TranscribeWithGeminiUseCase.MAX_AUTO_MODEL_ATTEMPTS, GeminiApiClient.PER_ATTEMPT_TIMEOUT_MS),
        gateway.recordedTimeouts);
  }

  @Test
  public void explicitMode_skipsPerAttemptTimeoutAndDeprioritizesSameFamilyAliasesOnFallback() {
    gateway.cachedModels = Arrays.asList(
        "gemini-2.5-flash",
        "gemini-2.5-flash-latest",
        "gemini-2.5-flash-lite",
        "gemini-2.0-flash"
    );
    gateway.enqueueFailure("gemini-2.5-flash", new RuntimeException("429 Too Many Requests"));
    gateway.enqueueSuccess("gemini-2.5-flash-lite", "Recovered on distinct family");

    RecordingCallback cb = execute("gemini-2.5-flash");

    assertNull(cb.error);
    assertTrue(cb.result.contains("Recovered on distinct family"));
    assertEquals(Arrays.asList("gemini-2.5-flash", "gemini-2.5-flash-lite"), gateway.attemptedModels);
    assertEquals(Collections.nCopies(2, null), gateway.recordedTimeouts);
  }

  @Test
  public void autoMode_timeoutWrappingCancellationOrSocketTimeout_fallsBackInsteadOfCancelling() {
    gateway.cachedModels = Arrays.asList(
        "gemini-2.5-flash",
        "gemini-2.5-flash-lite",
        "gemini-2.0-flash"
    );
    gateway.enqueueFailure(
        "gemini-2.5-flash",
        new RequestTimeoutException("Timed out", new CancellationException("Ktor request timeout")));
    gateway.enqueueFailure(
        "gemini-2.5-flash-lite",
        new UnknownException("Something unexpected happened.", new SocketTimeoutException("Read timed out")));
    gateway.enqueueSuccess("gemini-2.0-flash", "Recovered after timeouts");

    RecordingCallback cb = execute("auto");

    assertNull("Timeout must trigger fallback rather than cancelling", cb.error);
    assertNotNull(cb.result);
    assertTrue(cb.result.contains("Recovered after timeouts"));
    assertEquals(Arrays.asList("gemini-2.5-flash", "gemini-2.5-flash-lite", "gemini-2.0-flash"), gateway.attemptedModels);
    assertTrue(cb.progressMessages.stream().anyMatch(m -> m.startsWith("GEMINI_STAGE:2/3|") && m.contains("timed out")));
  }

  @Test
  public void explicitMode_404OnPreviewAlias_fallsBackDirectlyToHealthyGaSibling() {
    gateway.fetchedModels = Arrays.asList(
        "gemini-2.5-flash",
        "gemini-2.5-flash-lite",
        "gemini-2.0-flash"
    );
    gateway.enqueueFailure(
        "gemini-2.5-flash-preview-05-20",
        new RuntimeException("{\"error\": {\"code\": 404, \"status\": \"NOT_FOUND\"}}"));
    gateway.enqueueSuccess("gemini-2.5-flash", "Recovered on healthy GA sibling");

    RecordingCallback cb = execute("gemini-2.5-flash-preview-05-20");

    assertNull(cb.error);
    assertTrue(cb.result.contains("Recovered on healthy GA sibling"));
    assertEquals(Arrays.asList("gemini-2.5-flash-preview-05-20", "gemini-2.5-flash"), gateway.attemptedModels);
  }

  @Test
  public void autoMode_404OnFinalBudgetedAttempt_clearsCacheWithoutRemoteFetchOrFetchingProgress() {
    gateway.cachedModels = Arrays.asList(
        "gemini-3.0-flash",
        "gemini-2.5-flash",
        "gemini-2.5-flash-lite",
        "gemini-2.0-flash",
        "gemini-1.5-flash"
    );
    gateway.enqueueFailure("gemini-3.0-flash", new RuntimeException("429 Too Many Requests"));
    gateway.enqueueFailure("gemini-2.5-flash", new RuntimeException("429 Too Many Requests"));
    gateway.enqueueFailure("gemini-2.5-flash-lite", new RuntimeException("429 Too Many Requests"));
    gateway.enqueueFailure("gemini-2.0-flash", new RuntimeException("429 Too Many Requests"));
    gateway.enqueueFailure("gemini-1.5-flash", new RuntimeException("{\"error\": {\"code\": 404, \"status\": \"NOT_FOUND\"}}"));

    RecordingCallback cb = execute("auto");

    assertNotNull(cb.error);
    assertEquals(TranscribeWithGeminiUseCase.MAX_AUTO_MODEL_ATTEMPTS, gateway.attemptedModels.size());
    assertEquals("Stale model cache should still be cleared on 404", 1, gateway.clearCacheCount);
    assertEquals("Remote fetch must be skipped when attempt budget is already exhausted", 0, gateway.fetchCount);
    assertFalse("Fetching models progress must not flash when attempt budget is exhausted",
        cb.progressMessages.stream().anyMatch(m ->
            m.startsWith(TaskProgressProtocol.FETCHING_MODELS_PREFIX)
                || m.equals(context.getString(R.string.fetching_models))));
  }

  @Test
  public void autoMode_404CooledPreviewAlias_doesNotDemoteHealthyGaSibling() {
    gateway.cachedModels = Arrays.asList(
        "gemini-2.5-flash",
        "gemini-2.5-flash-preview-05-20",
        "gemini-2.5-flash-lite",
        "gemini-2.0-flash"
    );
    gateway.cooledDownModels.add("gemini-2.5-flash-preview-05-20");
    gateway.nonFamilyBlockedModels.add("gemini-2.5-flash-preview-05-20");
    gateway.enqueueSuccess("gemini-2.5-flash", "Healthy GA selected first");

    RecordingCallback cb = execute("auto");

    assertNull(cb.error);
    assertTrue(cb.result.contains("Healthy GA selected first"));
    assertEquals(Collections.singletonList("gemini-2.5-flash"), gateway.attemptedModels);
  }

  @Test
  public void htmlAndHttpErrors_arePreservedInTaskLogsAcrossFallbackNonRetryableAndSummaryPaths() {
    String longCss = "*{margin:0;padding:0}"
        + "body{font-family:arial,sans-serif;background:#ffffff;color:#222222;padding:30px;margin:20px;line-height:1.5}"
        + "div.header{border:1px solid #eeeeee;box-shadow:0 2px 4px rgba(0,0,0,0.1);padding:16px}";
    String html502 = "Unexpected Response:\n<!DOCTYPE html><html lang=en><head>"
        + "<meta charset=utf-8><style>" + longCss + "</style>"
        + "<title>Error 502 (Server Error)!!1</title></head>"
        + "<body><p><b>502.</b> That's an error. Temporary backend failure.</p></body></html>"
        + " kotlinx.serialization.json.internal.JsonDecodingException: Unexpected token";
    String html503Summary = "Unexpected Response:\n<!DOCTYPE html><html><head>"
        + "<style>" + longCss + "</style>"
        + "<title>Error 503 (Service Unavailable)</title></head>"
        + "<body><p>Summary backend temporarily overloaded.</p></body></html>";

    gateway.summaryEnabled = true;
    gateway.cachedModels = Arrays.asList("gemini-2.5-flash", "gemini-2.0-flash");
    gateway.enqueueFailure("gemini-2.5-flash", new ServerException(html502, null));
    gateway.enqueueSuccess("gemini-2.0-flash", "Recovered transcript");
    gateway.enqueueFailure("gemini-2.0-flash", new ServerException(html503Summary, null));

    RecordingCallback cb = execute("auto");

    assertNull(cb.error);
    assertTrue(cb.result.contains("Recovered transcript"));
    assertTrue("Task log must preserve 502 HTML error title/body from failed attempt: " + cb.logMessages,
        cb.logMessages.stream().anyMatch(l ->
            l.contains("gemini-2.5-flash")
                && l.contains("HTTP 502")
                && l.contains("Error 502 (Server Error)!!1")
                && l.contains("Temporary backend failure.")));
    assertTrue("Task log must preserve 503 HTML error from summary phase: " + cb.logMessages,
        cb.logMessages.stream().anyMatch(l ->
            l.contains("Summary generation failed")
                && l.contains("HTTP 503")
                && l.contains("Summary backend temporarily overloaded.")));

    // Verify non-retryable HTML 403 error is logged cleanly to both task log and final error
    String html403 = "Unexpected Response:\n<!DOCTYPE html><html><head>"
        + "<style>body{font-weight:500;padding:404px}" + longCss + "</style>"
        + "<title>Error 403 (Forbidden)!!1</title></head>"
        + "<body><p><b>403.</b> Access forbidden for this API key.</p></body></html>";
    gateway.summaryEnabled = false;
    gateway.cachedModels = Collections.singletonList("gemini-2.5-flash");
    gateway.enqueueFailure("gemini-2.5-flash", new ServerException(html403, null));

    RecordingCallback forbiddenCb = execute("gemini-2.5-flash");

    assertNotNull(forbiddenCb.error);
    assertTrue("Final error should contain clean 403 HTML error: " + forbiddenCb.error,
        forbiddenCb.error.contains("HTTP 403") && forbiddenCb.error.contains("Access forbidden"));
    assertFalse("Final error must not dump raw HTML tags: " + forbiddenCb.error,
        forbiddenCb.error.contains("<!DOCTYPE"));
    assertTrue("Task log must contain non-retryable 403 HTML error: " + forbiddenCb.logMessages,
        forbiddenCb.logMessages.stream().anyMatch(l ->
            l.contains("Non-retryable error")
                && l.contains("HTTP 403")
                && l.contains("Access forbidden for this API key.")));
  }

  @Test
  public void wrappedCauseAndModelDiscoveryHtmlError_areRecordedInTaskLogs() {
    // 1. Wrapped SocketTimeoutException inside UnknownException must show root cause in task log
    gateway.cachedModels = Arrays.asList("gemini-2.5-flash", "gemini-2.0-flash");
    gateway.enqueueFailure(
        "gemini-2.5-flash",
        new UnknownException("Something unexpected happened.", new SocketTimeoutException("Read timed out")));
    gateway.enqueueSuccess("gemini-2.0-flash", "Transcript after timeout");

    RecordingCallback timeoutCb = execute("auto");

    assertNull(timeoutCb.error);
    assertTrue("Task log must preserve wrapped SocketTimeoutException cause: " + timeoutCb.logMessages,
        timeoutCb.logMessages.stream().anyMatch(l ->
            l.contains("SocketTimeoutException: Read timed out")));

    // 2. Initial model discovery failing with an HTML error page must log cleaned HTML error
    gateway.cachedModels = Collections.emptyList();
    gateway.fetchError = "<!DOCTYPE html><html><head><title>Error 504 (Gateway Timeout)</title></head>"
        + "<body><p>Upstream timed out.</p></body></html>";

    RecordingCallback fetchCb = execute("auto");

    assertNotNull(fetchCb.error);
    assertTrue(fetchCb.error.contains("HTTP 504"));
    assertTrue(fetchCb.error.contains("Upstream timed out."));
    assertTrue("Task log must record model discovery HTML error: " + fetchCb.logMessages,
        fetchCb.logMessages.stream().anyMatch(l ->
            l.contains("Model discovery failed")
                && l.contains("HTTP 504")
                && l.contains("Upstream timed out.")));

    // 3. Formatted HTTP error containing decoded <html> literal must survive model discovery error handling
    gateway.cachedModels = Collections.emptyList();
    gateway.fetchError = GeminiApiClient.formatHttpErrorMessage(
        "<html><body><p>Expected JSON, got &lt;html&gt; document</p></body></html>", 502);

    RecordingCallback decodedTagCb = execute("auto");

    assertNotNull(decodedTagCb.error);
    assertTrue("Formatted HTTP error with decoded <html> must preserve status and prefix: " + decodedTagCb.error,
        decodedTagCb.error.contains("HTTP 502: Expected JSON, got <html> document"));
    assertTrue("Task log must preserve formatted HTTP error with decoded <html>: " + decodedTagCb.logMessages,
        decodedTagCb.logMessages.stream().anyMatch(l ->
            l.contains("Model discovery failed: HTTP 502: Expected JSON, got <html> document")));
  }

  private RecordingCallback execute(String selectedModel) {
    RecordingCallback cb = new RecordingCallback();
    useCase.execute(audioFile, "test-key", selectedModel, cb, context, "req-" + System.nanoTime());
    return cb;
  }

  private static final class RecordingCallback implements TranscriptionCallback {
    String result;
    String error;
    final List<String> progressMessages = new ArrayList<>();
    final List<String> logMessages = new ArrayList<>();

    @Override
    public void onProgress(String message) {
      progressMessages.add(message);
    }

    @Override
    public void onLog(String message) {
      logMessages.add(message);
    }

    @Override
    public void onSuccess(String result) {
      this.result = result;
    }

    @Override
    public void onError(String error) {
      this.error = error;
    }
  }

  private static final class FakeGateway implements TranscribeWithGeminiUseCase.GeminiGateway {
    List<String> cachedModels = Collections.emptyList();
    List<String> fetchedModels = Collections.emptyList();
    String fetchError = null;
    boolean summaryEnabled = false;
    RuntimeException throwOnCreateSession = null;
    int fetchCount = 0;
    int clearCacheCount = 0;
    final List<String> attemptedModels = new ArrayList<>();
    final List<Long> recordedTimeouts = new ArrayList<>();
    final Set<String> cooledDownModels = new LinkedHashSet<>();
    final Set<String> nonFamilyBlockedModels = new LinkedHashSet<>();
    final List<String> recordedFailures = new ArrayList<>();
    final List<String> recordedSuccesses = new ArrayList<>();
    private final Map<String, Queue<ListenableFuture<String>>> responses = new HashMap<>();

    void enqueueSuccess(String modelId, String text) {
      responses.computeIfAbsent(modelId, k -> new ArrayDeque<>()).add(Futures.immediateFuture(text));
    }

    void enqueueFailure(String modelId, Throwable t) {
      responses.computeIfAbsent(modelId, k -> new ArrayDeque<>()).add(Futures.immediateFailedFuture(t));
    }

    @Override
    public List<String> getCachedModels(String apiKey) {
      return cachedModels;
    }

    @Override
    public void clearModelCache(String apiKey) {
      clearCacheCount++;
      cachedModels = Collections.emptyList();
    }

    @Override
    public void fetchGeminiModels(
        String apiKey,
        GeminiRequestManager.RequestHandle requestHandle,
        Consumer<List<String>> onSuccess,
        Consumer<String> onError
    ) {
      fetchCount++;
      if (fetchError != null) {
        onError.accept(fetchError);
      } else {
        cachedModels = fetchedModels;
        onSuccess.accept(fetchedModels);
      }
    }

    @Override
    public TranscribeWithGeminiUseCase.ChatSession createChatSession(
        String modelId,
        String apiKey,
        @Nullable Long requestTimeoutMs
    ) {
      attemptedModels.add(modelId);
      recordedTimeouts.add(requestTimeoutMs);
      if (throwOnCreateSession != null) {
        throw throwOnCreateSession;
      }
      return content -> {
        Queue<ListenableFuture<String>> queue = responses.get(modelId);
        if (queue == null || queue.isEmpty()) {
          return Futures.immediateFailedFuture(new AssertionError("No stubbed response for " + modelId));
        }
        return queue.poll();
      };
    }

    @Override
    public boolean isSummaryEnabled() {
      return summaryEnabled;
    }

    @Override
    public String getPrompt(Context context, TranscribeWithGeminiUseCase.PromptType type) {
      return "prompt-" + type.name();
    }

    @Override
    public boolean isModelInCooldown(String apiKey, String modelId) {
      return cooledDownModels.contains(modelId);
    }

    @Override
    public boolean isFamilyCooldownActive(String apiKey, String modelId) {
      return cooledDownModels.contains(modelId) && !nonFamilyBlockedModels.contains(modelId);
    }

    @Override
    public void recordModelFailure(
        String apiKey,
        String modelId,
        GeminiModelFallbackPolicy.FallbackReason reason
    ) {
      recordedFailures.add(modelId);
    }

    @Override
    public void recordModelSuccess(String apiKey, String modelId) {
      recordedSuccesses.add(modelId);
    }
  }
}
