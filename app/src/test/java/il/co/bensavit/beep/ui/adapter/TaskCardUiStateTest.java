package il.co.bensavit.beep.ui.adapter;

import android.content.Context;
import android.content.ContextWrapper;
import android.content.res.Resources;

import androidx.annotation.NonNull;

import org.junit.Test;

import java.io.File;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import il.co.bensavit.beep.R;
import il.co.bensavit.beep.data.TaskEntry;
import il.co.bensavit.beep.data.TaskStatus;
import il.co.bensavit.beep.utils.TaskProgressProtocol;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertNotSame;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

public class TaskCardUiStateTest {

    @Test
    public void progressParser_parsesModelSelectedPercentageAndPlainText() {
        TaskProgress initial = TaskProgressParser.parse(null, null, null);
        assertTrue(initial.isIndeterminate());
        assertNull(initial.message);
        assertNull(initial.selectedModelId);
        assertFalse(initial.isModelSelectedStatus);

        TaskProgress modelSelected = TaskProgressParser.parse(initial, "MODEL_SELECTED:gemini-2.5-flash", null);
        assertTrue(modelSelected.isIndeterminate());
        assertTrue(modelSelected.isModelSelectedStatus);
        assertEquals("gemini-2.5-flash", modelSelected.selectedModelId);

        TaskProgress percent = TaskProgressParser.parse(modelSelected, "45.6%", null);
        assertFalse(percent.isIndeterminate());
        assertEquals(46, percent.percent);
        assertFalse(percent.isModelSelectedStatus);
        assertEquals("gemini-2.5-flash", percent.selectedModelId);

        TaskProgress clamped = TaskProgressParser.parse(percent, "150%", null);
        assertEquals(100, clamped.percent);

        TaskProgress plainMsg = TaskProgressParser.parse(percent, "Generating summary...", null);
        assertTrue(plainMsg.isIndeterminate());
        assertEquals("Generating summary...", plainMsg.message);
        assertEquals("gemini-2.5-flash", plainMsg.selectedModelId);

        TaskProgress paddedPercent = TaskProgressParser.parse(modelSelected, " 45.6% ", null);
        assertFalse(paddedPercent.isIndeterminate());
        assertEquals(46, paddedPercent.percent);
        assertNull(paddedPercent.message);

        TaskProgress paddedPlain = TaskProgressParser.parse(percent, "  Plain progress  ", null);
        assertTrue(paddedPlain.isIndeterminate());
        assertEquals("Plain progress", paddedPlain.message);
        assertEquals("gemini-2.5-flash", paddedPlain.selectedModelId);

        TaskProgress whitespaceWithoutPrevious = TaskProgressParser.parse(null, "   ", null);
        assertTrue(whitespaceWithoutPrevious.isIndeterminate());
        assertNull(whitespaceWithoutPrevious.message);

        TaskProgress fallbackWithPrevious = new TaskProgress(
                "Retrying...", TaskProgress.INDETERMINATE_PERCENT, "gemini-2.5-flash-lite", false, 2, 4, true, false);
        TaskProgress whitespaceWithPrevious = TaskProgressParser.parse(fallbackWithPrevious, "   ", null);
        assertEquals(fallbackWithPrevious, whitespaceWithPrevious);

        TaskProgress paddedFetching = TaskProgressParser.parse(
                fallbackWithPrevious, " " + TaskProgressProtocol.FETCHING_MODELS_TOKEN + " ", "gemini-retired-flash");
        assertTrue(paddedFetching.isFetchingModels);
        assertFalse(paddedFetching.isFallbackAttempt);
        assertNull(paddedFetching.message);

        TaskProgress paddedModelSelected = TaskProgressParser.parse(
                initial, " MODEL_SELECTED:gemini-2.5-flash ", null);
        assertTrue(paddedModelSelected.isIndeterminate());
        assertTrue(paddedModelSelected.isModelSelectedStatus);
        assertEquals("gemini-2.5-flash", paddedModelSelected.selectedModelId);
        assertNull(paddedModelSelected.message);

        TaskProgress paddedGeminiStage = TaskProgressParser.parse(
                paddedModelSelected, " GEMINI_STAGE:2/4|Retrying... ", "gemini-2.5-flash-lite");
        assertTrue(paddedGeminiStage.isIndeterminate());
        assertEquals("Retrying...", paddedGeminiStage.message);
        assertEquals(2, paddedGeminiStage.attemptIndex);
        assertEquals(4, paddedGeminiStage.totalAttempts);
        assertTrue(paddedGeminiStage.isFallbackAttempt);
        assertEquals("gemini-2.5-flash-lite", paddedGeminiStage.selectedModelId);

        TaskProgress paddedFetchingWithMsg = TaskProgressParser.parse(
                fallbackWithPrevious, " " + TaskProgressProtocol.FETCHING_MODELS_PREFIX + "Fetching online models... ", "gemini-retired-flash");
        assertTrue(paddedFetchingWithMsg.isFetchingModels);
        assertFalse(paddedFetchingWithMsg.isFallbackAttempt);
        assertEquals("Fetching online models...", paddedFetchingWithMsg.message);

        TaskProgress paddedFallbackSelected = TaskProgressParser.parse(
                paddedGeminiStage, " MODEL_SELECTED:gemini-2.0-flash|3/4 ", null);
        assertEquals("gemini-2.0-flash", paddedFallbackSelected.selectedModelId);
        assertEquals(3, paddedFallbackSelected.attemptIndex);
        assertEquals(4, paddedFallbackSelected.totalAttempts);
        assertTrue(paddedFallbackSelected.isFallbackAttempt);
        assertFalse(paddedFallbackSelected.isModelSelectedStatus);
        assertEquals("Retrying...", paddedFallbackSelected.message);

        TaskProgress blankModelNameWithPrevious = TaskProgressParser.parse(fallbackWithPrevious, "   ", "   ");
        assertEquals(fallbackWithPrevious, blankModelNameWithPrevious);

        TaskProgress paddedModelName = TaskProgressParser.parse(fallbackWithPrevious, "   ", "  gemini-2.5-flash-lite  ");
        assertEquals("gemini-2.5-flash-lite", paddedModelName.selectedModelId);
        TaskProgress sameModelAfterPadded = TaskProgressParser.parse(
                paddedModelName, "MODEL_SELECTED:gemini-2.5-flash-lite", null);
        assertEquals(2, sameModelAfterPadded.attemptIndex);
        assertEquals(4, sameModelAfterPadded.totalAttempts);
        assertTrue(sameModelAfterPadded.isFallbackAttempt);
    }

    @Test
    public void runningStatusText_usesPreparationFallbackAndPreservesLiveMessages() {
        @SuppressWarnings("deprecation")
        Resources fakeResources = new Resources(null, null, null) {
            @NonNull
            @Override
            public String getString(int id) {
                if (id == R.string.transcription_starting) return "Preparing transcription...";
                if (id == R.string.transcribing_progress) return "Transcribing...";
                return "";
            }

            @NonNull
            @Override
            public String getString(int id, Object... formatArgs) {
                if (id == R.string.model_subtitle) return "Using " + formatArgs[0];
                return getString(id);
            }
        };
        Context fakeContext = new ContextWrapper(null) {
            @Override
            public Resources getResources() {
                return fakeResources;
            }
        };

        TaskEntry entry = new TaskEntry(
                new File("/tmp/running.wav"), "k1", TaskStatus.RUNNING, null, null, 0,
                true, true, "gemini-2.5-flash", 1000L
        );

        TaskCardUiState fallback = TaskCardUiStateMapper.mapSingle(
                entry, Collections.emptyMap(), "gemini-2.5-flash"
        );
        assertEquals(
                "Preparing transcription...",
                TranscriptionTaskViewHolder.formatRunningStatusText(fakeContext, fallback)
        );

        TaskCardUiState liveMessage = TaskCardUiStateMapper.mapSingle(
                entry,
                Collections.singletonMap("k1", new TaskProgress("Generating summary...", -1, null, false)),
                "gemini-2.5-flash"
        );
        assertEquals(
                "Generating summary...",
                TranscriptionTaskViewHolder.formatRunningStatusText(fakeContext, liveMessage)
        );
    }

    @Test
    public void resultParser_parsesStructuredJsonWithEscapesAndExtraFields() {
        String json = "{\"meta\":{\"v\":1},\"Summary\":\"Line 1\\n\\\"Quoted\\\" \\u05E9\\u05DC\\u05D5\\u05DD\",\"Transcription\":\"Full text here\"}";
        TaskResultParser.ParsedTaskResult parsed = TaskResultParser.parse(json);

        assertTrue(parsed.isStructured);
        assertTrue(parsed.hasSummary());
        assertTrue(parsed.hasTranscription());
        assertEquals("Line 1\n\"Quoted\" שלום", parsed.summaryText);
        assertEquals("Full text here", parsed.transcriptionText);
        assertEquals("Full text here", parsed.getPrimaryText());
    }

    @Test
    public void resultParser_fallsBackToPlainTextForNonJsonOrEmptyStructuredJson() {
        TaskResultParser.ParsedTaskResult plain = TaskResultParser.parse("Hello world");
        assertFalse(plain.isStructured);
        assertEquals("Hello world", plain.plainResultText);
        assertEquals("Hello world", plain.getPrimaryText());

        TaskResultParser.ParsedTaskResult emptyJson = TaskResultParser.parse("{\"Summary\":\"\",\"Transcription\":\"\"}");
        assertFalse(emptyJson.isStructured);
        assertEquals("{\"Summary\":\"\",\"Transcription\":\"\"}", emptyJson.plainResultText);

        TaskResultParser.ParsedTaskResult malformed = TaskResultParser.parse("{\"Summary\":\"unterminated");
        assertFalse(malformed.isStructured);
        assertEquals("{\"Summary\":\"unterminated", malformed.plainResultText);
    }

    @Test
    public void mapper_sortsNewestAndOldestFirstAndIgnoresWorkIdChanges() {
        TaskEntry older = new TaskEntry(
                new File("/tmp/older.wav"), "k1", TaskStatus.RUNNING, null, null, 0, true, true, "ggml-base.bin", 1000L
        );
        TaskEntry newer = new TaskEntry(
                new File("/tmp/newer.wav"), "k2", TaskStatus.SUCCEEDED, "Done", "work-2", 2500L, true, true, "ggml-base.bin", 2000L
        );

        List<TaskCardUiState> newestFirst = TaskCardUiStateMapper.mapSortedList(
                Arrays.asList(older, newer), true, Collections.emptyMap(), "ggml-base.bin"
        );
        assertEquals("k2", newestFirst.get(0).taskKey);
        assertEquals("k1", newestFirst.get(1).taskKey);

        List<TaskCardUiState> oldestFirst = TaskCardUiStateMapper.mapSortedList(
                Arrays.asList(older, newer), false, Collections.emptyMap(), "ggml-base.bin"
        );
        assertEquals("k1", oldestFirst.get(0).taskKey);
        assertEquals("k2", oldestFirst.get(1).taskKey);

        // Changing only workId must produce an equal UI state (zero DiffUtil flicker)
        TaskEntry olderWithWorkId = new TaskEntry(older);
        olderWithWorkId.workId = "new-uuid-123";
        TaskCardUiState before = TaskCardUiStateMapper.mapSingle(older, Collections.emptyMap(), "ggml-base.bin");
        TaskCardUiState after = TaskCardUiStateMapper.mapSingle(olderWithWorkId, Collections.emptyMap(), "ggml-base.bin");
        assertEquals(before, after);
    }

    @Test
    public void mapper_appliesTransientProgressOnlyToRunningTasksAndClassifiesPayloads() {
        TaskEntry running = new TaskEntry(
                new File("/tmp/a.wav"), "k1", TaskStatus.RUNNING, null, "w1", 0, true, true, null, 1000L
        );
        Map<String, TaskProgress> progress1 = new HashMap<>();
        progress1.put("k1", new TaskProgress(null, 20, "gemini-2.5-flash", false));
        Map<String, TaskProgress> progress2 = new HashMap<>();
        progress2.put("k1", new TaskProgress(null, 65, "gemini-2.5-flash", false));

        TaskCardUiState state1 = TaskCardUiStateMapper.mapSingle(running, progress1, "auto");
        TaskCardUiState state2 = TaskCardUiStateMapper.mapSingle(running, progress2, "auto");
        assertEquals(20, state1.progress.percent);
        assertEquals(65, state2.progress.percent);
        assertEquals("gemini-2.5-flash", state1.resolvedModelName);
        assertEquals(
                TaskCardUiStateMapper.PAYLOAD_PROGRESS_CHANGED,
                TaskCardUiStateMapper.resolveChangePayload(state1, state2)
        );

        // Completed task ignores stale progress map entries
        TaskEntry succeeded = new TaskEntry(
                new File("/tmp/a.wav"), "k1", TaskStatus.SUCCEEDED, "Final text", "w1", 3200L, true, true, "gemini-2.5-flash", 1000L
        );
        TaskCardUiState completedExpanded = TaskCardUiStateMapper.mapSingle(succeeded, progress2, "auto");
        assertEquals(TaskProgress.starting(), completedExpanded.progress);
        assertEquals(
                TaskCardUiStateMapper.PAYLOAD_CONTENT_CHANGED,
                TaskCardUiStateMapper.resolveChangePayload(state2, completedExpanded)
        );

        // Expansion toggle produces PAYLOAD_EXPANSION_CHANGED
        TaskEntry collapsed = new TaskEntry(succeeded);
        collapsed.isSummaryExpanded = false;
        collapsed.isTranscriptionExpanded = false;
        TaskCardUiState completedCollapsed = TaskCardUiStateMapper.mapSingle(collapsed, Collections.emptyMap(), "auto");
        assertEquals(
                TaskCardUiStateMapper.PAYLOAD_EXPANSION_CHANGED,
                TaskCardUiStateMapper.resolveChangePayload(completedExpanded, completedCollapsed)
        );
    }

    @Test
    public void formatTerminalStatusText_emptySucceededResult_displaysCompletedNotFailure() {
        @SuppressWarnings("deprecation")
        Resources fakeResources = new Resources(null, null, null) {
            @NonNull
            @Override
            public String getString(int id) {
                if (id == R.string.transcription_cancelled) return "Cancelled";
                if (id == R.string.error_transcription_failed) return "Transcription failed";
                if (id == R.string.error_low_memory) return "Low memory";
                if (id == R.string.gemini_auto) return "Auto";
                return "";
            }

            @NonNull
            @Override
            public String getString(int id, Object... formatArgs) {
                if (id == R.string.transcription_complete) {
                    return "Complete (" + formatArgs[0] + ")";
                }
                return getString(id);
            }
        };
        Context fakeContext = new ContextWrapper(null) {
            @Override
            public Resources getResources() {
                return fakeResources;
            }
        };

        TaskEntry silentSuccessEntry = new TaskEntry(
                new File("/tmp/silence.wav"), "k_silent", TaskStatus.SUCCEEDED, "", "w1", 900L, true, true, "ggml-base.bin", 1000L
        );
        TaskCardUiState silentSuccess = TaskCardUiStateMapper.mapSingle(silentSuccessEntry, Collections.emptyMap(), "ggml-base.bin");
        assertFalse(silentSuccess.hasSucceededResult());
        assertEquals("Complete (Base)", TranscriptionTaskViewHolder.formatTerminalStatusText(fakeContext, silentSuccess));

        TaskEntry failedEntry = new TaskEntry(
                new File("/tmp/fail.wav"), "k_fail", TaskStatus.FAILED, "", "w2", 500L, true, true, "ggml-base.bin", 1000L
        );
        TaskCardUiState failedState = TaskCardUiStateMapper.mapSingle(failedEntry, Collections.emptyMap(), "ggml-base.bin");
        assertEquals("Transcription failed", TranscriptionTaskViewHolder.formatTerminalStatusText(fakeContext, failedState));
    }

    @Test
    public void mapper_nonSucceededTasksNeverEmitExpansionPayloadAndNormalizeExpansionFlags() {
        for (TaskStatus status : Arrays.asList(TaskStatus.RUNNING, TaskStatus.FAILED, TaskStatus.CANCELLED)) {
            TaskEntry expanded = new TaskEntry(
                    new File("/tmp/non_succeeded.wav"), "k1", status, status == TaskStatus.FAILED ? "Boom" : null, "w1", 0, true, true, "ggml-base.bin", 1000L
            );
            TaskEntry collapsed = new TaskEntry(expanded);
            collapsed.isSummaryExpanded = false;
            collapsed.isTranscriptionExpanded = false;

            TaskCardUiState stateExpanded = TaskCardUiStateMapper.mapSingle(expanded, Collections.emptyMap(), "ggml-base.bin");
            TaskCardUiState stateCollapsed = TaskCardUiStateMapper.mapSingle(collapsed, Collections.emptyMap(), "ggml-base.bin");

            assertFalse("Non-succeeded card must report collapsed expansion flags", stateExpanded.isCardExpanded());
            assertEquals("Bulk expand/collapse must not change UI state of non-succeeded card", stateExpanded, stateCollapsed);

            // Even if constructed directly with differing expansion flags, payload must never be PAYLOAD_EXPANSION_CHANGED
            TaskCardUiState rawExpanded = new TaskCardUiState(
                    "k1", expanded.file, "non_succeeded.wav", status, "ggml-base.bin",
                    expanded.resultText, TaskResultParser.ParsedTaskResult.EMPTY, 0L, 1000L, true, true, TaskProgress.starting()
            );
            TaskCardUiState rawCollapsed = new TaskCardUiState(
                    "k1", expanded.file, "non_succeeded.wav", status, "ggml-base.bin",
                    expanded.resultText, TaskResultParser.ParsedTaskResult.EMPTY, 0L, 1000L, false, false, TaskProgress.starting()
            );
            assertNotEquals(
                    TaskCardUiStateMapper.PAYLOAD_EXPANSION_CHANGED,
                    TaskCardUiStateMapper.resolveChangePayload(rawExpanded, rawCollapsed)
            );
        }
    }

    @Test
    public void mapper_reusesParsedResultWhenTextUnchanged_andReparsesWhenTextChanges() {
        String jsonV1 = "{\"Summary\":\"Short summary\",\"Transcription\":\"Full transcript v1\"}";
        String jsonV2 = "{\"Summary\":\"Updated summary\",\"Transcription\":\"Full transcript v2\"}";

        TaskEntry completed = new TaskEntry(
                new File("/tmp/done.wav"), "k_done", TaskStatus.SUCCEEDED, jsonV1, "w1", 2100L, true, true, "gemini-2.5-flash", 1000L
        );
        TaskEntry running = new TaskEntry(
                new File("/tmp/running.wav"), "k_run", TaskStatus.RUNNING, null, "w2", 0L, true, true, "ggml-base.bin", 2000L
        );

        Map<String, TaskProgress> progress1 = Collections.singletonMap("k_run", new TaskProgress(null, 10, null, false));
        List<TaskCardUiState> firstPass = TaskCardUiStateMapper.mapSortedList(
                Arrays.asList(completed, running), true, progress1, "ggml-base.bin", null
        );

        Map<String, TaskProgress> progress2 = Collections.singletonMap("k_run", new TaskProgress(null, 11, null, false));
        List<TaskCardUiState> secondPass = TaskCardUiStateMapper.mapSortedList(
                Arrays.asList(completed, running), true, progress2, "ggml-base.bin", firstPass
        );

        assertSame("Unchanged completed card should be reused directly on progress tick", firstPass.get(1), secondPass.get(1));
        assertSame("Unchanged parsedResult should be reused without re-parsing", firstPass.get(1).parsedResult, secondPass.get(1).parsedResult);
        assertEquals(11, secondPass.get(0).progress.percent);

        // Toggling expansion on unchanged text creates a new UI state but still reuses parsedResult
        TaskEntry collapsedCompleted = new TaskEntry(completed);
        collapsedCompleted.isSummaryExpanded = false;
        TaskCardUiState toggled = TaskCardUiStateMapper.mapSingle(
                collapsedCompleted, Collections.emptyMap(), "ggml-base.bin", firstPass.get(1)
        );
        assertNotSame(firstPass.get(1), toggled);
        assertSame("Expansion toggle must reuse cached ParsedTaskResult", firstPass.get(1).parsedResult, toggled.parsedResult);

        // Updating resultText must re-parse accurately
        TaskEntry updatedCompleted = new TaskEntry(completed);
        updatedCompleted.resultText = jsonV2;
        TaskCardUiState reparsed = TaskCardUiStateMapper.mapSingle(
                updatedCompleted, Collections.emptyMap(), "ggml-base.bin", firstPass.get(1)
        );
        assertNotSame(firstPass.get(1).parsedResult, reparsed.parsedResult);
        assertEquals("Updated summary", reparsed.parsedResult.summaryText);
        assertEquals("Full transcript v2", reparsed.parsedResult.transcriptionText);
    }

    @Test
    public void mapper_changeInTaskLogsProducesPayloadContentChanged() {
        TaskEntry entry1 = new TaskEntry(
                new File("/tmp/log_test.wav"), "k_log", TaskStatus.RUNNING, null, "w1", 0L, true, true, "ggml-base.bin", 1000L, "Log line 1"
        );
        TaskEntry entry2 = new TaskEntry(
                new File("/tmp/log_test.wav"), "k_log", TaskStatus.RUNNING, null, "w1", 0L, true, true, "ggml-base.bin", 1000L, "Log line 1\nLog line 2"
        );

        TaskCardUiState state1 = TaskCardUiStateMapper.mapSingle(entry1, Collections.emptyMap(), "auto");
        TaskCardUiState state2 = TaskCardUiStateMapper.mapSingle(entry2, Collections.emptyMap(), "auto");

        assertNotEquals(state1, state2);
        assertEquals(
                TaskCardUiStateMapper.PAYLOAD_CONTENT_CHANGED,
                TaskCardUiStateMapper.resolveChangePayload(state1, state2)
        );
    }

    @Test
    public void progressParser_parsesGeminiStageAttemptFallbackAndDisplayMessage() {
        TaskProgress initial = TaskProgressParser.parse(null, "MODEL_SELECTED:gemini-2.5-flash", null);
        TaskProgress step1 = TaskProgressParser.parse(
                initial, "GEMINI_STAGE:1/4|Step 1 of 2: Transcribing audio…", "gemini-2.5-flash");
        assertEquals("Step 1 of 2: Transcribing audio…", step1.message);
        assertEquals(1, step1.attemptIndex);
        assertEquals(4, step1.totalAttempts);
        assertFalse(step1.isFallbackAttempt);
        assertEquals("gemini-2.5-flash", step1.selectedModelId);

        TaskProgress fallback = TaskProgressParser.parse(
                step1, "GEMINI_STAGE:2/4|Gemini 2.5 Flash quota reached — trying next model (2/4)…", "gemini-2.5-flash-lite");
        assertEquals("Gemini 2.5 Flash quota reached — trying next model (2/4)…", fallback.message);
        assertEquals(2, fallback.attemptIndex);
        assertEquals(4, fallback.totalAttempts);
        assertTrue(fallback.isFallbackAttempt);
        assertEquals("gemini-2.5-flash-lite", fallback.selectedModelId);

        // Re-emitting MODEL_SELECTED for the same model preserves attempt metadata,
        // while switching to a new fallback model clears stale attempt counters
        TaskProgress sameModelSelected = TaskProgressParser.parse(
                fallback, "MODEL_SELECTED:gemini-2.5-flash-lite", null);
        assertEquals(2, sameModelSelected.attemptIndex);
        assertEquals(4, sameModelSelected.totalAttempts);
        assertTrue(sameModelSelected.isFallbackAttempt);

        TaskProgress nextModelSelected = TaskProgressParser.parse(
                fallback, "MODEL_SELECTED:gemini-2.0-flash", null);
        assertEquals("gemini-2.0-flash", nextModelSelected.selectedModelId);
        assertEquals(0, nextModelSelected.attemptIndex);
        assertEquals(0, nextModelSelected.totalAttempts);
        assertFalse(nextModelSelected.isFallbackAttempt);

        // Turn 2 summary (1/1) clears fallback badge flag
        TaskProgress summaryStage = TaskProgressParser.parse(
                fallback, "GEMINI_STAGE:1/1|Step 2 of 2: Generating summary…", "gemini-2.5-flash-lite");
        assertEquals("Step 2 of 2: Generating summary…", summaryStage.message);
        assertFalse(summaryStage.isFallbackAttempt);
        assertEquals(0, summaryStage.attemptIndex);
        assertEquals(0, summaryStage.totalAttempts);

        // Fallback MODEL_SELECTED with attempt metadata preserves amber fallback state without flashing Model: status
        TaskProgress fallbackSelected = TaskProgressParser.parse(
                step1, "MODEL_SELECTED:gemini-2.5-flash-lite|2/4", null);
        assertEquals("gemini-2.5-flash-lite", fallbackSelected.selectedModelId);
        assertEquals(2, fallbackSelected.attemptIndex);
        assertEquals(4, fallbackSelected.totalAttempts);
        assertTrue(fallbackSelected.isFallbackAttempt);
        assertFalse(fallbackSelected.isModelSelectedStatus);
        assertEquals("Step 1 of 2: Transcribing audio…", fallbackSelected.message);

        // Malformed or degenerate GEMINI_STAGE attempt headers must not activate fallback flag
        TaskProgress malformedTotal = TaskProgressParser.parse(
                step1, "GEMINI_STAGE:2/bad|Retrying…", "gemini-2.5-flash-lite");
        assertEquals("Retrying…", malformedTotal.message);
        assertEquals(0, malformedTotal.attemptIndex);
        assertEquals(0, malformedTotal.totalAttempts);
        assertFalse(malformedTotal.isFallbackAttempt);

        TaskProgress zeroAttempt = TaskProgressParser.parse(
                step1, "GEMINI_STAGE:0/3|Preparing…", "gemini-2.5-flash");
        assertEquals("Preparing…", zeroAttempt.message);
        assertEquals(0, zeroAttempt.attemptIndex);
        assertEquals(0, zeroAttempt.totalAttempts);
        assertFalse(zeroAttempt.isFallbackAttempt);

        // Empty or whitespace-only GEMINI_STAGE payloads normalize message to null
        TaskProgress emptyStageWithAttempt = TaskProgressParser.parse(
                step1, "GEMINI_STAGE:2/4|   ", "gemini-2.5-flash-lite");
        assertNull(emptyStageWithAttempt.message);
        assertEquals(2, emptyStageWithAttempt.attemptIndex);
        assertEquals(4, emptyStageWithAttempt.totalAttempts);
        assertTrue(emptyStageWithAttempt.isFallbackAttempt);

        TaskProgress emptyStageNoPipe = TaskProgressParser.parse(
                step1, "GEMINI_STAGE:   ", "gemini-2.5-flash");
        assertNull(emptyStageNoPipe.message);
        assertEquals(0, emptyStageNoPipe.attemptIndex);
        assertEquals(0, emptyStageNoPipe.totalAttempts);
        assertFalse(emptyStageNoPipe.isFallbackAttempt);
    }

    @Test
    public void viewHolderHelpers_formatModelBadgeAndLiveElapsedTime() {
        @SuppressWarnings("deprecation")
        Resources fakeResources = new Resources(null, null, null) {
            @NonNull
            @Override
            public String getString(int id) {
                if (id == R.string.fetching_models) {
                    return "Fetching online models...";
                }
                if (id == R.string.gemini_auto) {
                    return "Gemini (Online)";
                }
                if (id == R.string.transcription_starting) {
                    return "Preparing transcription...";
                }
                return "";
            }

            @NonNull
            @Override
            public String getString(int id, Object... formatArgs) {
                if (id == R.string.model_subtitle) {
                    return "Model: " + formatArgs[0];
                }
                if (id == R.string.model_badge_attempt_format) {
                    return formatArgs[0] + " • " + formatArgs[1] + "/" + formatArgs[2];
                }
                if (id == R.string.running_elapsed_time_format) {
                    return String.format(
                            java.util.Locale.ROOT,
                            "%02d:%02d",
                            ((Number) formatArgs[0]).longValue(),
                            ((Number) formatArgs[1]).longValue());
                }
                if (id == R.string.running_elapsed_time_hours_format) {
                    return String.format(
                            java.util.Locale.ROOT,
                            "%d:%02d:%02d",
                            ((Number) formatArgs[0]).longValue(),
                            ((Number) formatArgs[1]).longValue(),
                            ((Number) formatArgs[2]).longValue());
                }
                return "";
            }
        };
        Context fakeContext = new ContextWrapper(null) {
            @Override
            public Resources getResources() {
                return fakeResources;
            }
        };

        TaskEntry running = new TaskEntry(
                new File("/tmp/audio.wav"), "k_badge", TaskStatus.RUNNING, null, "w1", 0L,
                true, true, "gemini-2.5-flash-lite", 1000L, null,
                "GEMINI_STAGE:2/4|Gemini 2.5 Flash quota reached — trying next model (2/4)…", null, 5_000L
        );
        TaskCardUiState fallbackState = TaskCardUiStateMapper.mapSingle(running, null, "auto");
        assertEquals("Gemini 2.5 Flash Lite • 2/4",
                TranscriptionTaskViewHolder.formatModelBadgeText(fakeContext, fallbackState));
        assertEquals(5_000L, fallbackState.runStartTimeMs);

        // Stale concrete model badge must be hidden during fetching_models refresh (legacy & structured)
        TaskEntry refreshingStale = new TaskEntry(
                new File("/tmp/audio.wav"), "k_stale", TaskStatus.RUNNING, null, "w1", 0L,
                true, true, "gemini-retired-flash", 1000L, null,
                "Fetching online models...", null, 5_000L
        );
        TaskCardUiState refreshingStaleState = TaskCardUiStateMapper.mapSingle(refreshingStale, null, "auto");
        assertEquals("", TranscriptionTaskViewHolder.formatModelBadgeText(fakeContext, refreshingStaleState));

        // Nested ContextWrapper wrapping an unattached ContextWrapper(null) must not throw NPE
        Context nestedNullBaseContext = new ContextWrapper(new ContextWrapper(null)) {
            @Override
            public Resources getResources() {
                return fakeResources;
            }
        };
        TaskEntry nonFetchingRunning = new TaskEntry(
                new File("/tmp/audio.wav"), "k_nested", TaskStatus.RUNNING, null, "w1", 0L,
                true, true, "gemini-2.5-flash", 1000L, null,
                "Transcribing audio…", null, 5_000L
        );
        TaskCardUiState nonFetchingState = TaskCardUiStateMapper.mapSingle(nonFetchingRunning, null, "auto");
        assertEquals("Gemini 2.5 Flash",
                TranscriptionTaskViewHolder.formatModelBadgeText(nestedNullBaseContext, nonFetchingState));

        // Structured FETCHING_MODELS payload sets isFetchingModels and clears cleanly on fallback MODEL_SELECTED
        TaskProgress structuredFetching = TaskProgressParser.parse(
                fallbackState.progress,
                TaskProgressProtocol.FETCHING_MODELS_PREFIX + "Fetching online models...",
                "gemini-retired-flash");
        assertTrue(structuredFetching.isFetchingModels);
        assertFalse(structuredFetching.isFallbackAttempt);
        assertEquals("Fetching online models...", structuredFetching.message);

        TaskProgress afterStructuredFetch = TaskProgressParser.parse(
                structuredFetching,
                "MODEL_SELECTED:gemini-2.0-flash|3/4",
                "gemini-2.0-flash");
        assertFalse(afterStructuredFetch.isFetchingModels);
        assertTrue(afterStructuredFetch.isFallbackAttempt);
        assertTrue(afterStructuredFetch.isModelSelectedStatus);
        assertNull(afterStructuredFetch.message);
        assertEquals(3, afterStructuredFetch.attemptIndex);
        assertEquals(4, afterStructuredFetch.totalAttempts);

        // Bare FETCHING_MODELS token and empty-suffix FETCHING_MODELS: payloads
        TaskProgress bareTokenFetching = TaskProgressParser.parse(
                fallbackState.progress,
                TaskProgressProtocol.FETCHING_MODELS_TOKEN,
                "gemini-retired-flash");
        assertTrue(bareTokenFetching.isFetchingModels);
        assertFalse(bareTokenFetching.isFallbackAttempt);
        assertNull(bareTokenFetching.message);

        TaskProgress emptyPrefixFetching = TaskProgressParser.parse(
                fallbackState.progress,
                TaskProgressProtocol.FETCHING_MODELS_PREFIX + "   ",
                "gemini-retired-flash");
        assertTrue(emptyPrefixFetching.isFetchingModels);
        assertNull(emptyPrefixFetching.message);

        // Empty/missing resolvedModelName with isModelSelectedStatus falls back to transcription_starting
        TaskEntry emptyModelSelectedEntry = new TaskEntry(
                new File("/tmp/audio.wav"), "k_empty_model", TaskStatus.RUNNING, null, "w1", 0L,
                true, true, null, 1000L, null,
                "MODEL_SELECTED:|2/3", null, 5_000L
        );
        TaskCardUiState emptyModelSelectedState = TaskCardUiStateMapper.mapSingle(
                emptyModelSelectedEntry, Collections.emptyMap(), null);
        assertTrue(emptyModelSelectedState.progress.isModelSelectedStatus);
        assertEquals("Preparing transcription...",
                TranscriptionTaskViewHolder.formatRunningStatusText(fakeContext, emptyModelSelectedState));

        // Legacy unprefixed fetching-models message transitioning to fallback MODEL_SELECTED
        TaskEntry legacyAfterFetch = new TaskEntry(refreshingStale);
        legacyAfterFetch.modelName = "gemini-2.0-flash";
        legacyAfterFetch.progressMsg = "MODEL_SELECTED:gemini-2.0-flash|3/4";
        TaskCardUiState legacyFallbackWithModel = TaskCardUiStateMapper.mapSingle(
                legacyAfterFetch, null, "auto", refreshingStaleState);
        assertTrue(legacyFallbackWithModel.progress.isFallbackAttempt);
        assertFalse(legacyFallbackWithModel.progress.isModelSelectedStatus);
        assertEquals("Model: Gemini 2.0 Flash",
                TranscriptionTaskViewHolder.formatRunningStatusText(fakeContext, legacyFallbackWithModel));

        TaskCardUiState legacyFallbackNoModel = new TaskCardUiState(
                "k_legacy_empty",
                refreshingStale.file,
                "audio.wav",
                TaskStatus.RUNNING,
                null,
                null,
                TaskResultParser.ParsedTaskResult.EMPTY,
                0L,
                1000L,
                false,
                false,
                new TaskProgress("Fetching online models...", TaskProgress.INDETERMINATE_PERCENT, null, false, 3, 4, true, false)
        );
        assertEquals("Preparing transcription...",
                TranscriptionTaskViewHolder.formatRunningStatusText(fakeContext, legacyFallbackNoModel));

        TaskEntry completed = new TaskEntry(running);
        completed.status = TaskStatus.SUCCEEDED;
        TaskCardUiState terminalState = TaskCardUiStateMapper.mapSingle(completed, null, "auto");
        assertEquals("", TranscriptionTaskViewHolder.formatModelBadgeText(fakeContext, terminalState));
        assertEquals(0L, terminalState.runStartTimeMs);

        assertEquals("00:09", TranscriptionTaskViewHolder.formatRunningElapsedTime(fakeContext, 9_400L));
        assertEquals("02:05", TranscriptionTaskViewHolder.formatRunningElapsedTime(fakeContext, 125_000L));
        assertEquals("1:01:02", TranscriptionTaskViewHolder.formatRunningElapsedTime(fakeContext, 3_662_000L));
    }

    @Test
    public void mapper_runStartTimeUpdateWhileRunningProducesProgressPayload() {
        TaskEntry queued = new TaskEntry(
                new File("/tmp/q.wav"), "k_q", TaskStatus.RUNNING, null, "w1", 0L,
                true, true, "auto", 1000L, null, null, null, 0L
        );
        TaskEntry started = new TaskEntry(queued);
        started.runStartTimeMs = 9_999L;

        TaskCardUiState s1 = TaskCardUiStateMapper.mapSingle(queued, null, "auto");
        TaskCardUiState s2 = TaskCardUiStateMapper.mapSingle(started, null, "auto", s1);

        assertNotEquals(s1, s2);
        assertEquals(
                TaskCardUiStateMapper.PAYLOAD_PROGRESS_CHANGED,
                TaskCardUiStateMapper.resolveChangePayload(s1, s2)
        );
    }

    @Test
    public void resolveModelName_andMapSingle_normalizeBlankAndPaddedModelNames() {
        assertEquals(
                "gemini-2.5-flash",
                TaskCardUiStateMapper.resolveModelName("   ", null, "  gemini-2.5-flash  ")
        );
        assertEquals(
                "gemini-2.5-flash",
                TaskCardUiStateMapper.resolveModelName("   ", "  auto  ", "gemini-2.5-flash")
        );
        assertEquals(
                "auto",
                TaskCardUiStateMapper.resolveModelName("  auto  ", "auto", "gemini-2.5-flash")
        );
        assertEquals(
                "auto",
                TaskCardUiStateMapper.resolveModelName("  AUTO  ", null, "gemini-2.5-flash")
        );
        assertEquals(
                "auto",
                TaskCardUiStateMapper.resolveModelName("   ", null, "  AUTO  ")
        );
        assertEquals(
                "auto",
                TaskCardUiStateMapper.resolveModelName("   ", "  auto  ", "   ")
        );
        assertEquals(
                "auto",
                TaskCardUiStateMapper.resolveModelName("   ", "  AUTO  ", "   ")
        );
        assertEquals(
                "gemini-2.5-flash-lite",
                TaskCardUiStateMapper.resolveModelName("  AUTO  ", "  gemini-2.5-flash-lite  ", "auto")
        );
        assertEquals(
                "gemini-2.5-flash",
                TaskCardUiStateMapper.resolveModelName("  gemini-2.5-flash  ", null, "auto")
        );
        assertNull(TaskCardUiStateMapper.resolveModelName("   ", "   ", "   "));

        TaskEntry blankRunning = new TaskEntry(
                new File("/tmp/blank_model.wav"), "k_blank", TaskStatus.RUNNING, null, "w1", 0L,
                true, true, "   ", 1000L, null, "Transcribing...", null, 5_000L
        );
        TaskCardUiState blankRunningState = TaskCardUiStateMapper.mapSingle(
                blankRunning, Collections.emptyMap(), "  gemini-2.5-flash  "
        );
        assertEquals("gemini-2.5-flash", blankRunningState.resolvedModelName);

        TaskEntry paddedAutoRunning = new TaskEntry(
                new File("/tmp/padded_auto.wav"), "k_auto", TaskStatus.RUNNING, null, "w2", 0L,
                true, true, "  auto  ", 1000L, null,
                TaskProgressProtocol.FETCHING_MODELS_TOKEN, null, 5_000L
        );
        TaskCardUiState paddedAutoState = TaskCardUiStateMapper.mapSingle(
                paddedAutoRunning, Collections.emptyMap(), "gemini-2.5-flash"
        );
        assertEquals("auto", paddedAutoState.resolvedModelName);

        TaskEntry paddedCompleted = new TaskEntry(
                new File("/tmp/padded_done.wav"), "k_done_padded", TaskStatus.SUCCEEDED, "Done", "w3", 1_500L,
                true, true, "  gemini-2.5-flash  ", 1000L
        );
        TaskCardUiState paddedCompletedState = TaskCardUiStateMapper.mapSingle(
                paddedCompleted, Collections.emptyMap(), "auto"
        );
        assertEquals("gemini-2.5-flash", paddedCompletedState.resolvedModelName);
    }
}
