package il.co.bensavit.beep.data;

import androidx.annotation.Keep;

/**
 * Enumeration representing the global application execution state.
 *
 * <p>Tracks state across parallel media preparation, active recording, and sequential model transcription execution.</p>
 *
 * <p><b>Architecture Metadata:</b></p>
 * <ul>
 *   <li><b>Threading Model:</b> Thread-Safe / Enum</li>
 *   <li><b>Singleton / Scope:</b> N/A (Enum constants)</li>
 *   <li><b>Architectural Role:</b> Global Execution State Enum</li>
 *   <li><b>Statefulness:</b> Immutable Enum</li>
 * </ul>
 */
@Keep
public enum AppExecutionState {
    IDLE,
    RECORDING,
    TRANSCRIBING
}
