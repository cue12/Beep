package il.co.bensavit.beep.services;

/**
 * Concrete callback class for receiving transcription status, progress, success, and error events.
 *
 * <p><b>Architecture Metadata:</b></p>
 * <ul>
 *   <li><b>Threading Model:</b> Thread-Safe / Callback Interface</li>
 *   <li><b>Singleton / Scope:</b> N/A (Interface)</li>
 *   <li><b>Architectural Role:</b> Domain Service / Listener Interface</li>
 *   <li><b>Statefulness:</b> Stateless Interface</li>
 * </ul>
 */
public interface TranscriptionCallback {
  default void onProgress(String message) {}
  default void onLog(String message) {}
  default void onSuccess(String result) {}
  default void onError(String error) {}
}
