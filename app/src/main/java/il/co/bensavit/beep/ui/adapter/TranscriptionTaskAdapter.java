package il.co.bensavit.beep.ui.adapter;

import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.DiffUtil;
import androidx.recyclerview.widget.ListAdapter;

import java.util.List;
import java.util.Objects;

import il.co.bensavit.beep.R;

/**
 * Stateless RecyclerView ListAdapter diffing immutable {@link TaskCardUiState} snapshots
 * and dispatching granular payloads to {@link TranscriptionTaskViewHolder} for flicker-free updates.
 *
 * <p><b>Architecture Metadata:</b></p>
 * <ul>
 *   <li><b>Threading Model:</b> Main Thread (UI Thread) with background DiffUtil computation</li>
 *   <li><b>Singleton / Scope:</b> Not a Singleton (RecyclerView ListAdapter)</li>
 *   <li><b>Architectural Role:</b> Presentation View / List Adapter</li>
 *   <li><b>Statefulness:</b> Stateful (Manages AsyncListDiffer snapshot list only)</li>
 * </ul>
 */
public class TranscriptionTaskAdapter extends ListAdapter<TaskCardUiState, TranscriptionTaskViewHolder> {

    private final TaskActionListener actionListener;

    private static final DiffUtil.ItemCallback<TaskCardUiState> DIFF_CALLBACK =
            new DiffUtil.ItemCallback<>() {
                @Override
                public boolean areItemsTheSame(@NonNull TaskCardUiState oldItem, @NonNull TaskCardUiState newItem) {
                    return Objects.equals(oldItem.taskKey, newItem.taskKey);
                }

                @Override
                public boolean areContentsTheSame(@NonNull TaskCardUiState oldItem, @NonNull TaskCardUiState newItem) {
                    return oldItem.equals(newItem);
                }

                @NonNull
                @Override
                public Object getChangePayload(@NonNull TaskCardUiState oldItem, @NonNull TaskCardUiState newItem) {
                    return TaskCardUiStateMapper.resolveChangePayload(oldItem, newItem);
                }
            };

    public TranscriptionTaskAdapter(@NonNull TaskActionListener actionListener) {
        super(DIFF_CALLBACK);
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
        holder.bind(getItem(position), actionListener);
    }

    @Override
    public void onBindViewHolder(
            @NonNull TranscriptionTaskViewHolder holder,
            int position,
            @NonNull List<Object> payloads
    ) {
        if (!payloads.isEmpty()) {
            TaskCardUiState item = getItem(position);
            boolean handledOnlyExpansion = true;
            boolean handledOnlyProgress = true;

            for (Object payload : payloads) {
                if (!TaskCardUiStateMapper.PAYLOAD_EXPANSION_CHANGED.equals(payload)) {
                    handledOnlyExpansion = false;
                }
                if (!TaskCardUiStateMapper.PAYLOAD_PROGRESS_CHANGED.equals(payload)) {
                    handledOnlyProgress = false;
                }
            }

            if (handledOnlyExpansion) {
                holder.bindExpansion(item, true);
                return;
            }
            if (handledOnlyProgress) {
                holder.bindProgress(item);
                return;
            }
            holder.bind(item, actionListener);
            return;
        }
        super.onBindViewHolder(holder, position, payloads);
    }

    @Override
    public void onViewAttachedToWindow(@NonNull TranscriptionTaskViewHolder holder) {
        super.onViewAttachedToWindow(holder);
        holder.onAttached();
    }

    @Override
    public void onViewDetachedFromWindow(@NonNull TranscriptionTaskViewHolder holder) {
        holder.onDetached();
        super.onViewDetachedFromWindow(holder);
    }

    @Override
    public void onViewRecycled(@NonNull TranscriptionTaskViewHolder holder) {
        holder.onDetached();
        super.onViewRecycled(holder);
    }
}
