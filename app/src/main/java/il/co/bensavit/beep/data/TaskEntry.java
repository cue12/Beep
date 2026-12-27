package il.co.bensavit.beep.data;

import androidx.annotation.Nullable;

import java.io.File;

/**
 * Persistent data entity representing a transcription task, tracking status, result text,
 * WorkManager work ID, model name, self-contained {@link TaskExecutionConfig}, and section
 * expansion preferences across app relaunches.
 *
 * <p><b>Architecture Metadata:</b></p>
 * <ul>
 *   <li><b>Threading Model:</b> Main Thread / Guarded by TaskRepository - Plain mutable data entity</li>
 *   <li><b>Singleton / Scope:</b> Not a Singleton (Data Entity instance)</li>
 *   <li><b>Architectural Role:</b> Encrypted Task Data Entity</li>
 *   <li><b>Statefulness:</b> Stateful (Mutable task state fields serialized to EncryptedSharedPreferences)</li>
 * </ul>
 */
public class TaskEntry {
    @Deprecated
    public enum Status { RUNNING, SUCCEEDED, FAILED, CANCELLED }

    public File file;
    public final String taskKey;
    public TaskStatus status;
    public String resultText;
    public String workId;
    public long elapsedTimeMs;
    public boolean isSummaryExpanded;
    public boolean isTranscriptionExpanded;
    public String modelName;
    public long timestamp;
    public String taskLogs;
    public String progressMsg;
    public long runStartTimeMs;
    @Nullable
    public TaskExecutionConfig executionConfig;

    public TaskEntry(File file, String taskKey) {
        this(file, taskKey, TaskStatus.RUNNING, null, null, 0, true, true, null, System.currentTimeMillis(), null, null, null);
    }

    public TaskEntry(File file, String taskKey, TaskStatus status, String resultText, String workId, long elapsedTimeMs) {
        this(file, taskKey, status, resultText, workId, elapsedTimeMs, true, true, null, System.currentTimeMillis(), null, null, null);
    }

    public TaskEntry(File file, String taskKey, TaskStatus status, String resultText, String workId, long elapsedTimeMs, boolean isSummaryExpanded, boolean isTranscriptionExpanded) {
        this(file, taskKey, status, resultText, workId, elapsedTimeMs, isSummaryExpanded, isTranscriptionExpanded, null, System.currentTimeMillis(), null, null, null);
    }

    public TaskEntry(File file, String taskKey, TaskStatus status, String resultText, String workId, long elapsedTimeMs, boolean isSummaryExpanded, boolean isTranscriptionExpanded, String modelName) {
        this(file, taskKey, status, resultText, workId, elapsedTimeMs, isSummaryExpanded, isTranscriptionExpanded, modelName, System.currentTimeMillis(), null, null, null);
    }

    public TaskEntry(File file, String taskKey, TaskStatus status, String resultText, String workId, long elapsedTimeMs, boolean isSummaryExpanded, boolean isTranscriptionExpanded, String modelName, long timestamp) {
        this(file, taskKey, status, resultText, workId, elapsedTimeMs, isSummaryExpanded, isTranscriptionExpanded, modelName, timestamp, null, null, null);
    }

    public TaskEntry(File file, String taskKey, TaskStatus status, String resultText, String workId, long elapsedTimeMs, boolean isSummaryExpanded, boolean isTranscriptionExpanded, String modelName, long timestamp, String taskLogs) {
        this(file, taskKey, status, resultText, workId, elapsedTimeMs, isSummaryExpanded, isTranscriptionExpanded, modelName, timestamp, taskLogs, null, null);
    }

    public TaskEntry(File file, String taskKey, TaskStatus status, String resultText, String workId, long elapsedTimeMs, boolean isSummaryExpanded, boolean isTranscriptionExpanded, String modelName, long timestamp, String taskLogs, String progressMsg) {
        this(file, taskKey, status, resultText, workId, elapsedTimeMs, isSummaryExpanded, isTranscriptionExpanded, modelName, timestamp, taskLogs, progressMsg, null);
    }

    public TaskEntry(File file, String taskKey, TaskStatus status, String resultText, String workId, long elapsedTimeMs, boolean isSummaryExpanded, boolean isTranscriptionExpanded, String modelName, long timestamp, String taskLogs, String progressMsg, @Nullable TaskExecutionConfig executionConfig) {
        this(file, taskKey, status, resultText, workId, elapsedTimeMs, isSummaryExpanded, isTranscriptionExpanded, modelName, timestamp, taskLogs, progressMsg, executionConfig, 0L);
    }

    public TaskEntry(File file, String taskKey, TaskStatus status, String resultText, String workId, long elapsedTimeMs, boolean isSummaryExpanded, boolean isTranscriptionExpanded, String modelName, long timestamp, String taskLogs, String progressMsg, @Nullable TaskExecutionConfig executionConfig, long runStartTimeMs) {
        this.file = file;
        this.taskKey = taskKey;
        this.status = status != null ? status : TaskStatus.RUNNING;
        this.resultText = resultText;
        this.workId = workId;
        this.elapsedTimeMs = elapsedTimeMs;
        this.isSummaryExpanded = isSummaryExpanded;
        this.isTranscriptionExpanded = isTranscriptionExpanded;
        this.modelName = modelName;
        this.timestamp = timestamp > 0 ? timestamp : System.currentTimeMillis();
        this.taskLogs = taskLogs;
        this.progressMsg = progressMsg;
        this.executionConfig = executionConfig;
        this.runStartTimeMs = Math.max(0L, runStartTimeMs);
    }

    public TaskEntry(TaskEntry other) {
        this(other.file, other.taskKey, other.status, other.resultText, other.workId, other.elapsedTimeMs, other.isSummaryExpanded, other.isTranscriptionExpanded, other.modelName, other.timestamp, other.taskLogs, other.progressMsg, other.executionConfig, other.runStartTimeMs);
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (!(o instanceof TaskEntry entry)) return false;
        return elapsedTimeMs == entry.elapsedTimeMs
                && isSummaryExpanded == entry.isSummaryExpanded
                && isTranscriptionExpanded == entry.isTranscriptionExpanded
                && timestamp == entry.timestamp
                && runStartTimeMs == entry.runStartTimeMs
                && java.util.Objects.equals(file, entry.file)
                && java.util.Objects.equals(taskKey, entry.taskKey)
                && status == entry.status
                && java.util.Objects.equals(resultText, entry.resultText)
                && java.util.Objects.equals(workId, entry.workId)
                && java.util.Objects.equals(modelName, entry.modelName)
                && java.util.Objects.equals(taskLogs, entry.taskLogs)
                && java.util.Objects.equals(progressMsg, entry.progressMsg)
                && java.util.Objects.equals(executionConfig, entry.executionConfig);
    }

    @Override
    public int hashCode() {
        return java.util.Objects.hash(file, taskKey, status, resultText, workId, elapsedTimeMs, isSummaryExpanded, isTranscriptionExpanded, modelName, timestamp, taskLogs, progressMsg, executionConfig, runStartTimeMs);
    }
}
