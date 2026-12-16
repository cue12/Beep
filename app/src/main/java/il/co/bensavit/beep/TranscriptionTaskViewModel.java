package il.co.bensavit.beep;

import android.app.Application;
import android.content.Context;

import androidx.annotation.Keep;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.lifecycle.AndroidViewModel;
import androidx.work.Constraints;
import androidx.work.Data;
import androidx.work.ExistingWorkPolicy;
import androidx.work.NetworkType;
import androidx.work.OneTimeWorkRequest;
import androidx.work.WorkManager;

import java.io.File;

import il.co.bensavit.beep.services.TranscriptionWorker;

/**
 * Utility ViewModel providing WorkManager helper methods for creating and enqueuing
 * transcription background requests.
 *
 * <p><b>Architecture Metadata:</b></p>
 * <ul>
 *   <li><b>Threading Model:</b> Main Thread (UI Thread / Submission Owner)</li>
 *   <li><b>Singleton / Scope:</b> ViewModel-Scoped (Activity ViewModel store scope)</li>
 *   <li><b>Architectural Role:</b> Presentation Helper / WorkManager Request Builder</li>
 *   <li><b>Statefulness:</b> Stateless (Task state flows strictly via TaskRepository SSOT)</li>
 * </ul>
 */
@Keep
public class TranscriptionTaskViewModel extends AndroidViewModel {

    public static final String TRANSCRIPTION_QUEUE_NAME = "beep_transcription_queue";

    public TranscriptionTaskViewModel(@NonNull Application application) {
        super(application);
    }

    @NonNull
    public static OneTimeWorkRequest createWorkRequest(
            @NonNull File file,
            @Nullable String language,
            boolean useGemini,
            @Nullable String taskKey
    ) {
        Data.Builder inputDataBuilder = new Data.Builder()
                .putString(TranscriptionWorker.KEY_FILE_PATH, file.getAbsolutePath())
                .putString(TranscriptionWorker.KEY_LANGUAGE, language != null ? language : "auto")
                .putBoolean(TranscriptionWorker.KEY_USE_GEMINI, useGemini);
        if (taskKey != null) {
            inputDataBuilder.putString(TranscriptionWorker.KEY_TASK_KEY, taskKey);
        }
        OneTimeWorkRequest.Builder builder = new OneTimeWorkRequest.Builder(TranscriptionWorker.class)
                .setInputData(inputDataBuilder.build());
        if (useGemini) {
            builder.setConstraints(new Constraints.Builder()
                    .setRequiredNetworkType(NetworkType.CONNECTED)
                    .build());
        }
        return builder.build();
    }

    public static void enqueueWork(@NonNull Context context, @NonNull OneTimeWorkRequest workRequest) {
        WorkManager.getInstance(context).enqueueUniqueWork(
                TRANSCRIPTION_QUEUE_NAME,
                ExistingWorkPolicy.APPEND_OR_REPLACE,
                workRequest
        );
    }
}
