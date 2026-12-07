package il.co.bensavit.beep.data;

import androidx.annotation.Keep;

/**
 * Enumeration representing the global application execution state.
 *
 * <p>Enforces strict sequential execution (Single Source of Truth) across audio capture,
 * audio stitching, and model transcription.</p>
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
    STITCHING,
    TRANSCRIBING
}
