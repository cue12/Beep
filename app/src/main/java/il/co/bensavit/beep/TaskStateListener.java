package il.co.bensavit.beep;

import androidx.annotation.Keep;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.work.WorkInfo;

/**
 * Listener interface decoupling transient WorkManager progress and completion events in
 * {@link TranscriptionTaskViewModel} from task orchestration in {@link TaskExecutionCoordinator}.
 *
 * <p><b>Architecture Metadata:</b></p>
 * <ul>
 *   <li><b>Threading Model:</b> Main Thread / Callback</li>
 *   <li><b>Singleton / Scope:</b> N/A (Interface contract)</li>
 *   <li><b>Architectural Role:</b> Task Execution Event Callback Interface</li>
 *   <li><b>Statefulness:</b> Stateless Interface</li>
 * </ul>
 */
@Keep
public interface TaskStateListener {
    void onTaskProgress(
            @NonNull String taskKey,
            @Nullable String progressMessage,
            @Nullable String modelName
    );

    void onTaskFinished(
            @NonNull String taskKey,
            @NonNull WorkInfo.State finalState,
            @Nullable String outputResult,
            @Nullable String outputError,
            @Nullable String outputModelName,
            long fallbackElapsedMs
    );
}
