package il.co.bensavit.beep;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;

import org.junit.Test;

import java.lang.reflect.Method;

/**
 * Architectural Guardrail Test enforcing that Presentation Layer components
 * (ViewModels and Coordinators) do not observe transient WorkManager LiveData streams.
 *
 * <p><b>Architecture Contract:</b></p>
 * ViewModels MUST NOT observe transient WorkManager streams (`getWorkInfoByIdLiveData`).
 * All UI state flow MUST strictly originate from {@link il.co.bensavit.beep.data.TaskRepository} SSOT.
 */
public class ArchitectureContractTest {

    @Test
    public void testTranscriptionTaskViewModelDoesNotUseWorkInfoLiveData() {
        Class<TranscriptionTaskViewModel> clazz = TranscriptionTaskViewModel.class;
        assertNotNull("TranscriptionTaskViewModel class should exist", clazz);

        Method[] methods = clazz.getDeclaredMethods();
        for (Method method : methods) {
            assertFalse(
                    "TranscriptionTaskViewModel MUST NOT contain methods referencing WorkInfo observers or bindWorkInfoObserver: " + method.getName(),
                    method.getName().toLowerCase().contains("workinfo")
            );
        }
    }

    @Test
    public void testTaskExecutionCoordinatorDoesNotMapWorkInfoState() {
        Class<TaskExecutionCoordinator> clazz = TaskExecutionCoordinator.class;
        assertNotNull("TaskExecutionCoordinator class should exist", clazz);

        Method[] methods = clazz.getDeclaredMethods();
        for (Method method : methods) {
            assertFalse(
                    "TaskExecutionCoordinator MUST NOT map WorkInfo.State directly: " + method.getName(),
                    method.getName().equals("mapWorkStateToTaskStatus")
            );
        }
    }
}
