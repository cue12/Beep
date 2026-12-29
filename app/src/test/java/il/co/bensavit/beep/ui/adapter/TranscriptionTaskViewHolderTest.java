package il.co.bensavit.beep.ui.adapter;

import android.content.Context;
import android.content.ContextWrapper;
import android.content.res.Configuration;
import android.content.res.Resources;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.view.LayoutInflater;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.appcompat.app.AppCompatActivity;

import com.google.android.material.progressindicator.CircularProgressIndicator;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.Shadows;
import org.robolectric.android.controller.ActivityController;
import org.robolectric.annotation.Config;
import org.robolectric.shadows.ShadowSystemClock;

import java.io.File;
import java.time.Duration;
import java.util.Collections;
import java.util.Locale;

import il.co.bensavit.beep.R;
import il.co.bensavit.beep.app.RobolectricTestApp;
import il.co.bensavit.beep.data.TaskEntry;
import il.co.bensavit.beep.data.TaskStatus;
import il.co.bensavit.beep.utils.TaskProgressProtocol;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

@RunWith(RobolectricTestRunner.class)
@Config(application = RobolectricTestApp.class)
public class TranscriptionTaskViewHolderTest {

    public static class TestActivity extends AppCompatActivity {
        @Override
        protected void onCreate(@Nullable Bundle savedInstanceState) {
            setTheme(R.style.Theme_Whisperandroidjava);
            super.onCreate(savedInstanceState);
            setContentView(new FrameLayout(this));
        }
    }

    private static final TaskActionListener NO_OP_LISTENER = new TaskActionListener() {
        @Override
        public void onTaskLongClicked(@NonNull TaskCardUiState item) {}

        @Override
        public void onPlayAudioRequested(@NonNull TaskCardUiState item) {}

        @Override
        public void onToggleSummaryRequested(@NonNull String taskKey) {}

        @Override
        public void onToggleTranscriptionRequested(@NonNull String taskKey) {}

        @Override
        public void onToggleCardExpandedRequested(@NonNull String taskKey) {}

        @Override
        public void onMinimizeOtherTasks(@NonNull String keepTaskKey) {}

        @Override
        public void onSetAllTasksMinimized(boolean minimize) {}

        @Override
        public void onCopyTextRequested(@NonNull String text) {}
    };

    @Test
    public void liveElapsedTimer_respectsAttachDetachAndDoesNotRearmDuringDetachment() {
        try (ActivityController<TestActivity> controller = Robolectric.buildActivity(TestActivity.class).setup()) {
            TestActivity activity = controller.get();
            FrameLayout root = activity.findViewById(android.R.id.content);
            View itemView = LayoutInflater.from(activity).inflate(R.layout.item_transcription_task, root, false);
            TranscriptionTaskViewHolder holder = new TranscriptionTaskViewHolder(itemView);
            TextView elapsedTv = itemView.findViewById(R.id.text_elapsed_time);

            ShadowSystemClock.advanceBy(Duration.ofSeconds(10));
            long startTime = SystemClock.elapsedRealtime() - 2_000L;
            TaskEntry running = new TaskEntry(
                    new File("/tmp/live_timer.wav"),
                    "k_timer",
                    TaskStatus.RUNNING,
                    null,
                    "w1",
                    0L,
                    true,
                    true,
                    "gemini-2.5-flash",
                    1_000L,
                    null,
                    "GEMINI_STAGE:1/4|Transcribing audio…",
                    null,
                    startTime
            );
            TaskCardUiState uiState = TaskCardUiStateMapper.mapSingle(running, Collections.emptyMap(), "auto");

            // Binding and calling onAttached() while detached from window must not schedule ticks
            holder.bind(uiState, NO_OP_LISTENER);
            holder.onAttached();
            assertFalse(itemView.isAttachedToWindow());
            elapsedTv.setText("SENTINEL");
            Shadows.shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(2));
            assertEquals("Detached view must not tick live timer", "SENTINEL", elapsedTv.getText().toString());

            // Attaching to window starts live timer ticks
            root.addView(itemView);
            assertTrue(itemView.isAttachedToWindow());
            elapsedTv.setText("SENTINEL");
            Shadows.shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(2));
            assertNotEquals("Attached view must execute live timer runnable", "SENTINEL", elapsedTv.getText().toString());

            // Calling onDetached() while itemView is still transiently attached must block bindProgress from re-arming timer
            holder.onDetached();
            assertTrue(itemView.isAttachedToWindow());
            holder.bindProgress(uiState);
            elapsedTv.setText("SENTINEL");
            Shadows.shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(2));
            assertEquals("onDetached must prevent bindProgress from re-arming timer", "SENTINEL", elapsedTv.getText().toString());

            // Detaching and re-attaching resumes the timer cleanly
            root.removeView(itemView);
            assertFalse(itemView.isAttachedToWindow());
            root.addView(itemView);
            assertTrue(itemView.isAttachedToWindow());
            elapsedTv.setText("SENTINEL");
            Shadows.shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(2));
            assertNotEquals("Re-attached view must resume live timer", "SENTINEL", elapsedTv.getText().toString());

            // Clean detach removes pending timer callbacks from the main handler
            Handler viewHandler = itemView.getHandler();
            assertNotNull(viewHandler);
            assertTrue("Attached running view should have a pending timer callback", viewHandler.hasCallbacks(holder.liveTimerRunnable));
            root.removeView(itemView);
            assertFalse(itemView.isAttachedToWindow());
            assertFalse("Detached view must remove pending timer callback from handler", viewHandler.hasCallbacks(holder.liveTimerRunnable));
            elapsedTv.setText("SENTINEL");
            Shadows.shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(2));
            assertEquals("Detached view must stop pending timer callbacks", "SENTINEL", elapsedTv.getText().toString());

            // Rapid detach and re-attach within 1s must cancel the old callback and schedule cleanly without leaking
            root.addView(itemView);
            Handler reattachedHandler = itemView.getHandler();
            assertNotNull(reattachedHandler);
            assertTrue("Re-attached view should schedule timer callback", reattachedHandler.hasCallbacks(holder.liveTimerRunnable));
            root.removeView(itemView);
            assertFalse("Rapid detach must remove queued timer callback", reattachedHandler.hasCallbacks(holder.liveTimerRunnable));
            root.addView(itemView);
            assertTrue("Re-attached view after rapid detach should reschedule timer callback", reattachedHandler.hasCallbacks(holder.liveTimerRunnable));
            root.removeView(itemView);
            assertFalse("Final detach must leave no queued timer callback", reattachedHandler.hasCallbacks(holder.liveTimerRunnable));
        }
    }

    @Test
    public void liveElapsedTimer_pausesOnActivityStopResumesOnStartAndIgnoresWallClockJumps() {
        try (ActivityController<TestActivity> controller = Robolectric.buildActivity(TestActivity.class).setup()) {
            TestActivity activity = controller.get();
            FrameLayout root = activity.findViewById(android.R.id.content);
            View itemView = LayoutInflater.from(activity).inflate(R.layout.item_transcription_task, root, false);
            TranscriptionTaskViewHolder holder = new TranscriptionTaskViewHolder(itemView);
            TextView elapsedTv = itemView.findViewById(R.id.text_elapsed_time);

            ShadowSystemClock.advanceBy(Duration.ofSeconds(10));
            long startElapsedMs = SystemClock.elapsedRealtime() - 5_000L;
            TaskEntry running = new TaskEntry(
                    new File("/tmp/bg_timer.wav"),
                    "k_bg_timer",
                    TaskStatus.RUNNING,
                    null,
                    "w1",
                    0L,
                    true,
                    true,
                    "gemini-2.5-flash",
                    1_000L,
                    null,
                    "GEMINI_STAGE:1/2|Transcribing audio…",
                    null,
                    startElapsedMs
            );
            TaskCardUiState uiState = TaskCardUiStateMapper.mapSingle(running, Collections.emptyMap(), "auto");

            holder.bind(uiState, NO_OP_LISTENER);
            root.addView(itemView);
            assertEquals("00:05", elapsedTv.getText().toString());
            Handler viewHandler = itemView.getHandler();
            assertNotNull(viewHandler);
            assertTrue("Visible attached running card should schedule timer", viewHandler.hasCallbacks(holder.liveTimerRunnable));

            // Wall clock (epoch millis) and monotonic elapsedRealtime() diverge by decades,
            // proving the live timer computes duration from monotonic elapsedRealtime().
            assertTrue(Math.abs(System.currentTimeMillis() - SystemClock.elapsedRealtime()) > 3_600_000L);
            Shadows.shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(2));
            assertEquals("00:07", elapsedTv.getText().toString());

            // Backgrounding Activity (pause + stop) pauses timer and removes pending callbacks
            controller.pause().stop();
            assertFalse("Backgrounded Activity must cancel queued timer callback", viewHandler.hasCallbacks(holder.liveTimerRunnable));
            elapsedTv.setText("PAUSED_SENTINEL");
            Shadows.shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(3));
            assertEquals("Backgrounded Activity must not tick live timer", "PAUSED_SENTINEL", elapsedTv.getText().toString());

            // Returning to foreground (start + resume) refreshes text immediately and resumes ticks
            controller.start().resume();
            assertEquals("00:10", elapsedTv.getText().toString());
            assertTrue("Foregrounded Activity must reschedule timer callback", viewHandler.hasCallbacks(holder.liveTimerRunnable));
            Shadows.shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(2));
            assertEquals("00:12", elapsedTv.getText().toString());
        }
    }

    @Test
    public void modelBadge_rendersFallbackAttemptWithoutBlueFlashAndHidesStaleModelDuringFetch() {
        try (ActivityController<TestActivity> controller = Robolectric.buildActivity(TestActivity.class).setup()) {
            TestActivity activity = controller.get();
            FrameLayout root = activity.findViewById(android.R.id.content);
            View itemView = LayoutInflater.from(activity).inflate(R.layout.item_transcription_task, root, false);
            TranscriptionTaskViewHolder holder = new TranscriptionTaskViewHolder(itemView);
            TextView badgeTv = itemView.findViewById(R.id.text_model_badge);
            TextView statusTv = itemView.findViewById(R.id.text_status);
            root.addView(itemView);

            TaskEntry attempt1 = new TaskEntry(
                    new File("/tmp/fallback_badge.wav"), "k_fb", TaskStatus.RUNNING, null, "w1", 0L,
                    true, true, "gemini-2.5-flash", 1_000L, null,
                    "GEMINI_STAGE:1/3|Transcribing audio…", null, SystemClock.elapsedRealtime()
            );
            TaskCardUiState state1 = TaskCardUiStateMapper.mapSingle(attempt1, Collections.emptyMap(), "auto");
            holder.bind(state1, NO_OP_LISTENER);
            assertEquals(View.VISIBLE, badgeTv.getVisibility());
            assertEquals("Gemini 2.5 Flash", badgeTv.getText().toString());
            assertEquals(0xFF1E40AF, badgeTv.getCurrentTextColor());

            // Fallback MODEL_SELECTED with attempt metadata switches straight to amber fallback badge
            TaskEntry fallbackSelected = new TaskEntry(attempt1);
            fallbackSelected.modelName = "gemini-2.5-flash-lite";
            fallbackSelected.progressMsg = "MODEL_SELECTED:gemini-2.5-flash-lite|2/3";
            TaskCardUiState state2 = TaskCardUiStateMapper.mapSingle(fallbackSelected, Collections.emptyMap(), "auto", state1);
            holder.bindProgress(state2);
            assertEquals(View.VISIBLE, badgeTv.getVisibility());
            assertEquals("Gemini 2.5 Flash Lite • 2/3", badgeTv.getText().toString());
            assertEquals(0xFF92400E, badgeTv.getCurrentTextColor());
            assertEquals("Transcribing audio…", statusTv.getText().toString());

            // Fetching models after 404 hides the stale concrete model badge
            TaskEntry fetching = new TaskEntry(fallbackSelected);
            fetching.progressMsg = TaskProgressProtocol.FETCHING_MODELS_PREFIX
                    + activity.getString(R.string.fetching_models);
            TaskCardUiState state3 = TaskCardUiStateMapper.mapSingle(fetching, Collections.emptyMap(), "auto", state2);
            holder.bindProgress(state3);
            assertEquals(View.GONE, badgeTv.getVisibility());
            assertEquals(activity.getString(R.string.fetching_models), statusTv.getText().toString());

            // Selecting a fallback model immediately after fetching_models restores the amber fallback badge
            // and clears the stale "Fetching online models..." status text
            TaskEntry afterFetchSelected = new TaskEntry(fetching);
            afterFetchSelected.modelName = "gemini-2.0-flash";
            afterFetchSelected.progressMsg = "MODEL_SELECTED:gemini-2.0-flash|3/3";
            TaskCardUiState state4 = TaskCardUiStateMapper.mapSingle(afterFetchSelected, Collections.emptyMap(), "auto", state3);
            holder.bindProgress(state4);
            assertEquals(View.VISIBLE, badgeTv.getVisibility());
            assertEquals("Gemini 2.0 Flash • 3/3", badgeTv.getText().toString());
            assertEquals(0xFF92400E, badgeTv.getCurrentTextColor());
            assertEquals(
                    activity.getString(R.string.model_subtitle, "Gemini 2.0 Flash"),
                    statusTv.getText().toString());

            // Cold-start auto mode fetching models continues displaying the auto badge
            TaskEntry autoFetching = new TaskEntry(
                    new File("/tmp/auto_fetch.wav"), "k_auto_fetch", TaskStatus.RUNNING, null, "w2", 0L,
                    true, true, "auto", 1_000L, null,
                    TaskProgressProtocol.FETCHING_MODELS_PREFIX + activity.getString(R.string.fetching_models),
                    null, SystemClock.elapsedRealtime()
            );
            TaskCardUiState autoState = TaskCardUiStateMapper.mapSingle(autoFetching, Collections.emptyMap(), "auto");
            holder.bind(autoState, NO_OP_LISTENER);
            assertEquals(View.VISIBLE, badgeTv.getVisibility());
            assertEquals(activity.getString(R.string.gemini_auto), badgeTv.getText().toString());
            assertEquals(activity.getString(R.string.fetching_models), statusTv.getText().toString());
        }
    }

    @Test
    public void formatModelBadgeText_hidesStaleConcreteModelWhenActivityLocaleDiffersFromAppContext() {
        try (ActivityController<TestActivity> controller = Robolectric.buildActivity(TestActivity.class).setup()) {
            TestActivity activity = controller.get();
            Context appContext = activity.getApplicationContext();
            String appLocaleFetchingMessage = appContext.getString(R.string.fetching_models);

            Configuration germanConfig = new Configuration(activity.getResources().getConfiguration());
            germanConfig.setLocale(Locale.GERMAN);
            Context germanContext = activity.createConfigurationContext(germanConfig);
            Resources germanResources = germanContext.getResources();
            assertNotEquals(appLocaleFetchingMessage, germanResources.getString(R.string.fetching_models));

            Context localizedActivityContext = new ContextWrapper(activity) {
                @Override
                public Resources getResources() {
                    return germanResources;
                }
            };

            // Legacy raw localized string still hides stale concrete model when Activity and App locales differ
            TaskEntry staleConcreteFetching = new TaskEntry(
                    new File("/tmp/locale_fetch.wav"), "k_loc_stale", TaskStatus.RUNNING, null, "w1", 0L,
                    true, true, "gemini-retired-flash", 1_000L, null,
                    appLocaleFetchingMessage, null, SystemClock.elapsedRealtime()
            );
            TaskCardUiState staleState = TaskCardUiStateMapper.mapSingle(
                    staleConcreteFetching, Collections.emptyMap(), "auto");
            assertEquals("", TranscriptionTaskViewHolder.formatModelBadgeText(localizedActivityContext, staleState));

            // Structured FETCHING_MODELS payload hides stale model even if emitted text came from a third locale
            // (e.g. mid-flight API 33+ locale switch) and renders status in the live Activity locale
            TaskEntry structuredMidSwitchFetching = new TaskEntry(
                    new File("/tmp/locale_switch_fetch.wav"), "k_loc_structured", TaskStatus.RUNNING, null, "w3", 0L,
                    true, true, "gemini-retired-flash", 1_000L, null,
                    TaskProgressProtocol.FETCHING_MODELS_PREFIX + "Buscando modelos en línea...", null,
                    SystemClock.elapsedRealtime()
            );
            TaskCardUiState structuredState = TaskCardUiStateMapper.mapSingle(
                    structuredMidSwitchFetching, Collections.emptyMap(), "auto");
            assertEquals("", TranscriptionTaskViewHolder.formatModelBadgeText(localizedActivityContext, structuredState));
            assertEquals(
                    germanResources.getString(R.string.fetching_models),
                    TranscriptionTaskViewHolder.formatRunningStatusText(localizedActivityContext, structuredState));

            TaskEntry autoFetching = new TaskEntry(
                    new File("/tmp/locale_auto_fetch.wav"), "k_loc_auto", TaskStatus.RUNNING, null, "w2", 0L,
                    true, true, "auto", 1_000L, null,
                    TaskProgressProtocol.FETCHING_MODELS_PREFIX + appLocaleFetchingMessage, null,
                    SystemClock.elapsedRealtime()
            );
            TaskCardUiState autoState = TaskCardUiStateMapper.mapSingle(
                    autoFetching, Collections.emptyMap(), "auto");
            assertEquals(
                    germanResources.getString(R.string.gemini_auto),
                    TranscriptionTaskViewHolder.formatModelBadgeText(localizedActivityContext, autoState));
        }
    }

    @Test
    public void formatModelBadgeText_handlesNestedContextWrapperWithNullBaseWithoutThrowing() {
        try (ActivityController<TestActivity> controller = Robolectric.buildActivity(TestActivity.class).setup()) {
            Resources resources = controller.get().getResources();
            Context nestedNullBaseContext = new ContextWrapper(new ContextWrapper(null)) {
                @Override
                public Resources getResources() {
                    return resources;
                }
            };

            TaskEntry running = new TaskEntry(
                    new File("/tmp/nested_ctx.wav"), "k_nested_ctx", TaskStatus.RUNNING, null, "w1", 0L,
                    true, true, "gemini-2.5-flash", 1_000L, null,
                    "Transcribing audio…", null, SystemClock.elapsedRealtime()
            );
            TaskCardUiState uiState = TaskCardUiStateMapper.mapSingle(running, Collections.emptyMap(), "auto");
            assertEquals("Gemini 2.5 Flash",
                    TranscriptionTaskViewHolder.formatModelBadgeText(nestedNullBaseContext, uiState));
        }
    }

    @Test
    public void bindProgress_emptyResolvedModelSelectedAndLegacyFallbackFetch_rendersSafeStatusText() {
        try (ActivityController<TestActivity> controller = Robolectric.buildActivity(TestActivity.class).setup()) {
            TestActivity activity = controller.get();
            FrameLayout root = activity.findViewById(android.R.id.content);
            View itemView = LayoutInflater.from(activity).inflate(R.layout.item_transcription_task, root, false);
            TranscriptionTaskViewHolder holder = new TranscriptionTaskViewHolder(itemView);
            TextView statusTv = itemView.findViewById(R.id.text_status);
            root.addView(itemView);

            // isModelSelectedStatus with empty resolvedModelName must render transcription_starting, not "Model: "
            TaskEntry emptyModelSelected = new TaskEntry(
                    new File("/tmp/empty_model.wav"), "k_empty_sel", TaskStatus.RUNNING, null, "w1", 0L,
                    true, true, null, 1_000L, null,
                    "MODEL_SELECTED:|2/3", null, SystemClock.elapsedRealtime()
            );
            TaskCardUiState emptyState = TaskCardUiStateMapper.mapSingle(
                    emptyModelSelected, Collections.emptyMap(), null);
            holder.bind(emptyState, NO_OP_LISTENER);
            assertEquals(activity.getString(R.string.transcription_starting), statusTv.getText().toString());

            // Legacy unprefixed fetching_models followed by fallback MODEL_SELECTED renders model_subtitle
            TaskEntry legacyFetching = new TaskEntry(
                    new File("/tmp/legacy_fb.wav"), "k_legacy_fb", TaskStatus.RUNNING, null, "w2", 0L,
                    true, true, "gemini-retired-flash", 1_000L, null,
                    activity.getString(R.string.fetching_models), null, SystemClock.elapsedRealtime()
            );
            TaskCardUiState legacyFetchState = TaskCardUiStateMapper.mapSingle(
                    legacyFetching, Collections.emptyMap(), "auto");
            TaskEntry legacyFallbackSelected = new TaskEntry(legacyFetching);
            legacyFallbackSelected.modelName = "gemini-2.0-flash";
            legacyFallbackSelected.progressMsg = "MODEL_SELECTED:gemini-2.0-flash|3/3";
            TaskCardUiState legacyFallbackState = TaskCardUiStateMapper.mapSingle(
                    legacyFallbackSelected, Collections.emptyMap(), "auto", legacyFetchState);
            holder.bind(legacyFallbackState, NO_OP_LISTENER);
            assertEquals(
                    activity.getString(R.string.model_subtitle, "Gemini 2.0 Flash"),
                    statusTv.getText().toString());
        }
    }

    @Test
    public void bindProgress_fetchingOrModelSelectedWithNonNegativePercent_runsIndeterminateTimer() {
        try (ActivityController<TestActivity> controller = Robolectric.buildActivity(TestActivity.class).setup()) {
            TestActivity activity = controller.get();
            FrameLayout root = activity.findViewById(android.R.id.content);
            View itemView = LayoutInflater.from(activity).inflate(R.layout.item_transcription_task, root, false);
            TranscriptionTaskViewHolder holder = new TranscriptionTaskViewHolder(itemView);
            CircularProgressIndicator progressBar = itemView.findViewById(R.id.task_progress_bar);
            TextView percentTv = itemView.findViewById(R.id.text_progress_percent);
            TextView elapsedTv = itemView.findViewById(R.id.text_elapsed_time);
            root.addView(itemView);

            ShadowSystemClock.advanceBy(Duration.ofSeconds(10));
            long startTime = SystemClock.elapsedRealtime() - 2_000L;

            TaskCardUiState fetchingWithPercent = new TaskCardUiState(
                    "k_fetch_pct",
                    new File("/tmp/fetch_pct.wav"),
                    "fetch_pct.wav",
                    TaskStatus.RUNNING,
                    "gemini-2.5-flash",
                    null,
                    TaskResultParser.ParsedTaskResult.EMPTY,
                    0L,
                    1_000L,
                    false,
                    false,
                    new TaskProgress(null, 45, "gemini-2.5-flash", false, 0, 0, false, true),
                    null,
                    startTime
            );
            holder.bind(fetchingWithPercent, NO_OP_LISTENER);
            assertTrue(progressBar.isIndeterminate());
            assertEquals(View.GONE, percentTv.getVisibility());
            assertEquals(View.VISIBLE, elapsedTv.getVisibility());
            elapsedTv.setText("SENTINEL");
            Shadows.shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(2));
            assertNotEquals("Live timer must tick during indeterminate fetching state",
                    "SENTINEL", elapsedTv.getText().toString());

            TaskCardUiState modelSelectedWithPercent = new TaskCardUiState(
                    "k_sel_pct",
                    new File("/tmp/sel_pct.wav"),
                    "sel_pct.wav",
                    TaskStatus.RUNNING,
                    "gemini-2.5-flash",
                    null,
                    TaskResultParser.ParsedTaskResult.EMPTY,
                    0L,
                    1_000L,
                    false,
                    false,
                    new TaskProgress(null, 60, "gemini-2.5-flash", true, 0, 0, false, false),
                    null,
                    startTime
            );
            holder.bind(modelSelectedWithPercent, NO_OP_LISTENER);
            assertTrue(progressBar.isIndeterminate());
            assertEquals(View.GONE, percentTv.getVisibility());
            assertEquals(View.VISIBLE, elapsedTv.getVisibility());
            elapsedTv.setText("SENTINEL");
            Shadows.shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(2));
            assertNotEquals("Live timer must tick during indeterminate model-selected state",
                    "SENTINEL", elapsedTv.getText().toString());
        }
    }
}
