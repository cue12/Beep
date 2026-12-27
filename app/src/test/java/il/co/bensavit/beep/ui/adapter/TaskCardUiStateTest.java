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

        assertEquals(
                "Gemini 2.5 Flash quota reached — trying next model (2/4)…",
                TaskProgressParser.extractDisplayMessage(
                        "GEMINI_STAGE:2/4|Gemini 2.5 Flash quota reached — trying next model (2/4)…"));
        assertEquals("Plain progress", TaskProgressParser.extractDisplayMessage("Plain progress"));
    }

    @Test
    public void viewHolderHelpers_formatModelBadgeAndLiveElapsedTime() {
        @SuppressWarnings("deprecation")
        Resources fakeResources = new Resources(null, null, null) {
            @NonNull
            @Override
            public String getString(int id, Object... formatArgs) {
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
}
