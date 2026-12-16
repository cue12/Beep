package il.co.bensavit.beep;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;

import org.junit.Test;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;

import il.co.bensavit.beep.services.TranscriptionWorker;

/**
 * Architectural Guardrail Test enforcing SSOT, SRP, and UDF compliance across
 * ViewModels, Coordinators, Repositories, and WorkManager Workers.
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

    @Test
    public void testTaskExecutionCoordinatorDoesNotStoreProgressMap() {
        Class<TaskExecutionCoordinator> clazz = TaskExecutionCoordinator.class;
        Field[] fields = clazz.getDeclaredFields();
        for (Field field : fields) {
            assertFalse(
                    "TaskExecutionCoordinator MUST NOT maintain a duplicate progress map field: " + field.getName(),
                    field.getName().toLowerCase().contains("progressmap") || field.getName().toLowerCase().contains("progressbacking")
            );
        }
    }

    @Test
    public void testTaskExecutionCoordinatorDoesNotManageViewModelStore() {
        Class<TaskExecutionCoordinator> clazz = TaskExecutionCoordinator.class;
        Field[] fields = clazz.getDeclaredFields();
        for (Field field : fields) {
            assertFalse(
                    "TaskExecutionCoordinator MUST NOT hold internal ViewModelStore/Factory fields: " + field.getName(),
                    field.getType().getName().contains("ViewModelStore") || field.getType().getName().contains("TaskRunner")
            );
        }
    }

    @Test
    public void testTranscriptionTaskViewModelDoesNotContainStaticMutableState() {
        Class<TranscriptionTaskViewModel> clazz = TranscriptionTaskViewModel.class;
        Field[] fields = clazz.getDeclaredFields();
        for (Field field : fields) {
            if (Modifier.isStatic(field.getModifiers())) {
                assertFalse(
                        "TranscriptionTaskViewModel MUST NOT contain static mutable state or atomic counters: " + field.getName(),
                        field.getType().getName().contains("MutableLiveData") || field.getName().contains("ActiveTranscription")
                );
            }
        }
    }

    @Test
    public void testTranscriptionWorkerDoesNotCallUIRuntimeUtils() {
        Class<TranscriptionWorker> clazz = TranscriptionWorker.class;
        Field[] fields = clazz.getDeclaredFields();
        for (Field field : fields) {
            assertFalse(
                    "TranscriptionWorker MUST NOT hold references to UI runtime utils: " + field.getName(),
                    field.getType().getName().contains("VibrationUtils")
            );
        }
    }
}
