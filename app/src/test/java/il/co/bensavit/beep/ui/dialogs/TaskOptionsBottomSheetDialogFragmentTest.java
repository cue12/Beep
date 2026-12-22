package il.co.bensavit.beep.ui.dialogs;

import android.app.Application;
import android.os.Bundle;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import java.io.File;
import java.lang.reflect.Field;

import il.co.bensavit.beep.data.TaskStatus;
import il.co.bensavit.beep.ui.adapter.TaskCardUiState;
import il.co.bensavit.beep.ui.adapter.TaskProgress;
import il.co.bensavit.beep.ui.adapter.TaskResultParser;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

/**
 * Unit test for {@link TaskOptionsBottomSheetDialogFragment} verifying SSOT, SRP, and UDF architectural guardrails
 * and argument bundling.
 */
@RunWith(RobolectricTestRunner.class)
@Config(application = Application.class)
public class TaskOptionsBottomSheetDialogFragmentTest {

    @Test
    public void testNewInstance_bundlesArgumentsCorrectly() {
        File dummyFile = new File("/tmp/test_audio.wav");
        TaskCardUiState uiState = new TaskCardUiState(
                "task_key_123",
                dummyFile,
                "test_audio.wav",
                TaskStatus.SUCCEEDED,
                "Whisper Base",
                "Raw Transcription Output",
                TaskResultParser.parse("Raw Transcription Output"),
                1500L,
                System.currentTimeMillis(),
                false,
                false,
                TaskProgress.starting(),
                "Task log entry"
        );

        TaskOptionsBottomSheetDialogFragment fragment = TaskOptionsBottomSheetDialogFragment.newInstance(uiState);
        assertNotNull("Fragment instance should not be null", fragment);

        Bundle args = fragment.getArguments();
        assertNotNull("Arguments bundle should not be null", args);

        assertEquals("task_key_123", args.getString(TaskOptionsBottomSheetDialogFragment.ARG_TASK_KEY));
        assertEquals("test_audio.wav", args.getString(TaskOptionsBottomSheetDialogFragment.ARG_FILE_NAME));
        assertEquals(dummyFile.getAbsolutePath(), args.getString(TaskOptionsBottomSheetDialogFragment.ARG_FILE_PATH));
        assertFalse(args.getBoolean(TaskOptionsBottomSheetDialogFragment.ARG_IS_RUNNING));
        assertTrue(args.getBoolean(TaskOptionsBottomSheetDialogFragment.ARG_HAS_FILE));
        assertTrue(args.getBoolean(TaskOptionsBottomSheetDialogFragment.ARG_HAS_SUCCEEDED_RESULT));
    }

    @Test
    public void testArchitectureGuardrails_zeroRepositoryOrViewModelDependencies() {
        Class<TaskOptionsBottomSheetDialogFragment> clazz = TaskOptionsBottomSheetDialogFragment.class;
        assertNotNull("TaskOptionsBottomSheetDialogFragment class should exist", clazz);

        assertTrue(
                "TaskOptionsBottomSheetDialogFragment MUST extend com.google.android.material.bottomsheet.BottomSheetDialogFragment",
                com.google.android.material.bottomsheet.BottomSheetDialogFragment.class.isAssignableFrom(clazz)
        );

        Field[] fields = clazz.getDeclaredFields();
        for (Field field : fields) {
            String typeName = field.getType().getName();
            assertFalse(
                    "TaskOptionsBottomSheetDialogFragment MUST NOT hold direct TaskRepository references (SSOT violation): " + field.getName(),
                    typeName.contains("TaskRepository")
            );
            assertFalse(
                    "TaskOptionsBottomSheetDialogFragment MUST NOT hold MainViewModel or SettingsViewModel references (SRP violation): " + field.getName(),
                    typeName.contains("MainViewModel") || typeName.contains("SettingsViewModel")
            );
            assertFalse(
                    "TaskOptionsBottomSheetDialogFragment MUST NOT hold service references: " + field.getName(),
                    typeName.contains("WhisperService") || typeName.contains("GeminiService")
            );
        }
    }
}
