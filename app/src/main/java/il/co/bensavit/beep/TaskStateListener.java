package il.co.bensavit.beep;

import androidx.annotation.Keep;

import il.co.bensavit.beep.data.TaskEntry;
import il.co.bensavit.beep.data.TaskStatus;

/**
 * Listener interface for decoupling task state updates in {@link TranscriptionTaskViewModel}
 * from concrete ViewModel implementations.
 *
 * <p><b>Architecture Metadata:</b></p>
 * <ul>
 *   <li><b>Threading Model:</b> Main Thread / Thread-Safe Callback Interface</li>
 *   <li><b>Singleton / Scope:</b> N/A (Interface contract)</li>
 *   <li><b>Architectural Role:</b> UI Event Listener Interface</li>
 *   <li><b>Statefulness:</b> Stateless Interface</li>
 * </ul>
 */
@Keep
public interface TaskStateListener {
    TaskEntry getTaskEntry(String taskKey);
    void updateTaskWorkId(String taskKey, String workId);
    void updateTaskModelName(String taskKey, String modelName);
    void updateTaskResult(String taskKey, TaskStatus status, String resultText, long elapsedTimeMs);
}

