package il.co.bensavit.beep.ui.adapter;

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

import il.co.bensavit.beep.R;
import il.co.bensavit.beep.app.RobolectricTestApp;
import il.co.bensavit.beep.data.TaskEntry;
import il.co.bensavit.beep.data.TaskStatus;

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
}
