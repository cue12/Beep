package il.co.bensavit.beep.ui.adapter;

import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;

import androidx.annotation.NonNull;
import androidx.lifecycle.LifecycleOwner;
import androidx.recyclerview.widget.DiffUtil;
import androidx.recyclerview.widget.ListAdapter;

import java.util.Objects;

import il.co.bensavit.beep.MainViewModel;
import il.co.bensavit.beep.R;
import il.co.bensavit.beep.data.TaskEntry;

/**
 * RecyclerView ListAdapter managing transcription task item view binding and payload updates.
 *
 * <p><b>Architecture Metadata:</b></p>
 * <ul>
 *   <li><b>Threading Model:</b> Main Thread (UI Thread)</li>
 *   <li><b>Singleton / Scope:</b> Not a Singleton (RecyclerView ListAdapter)</li>
 *   <li><b>Architectural Role:</b> Presentation View / List Adapter</li>
 *   <li><b>Statefulness:</b> Stateful (Manages task list items and diffing payloads)</li>
 * </ul>
 */
public class TranscriptionTaskAdapter extends ListAdapter<TaskEntry, TranscriptionTaskViewHolder> {

    public static final String PAYLOAD_EXPANSION_CHANGED = "payload_expansion_changed";

    private final LifecycleOwner lifecycleOwner;
    private final MainViewModel mainViewModel;
    private final TaskActionListener actionListener;

    private static final DiffUtil.ItemCallback<TaskEntry> DIFF_CALLBACK =
            new DiffUtil.ItemCallback<TaskEntry>() {
                @Override
                public boolean areItemsTheSame(@NonNull TaskEntry oldItem, @NonNull TaskEntry newItem) {
                    return Objects.equals(oldItem.taskKey, newItem.taskKey);
                }

                @Override
                public boolean areContentsTheSame(@NonNull TaskEntry oldItem, @NonNull TaskEntry newItem) {
                    return Objects.equals(oldItem.status, newItem.status)
                            && Objects.equals(oldItem.resultText, newItem.resultText)
                            && Objects.equals(oldItem.file, newItem.file)
                            && Objects.equals(oldItem.modelName, newItem.modelName)
                            && oldItem.elapsedTimeMs == newItem.elapsedTimeMs
                            && Objects.equals(oldItem.workId, newItem.workId)
                            && oldItem.isSummaryExpanded == newItem.isSummaryExpanded
                            && oldItem.isTranscriptionExpanded == newItem.isTranscriptionExpanded
                            && oldItem.timestamp == newItem.timestamp;
                }

                @androidx.annotation.Nullable
                @Override
                public Object getChangePayload(@NonNull TaskEntry oldItem, @NonNull TaskEntry newItem) {
                    if (Objects.equals(oldItem.status, newItem.status)
                            && Objects.equals(oldItem.resultText, newItem.resultText)
                            && Objects.equals(oldItem.file, newItem.file)
                            && Objects.equals(oldItem.modelName, newItem.modelName)
                            && oldItem.elapsedTimeMs == newItem.elapsedTimeMs
                            && Objects.equals(oldItem.workId, newItem.workId)
                            && oldItem.timestamp == newItem.timestamp
                            && (oldItem.isSummaryExpanded != newItem.isSummaryExpanded || oldItem.isTranscriptionExpanded != newItem.isTranscriptionExpanded)) {
                        return PAYLOAD_EXPANSION_CHANGED;
                    }
                    return super.getChangePayload(oldItem, newItem);
                }
            };

    public TranscriptionTaskAdapter(@NonNull LifecycleOwner lifecycleOwner,
                                    @NonNull MainViewModel mainViewModel,
                                    @NonNull TaskActionListener actionListener) {
        super(DIFF_CALLBACK);
        this.lifecycleOwner = lifecycleOwner;
        this.mainViewModel = mainViewModel;
        this.actionListener = actionListener;
    }

    @NonNull
    @Override
    public TranscriptionTaskViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        View view = LayoutInflater.from(parent.getContext())
                .inflate(R.layout.item_transcription_task, parent, false);
        return new TranscriptionTaskViewHolder(view);
    }

    @Override
    public void onBindViewHolder(@NonNull TranscriptionTaskViewHolder holder, int position) {
        holder.bind(getItem(position), lifecycleOwner, mainViewModel, actionListener);
    }

    @Override
    public void onBindViewHolder(@NonNull TranscriptionTaskViewHolder holder, int position, @NonNull java.util.List<Object> payloads) {
        if (!payloads.isEmpty()) {
            for (Object payload : payloads) {
                if (PAYLOAD_EXPANSION_CHANGED.equals(payload)) {
                    holder.bindExpansionState(getItem(position));
                    return;
                }
            }
        }
        super.onBindViewHolder(holder, position, payloads);
    }

    @Override
    public void onViewRecycled(@NonNull TranscriptionTaskViewHolder holder) {
        super.onViewRecycled(holder);
        holder.unbind();
    }

    public boolean hasTasksWithResult() {
        for (int i = 0; i < getItemCount(); i++) {
            TaskEntry entry = getItem(i);
            if (entry != null && entry.resultText != null && !entry.resultText.isEmpty()) {
                return true;
            }
        }
        return false;
    }
}
