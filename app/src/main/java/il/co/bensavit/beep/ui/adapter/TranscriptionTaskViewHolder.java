package il.co.bensavit.beep.ui.adapter;

import android.content.Context;
import android.text.method.LinkMovementMethod;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.appcompat.widget.PopupMenu;
import androidx.core.text.HtmlCompat;
import androidx.recyclerview.widget.RecyclerView;
import androidx.transition.TransitionManager;

import com.google.android.material.button.MaterialButton;
import com.google.android.material.progressindicator.CircularProgressIndicator;

import java.util.Objects;
import java.util.regex.Pattern;

import il.co.bensavit.beep.R;
import il.co.bensavit.beep.data.TaskStatus;
import il.co.bensavit.beep.services.TranscriptionWorker;
import il.co.bensavit.beep.ui.anim.LightTextureDrawable;
import il.co.bensavit.beep.ui.anim.ShimmerDrawable;
import il.co.bensavit.beep.utils.FileUtils;
import il.co.bensavit.beep.utils.ModelUtils;

/**
 * Stateless ViewHolder responsible solely for rendering immutable {@link TaskCardUiState}
 * snapshots into task card views and forwarding user gestures through {@link TaskActionListener}.
 * Holds zero LiveData observers, zero ViewModel references, and zero dialog builders.
 *
 * <p><b>Architecture Metadata:</b></p>
 * <ul>
 *   <li><b>Threading Model:</b> Main Thread (UI Thread)</li>
 *   <li><b>Singleton / Scope:</b> Not a Singleton (RecyclerView ViewHolder)</li>
 *   <li><b>Architectural Role:</b> Presentation View Component / Stateless ViewHolder</li>
 *   <li><b>Statefulness:</b> Stateless wrt domain state (Caches only last bound item reference for in-place diffing)</li>
 * </ul>
 */
public class TranscriptionTaskViewHolder extends RecyclerView.ViewHolder {

    private static final Pattern HTML_TAG_PATTERN = Pattern.compile("<[a-zA-Z/][^>]*>");

    private final TextView fileNameTv;
    private final TextView percentTv;
    private final TextView elapsedTimeTv;
    private final CircularProgressIndicator progressBar;
    private final TextView statusTv;

    private final View resultContainer;
    private final View structuredContainer;
    private final View summaryContainer;
    private final View summaryHeader;
    private final ImageView summaryChevron;
    private final TextView summaryBody;

    private final View transcriptionContainer;
    private final View transcriptionHeader;
    private final ImageView transcriptionChevron;
    private final TextView transcriptionBody;

    private final TextView resultTv;
    private final MaterialButton maximizeBtn;
    private final MaterialButton playTaskAudioBtn;

    @Nullable
    private TaskCardUiState boundItem;
    @Nullable
    private String boundRenderedResultText;

    public TranscriptionTaskViewHolder(@NonNull View itemView) {
        super(itemView);
        View taskCard = itemView.findViewById(R.id.task_card);
        LightTextureDrawable.attachTo(taskCard);
        ShimmerDrawable.attachTo(taskCard);

        fileNameTv = itemView.findViewById(R.id.text_filename);
        percentTv = itemView.findViewById(R.id.text_progress_percent);
        elapsedTimeTv = itemView.findViewById(R.id.text_elapsed_time);
        progressBar = itemView.findViewById(R.id.task_progress_bar);
        statusTv = itemView.findViewById(R.id.text_status);

        resultContainer = itemView.findViewById(R.id.container_result);
        structuredContainer = itemView.findViewById(R.id.container_result_structured);
        summaryContainer = itemView.findViewById(R.id.container_summary);
        summaryHeader = itemView.findViewById(R.id.header_summary);
        summaryChevron = itemView.findViewById(R.id.icon_summary_chevron);
        summaryBody = itemView.findViewById(R.id.text_summary_body);

        transcriptionContainer = itemView.findViewById(R.id.container_transcription);
        transcriptionHeader = itemView.findViewById(R.id.header_transcription);
        transcriptionChevron = itemView.findViewById(R.id.icon_transcription_chevron);
        transcriptionBody = itemView.findViewById(R.id.text_transcription_body);

        resultTv = itemView.findViewById(R.id.text_result);
        maximizeBtn = itemView.findViewById(R.id.button_maximize);
        playTaskAudioBtn = itemView.findViewById(R.id.button_play_task_audio);

        summaryBody.setMovementMethod(LinkMovementMethod.getInstance());
        transcriptionBody.setMovementMethod(LinkMovementMethod.getInstance());
        resultTv.setMovementMethod(LinkMovementMethod.getInstance());
    }

    public void bind(@NonNull TaskCardUiState item, @NonNull TaskActionListener actionListener) {
        boolean isSameTask = boundItem != null && Objects.equals(boundItem.taskKey, item.taskKey);
        if (!isSameTask) {
            TransitionManager.endTransitions((ViewGroup) itemView);
            hideResultViews();
            boundRenderedResultText = null;
        }
        boundItem = item;

        Context context = itemView.getContext();
        fileNameTv.setText(item.fileName);

        if (item.isRunning()) {
            hideResultViews();
            boundRenderedResultText = null;
            elapsedTimeTv.setVisibility(View.GONE);
            bindProgress(item);
        } else {
            progressBar.setVisibility(View.GONE);
            percentTv.setVisibility(View.GONE);
            bindElapsedTime(context, item.elapsedTimeMs);

            statusTv.setText(formatTerminalStatusText(context, item));
            if (item.hasSucceededResult()) {
                bindSucceededResult(item);
            } else {
                hideResultViews();
                boundRenderedResultText = null;
            }
        }

        if (playTaskAudioBtn != null) {
            boolean isNonAudio = item.file != null && (FileUtils.isImageFile(item.file.getName()) || FileUtils.isTextFile(item.file.getName()));
            playTaskAudioBtn.setVisibility(isNonAudio ? View.GONE : View.VISIBLE);
            playTaskAudioBtn.setOnClickListener(v -> {
                if (boundItem != null) {
                    actionListener.onPlayAudioRequested(boundItem);
                }
            });
        }

        if (item.isModelMissing()) {
            itemView.setOnClickListener(v -> {
                if (boundItem != null) {
                    actionListener.onPendingModelTaskClicked(boundItem);
                }
            });
        } else {
            itemView.setOnClickListener(null);
        }

        itemView.setOnLongClickListener(v -> {
            if (boundItem != null) {
                actionListener.onTaskLongClicked(boundItem);
            }
            return true;
        });

        summaryHeader.setOnClickListener(v -> {
            if (boundItem != null) {
                actionListener.onToggleSummaryRequested(boundItem.taskKey);
            }
        });

        transcriptionHeader.setOnClickListener(v -> {
            if (boundItem != null) {
                actionListener.onToggleTranscriptionRequested(boundItem.taskKey);
            }
        });

        maximizeBtn.setOnClickListener(v -> {
            if (boundItem != null) {
                actionListener.onToggleCardExpandedRequested(boundItem.taskKey);
            }
        });

        maximizeBtn.setOnLongClickListener(v -> {
            if (boundItem != null) {
                showTaskCardContextMenu(v, boundItem.taskKey, actionListener);
            }
            return true;
        });

        View.OnLongClickListener copyListener = v -> {
            if (boundItem == null) return true;
            String copyText = "";
            if (v instanceof TextView textView) {
                CharSequence text = textView.getText();
                if (text != null && text.length() > 0) {
                    copyText = text.toString();
                }
            }
            if (copyText.isEmpty() && boundItem.rawResultText != null) {
                copyText = TaskResultParser.stripHtml(boundItem.rawResultText);
            }
            if (!copyText.isEmpty()) {
                actionListener.onCopyTextRequested(copyText);
            }
            return true;
        };
        summaryBody.setOnLongClickListener(copyListener);
        transcriptionBody.setOnLongClickListener(copyListener);
        resultTv.setOnLongClickListener(copyListener);
    }

    public void bindProgress(@NonNull TaskCardUiState item) {
        boundItem = item;
        Context context = itemView.getContext();
        TaskProgress progress = item.progress;

        progressBar.setVisibility(View.VISIBLE);
        if (progress.isModelSelectedStatus) {
            percentTv.setVisibility(View.GONE);
            if (!progressBar.isIndeterminate()) {
                progressBar.setIndeterminate(true);
            }
            String displayName = ModelUtils.formatModelDisplayName(context, item.resolvedModelName);
            statusTv.setText(context.getString(R.string.model_subtitle, displayName));
        } else if (!progress.isIndeterminate()) {
            percentTv.setText(progress.percent + "%");
            percentTv.setVisibility(View.VISIBLE);
            if (progressBar.isIndeterminate()) {
                progressBar.setIndeterminate(false);
            }
            progressBar.setProgress(progress.percent, true);
            statusTv.setText(R.string.transcribing_progress);
        } else {
            percentTv.setVisibility(View.GONE);
            if (!progressBar.isIndeterminate()) {
                progressBar.setIndeterminate(true);
            }
            statusTv.setText(formatRunningStatusText(context, item));
        }
    }

    @NonNull
    static String formatRunningStatusText(@NonNull Context context, @NonNull TaskCardUiState item) {
        TaskProgress progress = item.progress;
        if (progress.isModelSelectedStatus) {
            String displayName = ModelUtils.formatModelDisplayName(context, item.resolvedModelName);
            return context.getResources().getString(R.string.model_subtitle, displayName);
        }
        if (!progress.isIndeterminate()) {
            return context.getResources().getString(R.string.transcribing_progress);
        }
        if (progress.message != null && !progress.message.isEmpty()) {
            return progress.message;
        }
        return context.getResources().getString(R.string.transcription_starting);
    }

    public void bindExpansion(@NonNull TaskCardUiState item, boolean animate) {
        boundItem = item;
        if (!item.hasSucceededResult()) {
            resultContainer.setVisibility(View.GONE);
            return;
        }
        boolean isSummaryExpanded = item.isSummaryExpanded;
        boolean isTranscriptionExpanded = item.isTranscriptionExpanded;
        boolean isCardExpanded = item.isCardExpanded();

        if (animate) {
            TransitionManager.beginDelayedTransition((ViewGroup) itemView);
        }

        resultContainer.setVisibility(isCardExpanded ? View.VISIBLE : View.GONE);
        maximizeBtn.setText(isCardExpanded ? R.string.button_minimize_task : R.string.button_maximize_task);

        if (summaryContainer.getVisibility() != View.GONE) {
            summaryBody.setVisibility(isSummaryExpanded ? View.VISIBLE : View.GONE);
            applyChevronRotation(summaryChevron, isSummaryExpanded, animate);
        }
        if (transcriptionContainer.getVisibility() != View.GONE) {
            transcriptionBody.setVisibility(isTranscriptionExpanded ? View.VISIBLE : View.GONE);
            applyChevronRotation(transcriptionChevron, isTranscriptionExpanded, animate);
        }
    }

    private void bindSucceededResult(@NonNull TaskCardUiState item) {
        maximizeBtn.setVisibility(View.VISIBLE);

        if (!Objects.equals(boundRenderedResultText, item.rawResultText)) {
            boundRenderedResultText = item.rawResultText;
            TaskResultParser.ParsedTaskResult parsed = item.parsedResult;
            if (parsed.isStructured) {
                structuredContainer.setVisibility(View.VISIBLE);
                resultTv.setVisibility(View.GONE);

                TextView summaryHeaderTv = summaryHeader.findViewById(R.id.text_summary_header);

                if (parsed.hasSummary()) {
                    summaryContainer.setVisibility(View.VISIBLE);
                    if (summaryHeaderTv != null) {
                        summaryHeaderTv.setText(R.string.header_summary);
                    }
                    summaryBody.setText(formatHtmlText(parsed.summaryText));
                } else if (parsed.hasDescription()) {
                    summaryContainer.setVisibility(View.VISIBLE);
                    if (summaryHeaderTv != null) {
                        summaryHeaderTv.setText(R.string.header_description);
                    }
                    summaryBody.setText(formatHtmlText(parsed.descriptionText));
                } else {
                    summaryContainer.setVisibility(View.GONE);
                }

                if (parsed.hasTranscription()) {
                    transcriptionContainer.setVisibility(View.VISIBLE);
                    transcriptionBody.setText(formatHtmlText(parsed.transcriptionText));
                } else {
                    transcriptionContainer.setVisibility(View.GONE);
                }
            } else {
                structuredContainer.setVisibility(View.GONE);
                summaryContainer.setVisibility(View.GONE);
                transcriptionContainer.setVisibility(View.GONE);
                resultTv.setVisibility(View.VISIBLE);
                resultTv.setText(formatHtmlText(parsed.plainResultText));
            }
        }

        bindExpansion(item, false);
    }

    private void bindElapsedTime(@NonNull Context context, long elapsedMs) {
        if (elapsedMs > 0) {
            long secs = (elapsedMs / 1000) % 60;
            long mins = (elapsedMs / (1000 * 60)) % 60;
            long tenths = (elapsedMs % 1000) / 100;
            elapsedTimeTv.setText(context.getString(R.string.elapsed_time_format, mins, secs, tenths));
            elapsedTimeTv.setVisibility(View.VISIBLE);
        } else {
            elapsedTimeTv.setVisibility(View.GONE);
        }
    }

    @NonNull
    static String formatTerminalStatusText(@NonNull Context context, @NonNull TaskCardUiState item) {
        if (item.status == TaskStatus.MODEL_MISSING) {
            return context.getResources().getString(R.string.model_not_loaded_title);
        }
        if (item.status == TaskStatus.SUCCEEDED) {
            String displayName = ModelUtils.formatModelDisplayName(context, item.resolvedModelName);
            return context.getResources().getString(R.string.transcription_complete, displayName);
        }
        if (item.status == TaskStatus.CANCELLED) {
            return context.getResources().getString(R.string.transcription_cancelled);
        }
        String rawError = item.rawResultText;
        if (TranscriptionWorker.ERROR_OUT_OF_MEMORY.equals(rawError)) {
            return context.getResources().getString(R.string.error_low_memory);
        }
        if (rawError == null || rawError.isEmpty()) {
            return context.getResources().getString(R.string.error_transcription_failed);
        }
        String failedPrefix = context.getResources().getString(R.string.error_transcription_failed);
        if (rawError.startsWith(failedPrefix) || rawError.startsWith("Error")) {
            return rawError;
        }
        return failedPrefix + ": " + rawError;
    }

    private void hideResultViews() {
        resultContainer.setVisibility(View.GONE);
        maximizeBtn.setVisibility(View.GONE);
        structuredContainer.setVisibility(View.GONE);
        summaryContainer.setVisibility(View.GONE);
        summaryBody.setVisibility(View.GONE);
        transcriptionContainer.setVisibility(View.GONE);
        transcriptionBody.setVisibility(View.GONE);
        resultTv.setVisibility(View.GONE);
    }

    private void applyChevronRotation(@NonNull ImageView chevron, boolean expanded, boolean animate) {
        float targetRotation = expanded ? 0f : -90f;
        chevron.animate().cancel();
        if (animate) {
            chevron.animate().rotation(targetRotation).setDuration(200).start();
        } else {
            chevron.setRotation(targetRotation);
        }
    }

    private void showTaskCardContextMenu(
            @NonNull View anchorView,
            @NonNull String taskKey,
            @NonNull TaskActionListener actionListener
    ) {
        Context context = itemView.getContext();
        PopupMenu popup = new PopupMenu(context, anchorView);
        popup.getMenu().add(0, 1, 0, context.getString(R.string.minimize_all_tasks));
        popup.getMenu().add(0, 2, 1, context.getString(R.string.expand_all_tasks));
        popup.getMenu().add(0, 3, 2, context.getString(R.string.minimize_other_tasks));

        popup.setOnMenuItemClickListener(item -> {
            int id = item.getItemId();
            if (id == 1) {
                actionListener.onSetAllTasksMinimized(true);
                return true;
            } else if (id == 2) {
                actionListener.onSetAllTasksMinimized(false);
                return true;
            } else if (id == 3) {
                actionListener.onMinimizeOtherTasks(taskKey);
                return true;
            }
            return false;
        });
        popup.show();
    }

    @NonNull
    private CharSequence formatHtmlText(@Nullable String input) {
        if (input == null || input.isEmpty()) {
            return "";
        }
        if (hasHtmlTags(input)) {
            return trimTrailingNewlines(HtmlCompat.fromHtml(input, HtmlCompat.FROM_HTML_MODE_LEGACY));
        }
        return input;
    }

    private boolean hasHtmlTags(@NonNull String text) {
        return text.contains("<") && HTML_TAG_PATTERN.matcher(text).find();
    }

    @NonNull
    private CharSequence trimTrailingNewlines(@NonNull CharSequence text) {
        int len = text.length();
        while (len > 0 && Character.isWhitespace(text.charAt(len - 1))) {
            len--;
        }
        return text.subSequence(0, len);
    }
}
