package il.co.bensavit.beep.data;

import androidx.annotation.Keep;

/**
 * Enumeration representing the execution status of an audio transcription task.
 *
 * <p><b>Architecture Metadata:</b></p>
 * <ul>
 *   <li><b>Threading Model:</b> Thread-Safe / Enum</li>
 *   <li><b>Singleton / Scope:</b> N/A (Enum constants)</li>
 *   <li><b>Architectural Role:</b> Task Execution State Enum</li>
 *   <li><b>Statefulness:</b> Immutable Enum</li>
 * </ul>
 */
@Keep
public enum TaskStatus {
    RUNNING,
    SUCCEEDED,
    FAILED,
    CANCELLED,
    MODEL_MISSING
}
