package il.co.bensavit.beep;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.Locale;

import il.co.bensavit.beep.services.TranscriptionWorker;
import il.co.bensavit.beep.ui.TutorialManager;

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
                    method.getName().toLowerCase(Locale.ROOT).contains("workinfo")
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
                    field.getName().toLowerCase(Locale.ROOT).contains("progressmap") || field.getName().toLowerCase(Locale.ROOT).contains("progressbacking")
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

    @Test
    public void testNativeWhisperExecutorDoesNotDependOnSettingsManager() {
        assertZeroDependencyOnSettingsManager(il.co.bensavit.beep.services.NativeWhisperExecutor.class);
    }

    @Test
    public void testExecutionPipelineHasZeroDependencyOnSettingsManager() {
        assertZeroDependencyOnSettingsManager(TranscriptionWorker.class);
        assertZeroDependencyOnSettingsManager(il.co.bensavit.beep.services.engine.TranscriptionEngine.class);
        assertZeroDependencyOnSettingsManager(il.co.bensavit.beep.services.engine.LocalWhisperEngine.class);
        assertZeroDependencyOnSettingsManager(il.co.bensavit.beep.services.engine.GeminiApiEngine.class);
        assertZeroDependencyOnSettingsManager(il.co.bensavit.beep.services.NativeWhisperExecutor.class);
    }

    @Test
    public void testTutorialManagerDoesNotDependOnModelDownloadOrBareState() {
        Class<TutorialManager> clazz = TutorialManager.class;
        assertNotNull("TutorialManager class should exist", clazz);

        for (Field field : clazz.getDeclaredFields()) {
            String fieldType = field.getType().getName();
            assertFalse(
                    "TutorialManager MUST NOT hold model download/repository fields (SRP violation): " + field.getName(),
                    fieldType.contains("ModelDownloadManager") || fieldType.contains("ModelRepository")
            );
        }

        for (Method method : clazz.getDeclaredMethods()) {
            String lower = method.getName().toLowerCase(Locale.ROOT);
            assertFalse(
                    "TutorialManager MUST NOT contain setup or download helper methods (SRP violation): " + method.getName(),
                    lower.contains("setup") || lower.contains("download")
            );
            for (Class<?> paramType : method.getParameterTypes()) {
                String paramName = paramType.getName();
                assertFalse(
                        "TutorialManager#" + method.getName() + " MUST NOT accept model download/repository types (SRP violation)",
                        paramName.contains("ModelDownloadManager") || paramName.contains("ModelRepository")
                );
            }
        }

        for (Method listenerMethod : TutorialManager.TutorialListener.class.getDeclaredMethods()) {
            String lower = listenerMethod.getName().toLowerCase(Locale.ROOT);
            assertFalse(
                    "TutorialListener MUST NOT expose setup or download callbacks (SRP violation): " + listenerMethod.getName(),
                    lower.contains("setup") || lower.contains("download")
            );
        }
    }

    private static void assertZeroDependencyOnSettingsManager(Class<?> clazz) {
        for (Field field : clazz.getDeclaredFields()) {
            assertFalse(
                    clazz.getSimpleName() + " MUST NOT hold SettingsManager fields: " + field.getName(),
                    field.getType().getName().contains("SettingsManager")
            );
        }
        for (java.lang.reflect.Constructor<?> ctor : clazz.getDeclaredConstructors()) {
            for (Class<?> paramType : ctor.getParameterTypes()) {
                assertFalse(
                        clazz.getSimpleName() + " constructor MUST NOT accept SettingsManager",
                        paramType.getName().contains("SettingsManager")
                );
            }
        }
        for (Method method : clazz.getDeclaredMethods()) {
            assertFalse(
                    clazz.getSimpleName() + "#" + method.getName() + " MUST NOT return SettingsManager",
                    method.getReturnType().getName().contains("SettingsManager")
            );
            for (Class<?> paramType : method.getParameterTypes()) {
                assertFalse(
                        clazz.getSimpleName() + "#" + method.getName() + " MUST NOT accept SettingsManager",
                        paramType.getName().contains("SettingsManager")
                );
            }
        }
    }

    @Test
    public void testTranscriptionWorkerDoesNotSerializeApiKeysInWorkData() {
        Class<TranscriptionWorker> clazz = TranscriptionWorker.class;
        for (Field field : clazz.getDeclaredFields()) {
            assertFalse(
                    "TranscriptionWorker MUST NOT define WorkManager Data keys for API secrets (rely on encrypted TaskRepository TaskExecutionConfig): " + field.getName(),
                    field.getName().toUpperCase(Locale.ROOT).contains("API_KEY")
            );
        }
    }

    @Test
    public void testModelRepositoryExposesLocalImportContract() throws NoSuchMethodException {
        Class<il.co.bensavit.beep.data.ModelRepository> clazz = il.co.bensavit.beep.data.ModelRepository.class;
        assertNotNull(clazz.getMethod("importModelFromUri", android.net.Uri.class, il.co.bensavit.beep.data.ModelRepository.ModelLoadCallback.class));
        assertNotNull(clazz.getMethod("resolveFileNameFromUri", android.content.Context.class, android.net.Uri.class));
    }

    @Test
    public void testModelInitializerIsStatelessAndOperatesOnSSOT() {
        Class<il.co.bensavit.beep.data.ModelInitializer> clazz = il.co.bensavit.beep.data.ModelInitializer.class;
        assertNotNull("ModelInitializer class should exist", clazz);

        for (Field field : clazz.getDeclaredFields()) {
            if (!Modifier.isStatic(field.getModifiers())) {
                assertTrue(
                        "ModelInitializer fields MUST be final dependencies (stateless manager): " + field.getName(),
                        Modifier.isFinal(field.getModifiers())
                );
            }
        }
    }
}
