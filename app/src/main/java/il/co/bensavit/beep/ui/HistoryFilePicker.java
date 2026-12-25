package il.co.bensavit.beep.ui;

import android.content.Context;
import android.content.DialogInterface;
import android.media.MediaMetadataRetriever;
import android.os.Bundle;
import android.util.Log;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.annotation.VisibleForTesting;
import androidx.appcompat.app.AlertDialog;
import androidx.fragment.app.FragmentActivity;
import androidx.lifecycle.ViewModelProvider;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.google.android.material.bottomsheet.BottomSheetDialogFragment;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.google.android.material.snackbar.Snackbar;

import java.io.File;
import java.text.DateFormat;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;

import il.co.bensavit.beep.MainViewModel;
import il.co.bensavit.beep.R;
import il.co.bensavit.beep.app.App;
import il.co.bensavit.beep.data.AppExecutionState;
import il.co.bensavit.beep.data.HistoryItem;
import il.co.bensavit.beep.data.SharedHistoryStorage;
import il.co.bensavit.beep.data.TaskRepository;
import il.co.bensavit.beep.utils.FileUtils;

/**
 * BottomSheetDialogFragment displaying previously processed media history files.
 * Scans local storage asynchronously and allows user selection, sorting, individual deletion,
 * and bulk emptying of non-read-only media files.
 *
 * <p><b>Architecture Metadata:</b></p>
 * <ul>
 *   <li><b>Threading Model:</b> Main Thread (UI Thread) - Uses background ExecutorService for file metadata extraction and deletion</li>
 *   <li><b>Singleton / Scope:</b> Not a Singleton (BottomSheetDialogFragment instance)</li>
 *   <li><b>Architectural Role:</b> Presentation View / Bottom Sheet Picker</li>
 *   <li><b>Statefulness:</b> Stateful (Manages dialog UI views, empty control availability, and list sorting preferences)</li>
 * </ul>
 */
public class HistoryFilePicker extends BottomSheetDialogFragment {

    public static final String REQUEST_KEY = "HistoryFilePicker";
    public static final String BUNDLE_KEY_FILE_PATH = "file_path";

    private static final float ENABLED_CONTROL_ALPHA = 1.0f;
    private static final float DISABLED_CONTROL_ALPHA = 0.3f;

    private File mDirectory;
    private FileAdapter mAdapter;
    private boolean mSortByName = false;
    private boolean mHasWritableFiles = false;
    private boolean mIsEmptying = false;
    private TextView mTitleView;
    private RecyclerView mRecyclerView;
    private View mEmptyText;
    private View mEmptyButton;
    private View mSortButton;
    @Nullable
    private MainViewModel mMainViewModel;
    @Nullable
    private AlertDialog mActiveConfirmationDialog;
    private ExecutorService mExecutor = Executors.newSingleThreadExecutor();

    public static HistoryFilePicker newInstance(File directory) {
        HistoryFilePicker fragment = new HistoryFilePicker();
        Bundle args = new Bundle();
        args.putString("directory_path", directory.getAbsolutePath());
        fragment.setArguments(args);
        return fragment;
    }

    @VisibleForTesting
    void setExecutorForTesting(@NonNull ExecutorService executor) {
        this.mExecutor.shutdownNow();
        this.mExecutor = executor;
    }

    @VisibleForTesting
    @Nullable
    AlertDialog getActiveConfirmationDialogForTesting() {
        return mActiveConfirmationDialog;
    }

    @Nullable
    @Override
    public View onCreateView(@NonNull LayoutInflater inflater, @Nullable ViewGroup container, @Nullable Bundle savedInstanceState) {
        return inflater.inflate(R.layout.dialog_file_picker, container, false);
    }

    @Override
    public void onViewCreated(@NonNull View view, @Nullable Bundle savedInstanceState) {
        super.onViewCreated(view, savedInstanceState);

        if (getArguments() != null) {
            String path = getArguments().getString("directory_path");
            if (path != null) {
                mDirectory = new File(path);
            }
        }

        mRecyclerView = view.findViewById(R.id.recycler_files);
        mEmptyText = view.findViewById(R.id.text_empty);
        mEmptyButton = view.findViewById(R.id.button_empty_history);
        mSortButton = view.findViewById(R.id.button_sort);
        mTitleView = view.findViewById(R.id.title_history);

        FragmentActivity activity = getActivity();
        if (activity != null && activity.getApplication() instanceof App) {
            mMainViewModel = new ViewModelProvider(activity).get(MainViewModel.class);
        } else {
            mMainViewModel = null;
        }

        mRecyclerView.setLayoutManager(new LinearLayoutManager(getContext()));
        mAdapter = new FileAdapter();
        mRecyclerView.setAdapter(mAdapter);

        updateEmptyButtonState();
        if (mEmptyButton != null) {
            mEmptyButton.setOnClickListener(new EmptyButtonClickListener());
        }
        updateSortButtonAccessibility();

        if (mMainViewModel != null) {
            mMainViewModel.isExecutionBusy.observe(getViewLifecycleOwner(), busy -> {
                if (mAdapter != null) {
                    mAdapter.notifyDataSetChanged();
                }
                updateEmptyButtonState();
            });
        } else {
            TaskRepository.getInstance(requireContext()).isAnyTaskRunningLiveData.observe(getViewLifecycleOwner(), running -> {
                if (mAdapter != null) {
                    mAdapter.notifyDataSetChanged();
                }
                updateEmptyButtonState();
            });
        }

        loadFiles();

        if (mSortButton != null) {
            mSortButton.setOnClickListener(new SortButtonClickListener());
        }
    }

    private void loadFiles() {
        loadFiles(false);
    }

    private void loadFiles(boolean clearEmptyingOnComplete) {
        if (mDirectory == null || mExecutor.isShutdown()) {
            if (clearEmptyingOnComplete) {
                mIsEmptying = false;
                if (mAdapter != null) {
                    mAdapter.notifyDataSetChanged();
                }
            }
            updateEmptyButtonState();
            return;
        }

        File targetDirectory = mDirectory;
        boolean sortByName = mSortByName;
        try {
            mExecutor.execute(() -> {
                File[] files = targetDirectory.listFiles(FileUtils.SUPPORTED_FILE_FILTER);
                List<File> fileList = new ArrayList<>();
                if (files != null) {
                    for (File file : files) {
                        if (file != null && file.isFile()) {
                            fileList.add(file);
                        }
                    }
                }

                if (sortByName) {
                    Collections.sort(fileList, new FileNameComparator());
                } else {
                    Collections.sort(fileList, new FileDateComparator());
                }

                List<HistoryItem> historyItems = new ArrayList<>();
                for (File file : fileList) {
                    String duration = "Unknown";
                    if (FileUtils.isImageFile(file.getName())) {
                        duration = "Image";
                    } else if (FileUtils.isTextFile(file.getName())) {
                        duration = "Text";
                    } else {
                        try (MediaMetadataRetriever retriever = new MediaMetadataRetriever()) {
                            retriever.setDataSource(file.getAbsolutePath());
                            String time = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION);
                            if (time != null) {
                                long timeInMillis = Long.parseLong(time);
                                long timeInSeconds = timeInMillis / 1000;
                                duration = timeInSeconds + " sec";
                            }
                        } catch (Exception e) {
                            Log.e("HistoryFilePicker", "Failed to get duration: " + file.getName(), e);
                        }
                    }
                    historyItems.add(new HistoryItem(file, duration, file.lastModified()));
                }

                FragmentActivity activity = getActivity();
                if (activity != null) {
                    activity.runOnUiThread(() -> {
                        if (clearEmptyingOnComplete) {
                            mIsEmptying = false;
                        }
                        if (isAdded() && getContext() != null) {
                            updateUI(historyItems);
                        } else if (clearEmptyingOnComplete && mAdapter != null) {
                            mAdapter.notifyDataSetChanged();
                        }
                    });
                }
            });
        } catch (RejectedExecutionException e) {
            Log.e("HistoryFilePicker", "Failed to schedule history file scan", e);
            if (clearEmptyingOnComplete) {
                mIsEmptying = false;
                if (mAdapter != null) {
                    mAdapter.notifyDataSetChanged();
                }
            }
            updateEmptyButtonState();
        }
    }

    private void updateUI(List<HistoryItem> historyItems) {
        if (mAdapter != null) {
            mAdapter.setFiles(historyItems);
        }

        if (mTitleView != null) {
            mTitleView.setText(getString(R.string.history_title, historyItems.size()));
        }

        if (mRecyclerView != null && mEmptyText != null) {
            boolean isEmpty = historyItems.isEmpty();
            mRecyclerView.setVisibility(isEmpty ? View.GONE : View.VISIBLE);
            mEmptyText.setVisibility(isEmpty ? View.VISIBLE : View.GONE);
        }

        boolean hasWritable = false;
        for (HistoryItem item : historyItems) {
            if (!item.isReadOnly()) {
                hasWritable = true;
                break;
            }
        }
        mHasWritableFiles = hasWritable;
        updateEmptyButtonState();
    }

    private boolean isExecutionBusy(@NonNull Context context) {
        if (mMainViewModel != null) {
            return mMainViewModel.isExecutionBusy();
        }
        return TaskRepository.getInstance(context).hasRunningTask();
    }

    private void updateEmptyButtonState() {
        Context context = getContext();
        if (mEmptyButton == null || context == null) {
            return;
        }
        boolean canEmpty = mHasWritableFiles && !isExecutionBusy(context) && !mIsEmptying;
        mEmptyButton.setEnabled(canEmpty);
        mEmptyButton.setAlpha(canEmpty ? ENABLED_CONTROL_ALPHA : DISABLED_CONTROL_ALPHA);
    }

    private void updateSortButtonAccessibility() {
        Context context = getContext();
        if (mSortButton == null || context == null) {
            return;
        }
        String label = context.getString(mSortByName ? R.string.sort_by_date : R.string.sort_by_name);
        mSortButton.setContentDescription(label);
        mSortButton.setTooltipText(label);
    }

    private void trackConfirmationDialog(@NonNull AlertDialog dialog) {
        dialog.setOnDismissListener(d -> {
            if (Objects.equals(mActiveConfirmationDialog, d)) {
                mActiveConfirmationDialog = null;
            }
        });
        mActiveConfirmationDialog = dialog;
    }

    private void showEmptyConfirmationDialog() {
        dismissActiveConfirmationDialog();
        AlertDialog dialog = new MaterialAlertDialogBuilder(requireContext())
                .setTitle(R.string.dialog_empty_history_title)
                .setMessage(R.string.dialog_empty_history_message)
                .setPositiveButton(R.string.button_empty, new EmptyDialogPositiveClickListener())
                .setNegativeButton(R.string.button_cancel, null)
                .show();
        trackConfirmationDialog(dialog);
    }

    private void dismissActiveConfirmationDialog() {
        if (mActiveConfirmationDialog != null) {
            if (mActiveConfirmationDialog.isShowing()) {
                mActiveConfirmationDialog.dismiss();
            }
            mActiveConfirmationDialog = null;
        }
    }

    private void showRenameDialog(File file) {
        if (mIsEmptying || isExecutionBusy(requireContext()) || SharedHistoryStorage.isReadOnlyFile(file)) {
            return;
        }
        FileUtils.showRenameDialog(requireContext(), file, newFile -> loadFiles());
    }

    private class FileAdapter extends RecyclerView.Adapter<FileViewHolder> {
        private final List<HistoryItem> items = new ArrayList<>();

        void setFiles(List<HistoryItem> newItems) {
            items.clear();
            items.addAll(newItems);
            notifyDataSetChanged();
        }

        @NonNull
        @Override
        public FileViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
            View view = LayoutInflater.from(parent.getContext()).inflate(R.layout.item_file, parent, false);
            return new FileViewHolder(view);
        }

        @Override
        public void onBindViewHolder(@NonNull FileViewHolder holder, int position) {
            HistoryItem item = items.get(position);
            holder.bind(item);
        }

        @Override
        public int getItemCount() {
            return items.size();
        }
    }

    private class FileViewHolder extends RecyclerView.ViewHolder {
        private final TextView fileName;
        private final TextView fileInfo;
        private final View playButton;
        private final View renameButton;

        FileViewHolder(@NonNull View itemView) {
            super(itemView);
            fileName = itemView.findViewById(R.id.text_filename);
            fileInfo = itemView.findViewById(R.id.text_file_info);
            playButton = itemView.findViewById(R.id.button_play_audio);
            renameButton = itemView.findViewById(R.id.button_rename);
        }

        void bind(HistoryItem item) {
            File file = item.getFile();
            fileName.setText(file.getName());
            String date = DateFormat.getDateTimeInstance().format(item.getDate());
            String info = getString(R.string.file_info_format, date, item.getDuration());
            fileInfo.setText(info);

            boolean isBusy = isExecutionBusy(itemView.getContext());
            boolean canRename = !mIsEmptying && !isBusy && !item.isReadOnly();
            renameButton.setEnabled(canRename);
            renameButton.setAlpha(canRename ? ENABLED_CONTROL_ALPHA : DISABLED_CONTROL_ALPHA);

            FileItemClickListener clickListener = new FileItemClickListener(file);
            itemView.setOnClickListener(clickListener);
            if (playButton != null) {
                boolean isNonAudio = FileUtils.isImageFile(file.getName()) || FileUtils.isTextFile(file.getName());
                playButton.setVisibility(isNonAudio ? View.GONE : View.VISIBLE);
                playButton.setOnClickListener(clickListener);
            }
            renameButton.setOnClickListener(new RenameButtonClickListener(item));
            itemView.setOnLongClickListener(new FileLongClickListener(item));
        }
    }

    private class EmptyButtonClickListener implements View.OnClickListener {
        @Override
        public void onClick(View v) {
            if (!isAdded() || getContext() == null) {
                return;
            }
            if (isExecutionBusy(requireContext())) {
                if (getView() != null) {
                    Snackbar.make(getView(), R.string.cannot_clear_running_tasks, Snackbar.LENGTH_SHORT).show();
                }
                updateEmptyButtonState();
                return;
            }
            if (!mHasWritableFiles || mIsEmptying) {
                updateEmptyButtonState();
                return;
            }
            showEmptyConfirmationDialog();
        }
    }

    private class EmptyDialogPositiveClickListener implements DialogInterface.OnClickListener {
        @Override
        public void onClick(DialogInterface dialog, int which) {
            if (!isAdded() || getContext() == null || mDirectory == null || mExecutor.isShutdown() || mIsEmptying) {
                return;
            }
            Context context = requireContext();
            if (isExecutionBusy(context)) {
                if (getView() != null) {
                    Snackbar.make(getView(), R.string.cannot_clear_running_tasks, Snackbar.LENGTH_SHORT).show();
                }
                updateEmptyButtonState();
                return;
            }
            TaskRepository taskRepository = TaskRepository.getInstance(context.getApplicationContext());

            mIsEmptying = true;
            if (mAdapter != null) {
                mAdapter.notifyDataSetChanged();
            }
            updateEmptyButtonState();

            File targetDirectory = mDirectory;
            MainViewModel mainViewModel = mMainViewModel;
            try {
                mExecutor.execute(() -> {
                    SharedHistoryStorage.EmptyResult result = null;
                    RuntimeException failure = null;
                    try {
                        result = SharedHistoryStorage.emptyWritableMediaFiles(
                                targetDirectory,
                                file -> taskRepository.isFileBeingTranscribed(file)
                                        || (mainViewModel != null && mainViewModel.getExecutionState() != AppExecutionState.IDLE)
                        );
                    } catch (RuntimeException e) {
                        failure = e;
                        Log.e("HistoryFilePicker", "Failed to empty shared history", e);
                    }
                    final SharedHistoryStorage.EmptyResult finalResult = result;
                    final RuntimeException finalFailure = failure;
                    FragmentActivity activity = getActivity();
                    if (activity != null) {
                        activity.runOnUiThread(() -> {
                            if (isAdded() && getContext() != null) {
                                loadFiles(true);
                                View rootView = getView();
                                if (rootView != null) {
                                    if (finalFailure != null || finalResult.getFailedCount() > 0) {
                                        Snackbar.make(
                                                rootView,
                                                R.string.error_empty_history_failed,
                                                Snackbar.LENGTH_LONG
                                        ).show();
                                    } else if (finalResult.getSkippedActiveCount() > 0) {
                                        Snackbar.make(
                                                rootView,
                                                R.string.cannot_clear_running_tasks,
                                                Snackbar.LENGTH_LONG
                                        ).show();
                                    } else if (finalResult.getDeletedCount() > 0) {
                                        Snackbar.make(
                                                rootView,
                                                R.string.history_emptied,
                                                Snackbar.LENGTH_LONG
                                        ).show();
                                    }
                                }
                            } else {
                                mIsEmptying = false;
                            }
                        });
                    }
                });
            } catch (RejectedExecutionException e) {
                Log.e("HistoryFilePicker", "Failed to schedule empty shared history task", e);
                mIsEmptying = false;
                if (mAdapter != null) {
                    mAdapter.notifyDataSetChanged();
                }
                updateEmptyButtonState();
            }
        }
    }

    private class SortButtonClickListener implements View.OnClickListener {
        @Override
        public void onClick(View v) {
            mSortByName = !mSortByName;
            updateSortButtonAccessibility();
            loadFiles();
            if (getView() != null) {
                Snackbar.make(
                        getView(),
                        mSortByName ? R.string.sort_by_name : R.string.sort_by_date,
                        Snackbar.LENGTH_SHORT
                ).show();
            }
        }
    }

    private static class FileNameComparator implements Comparator<File> {
        @Override
        public int compare(File f1, File f2) {
            return f1.getName().compareToIgnoreCase(f2.getName());
        }
    }

    private static class FileDateComparator implements Comparator<File> {
        @Override
        public int compare(File f1, File f2) {
            return Long.compare(f2.lastModified(), f1.lastModified());
        }
    }

    private class FileItemClickListener implements View.OnClickListener {
        private final File file;

        FileItemClickListener(File file) {
            this.file = file;
        }

        @Override
        public void onClick(View v) {
            if (mIsEmptying) {
                return;
            }
            Bundle result = new Bundle();
            result.putString(BUNDLE_KEY_FILE_PATH, file.getAbsolutePath());
            getParentFragmentManager().setFragmentResult(REQUEST_KEY, result);
            dismiss();
        }
    }

    private class RenameButtonClickListener implements View.OnClickListener {
        private final HistoryItem historyItem;

        RenameButtonClickListener(HistoryItem historyItem) {
            this.historyItem = historyItem;
        }

        @Override
        public void onClick(View v) {
            if (mIsEmptying || isExecutionBusy(v.getContext()) || historyItem.isReadOnly()) {
                return;
            }
            showRenameDialog(historyItem.getFile());
        }
    }

    private class FileLongClickListener implements View.OnLongClickListener {
        private final HistoryItem historyItem;

        FileLongClickListener(HistoryItem historyItem) {
            this.historyItem = historyItem;
        }

        @Override
        public boolean onLongClick(View v) {
            if (mIsEmptying) {
                return true;
            }
            if (isExecutionBusy(v.getContext())) {
                if (getView() != null) {
                    Snackbar.make(
                            getView(),
                            R.string.cannot_clear_running_tasks,
                            Snackbar.LENGTH_SHORT
                    ).show();
                }
                return true;
            }
            if (historyItem.isReadOnly()) {
                if (getView() != null) {
                    Snackbar.make(
                            getView(),
                            R.string.read_only_file_cannot_be_deleted,
                            Snackbar.LENGTH_SHORT
                    ).show();
                }
                return true;
            }
            File file = historyItem.getFile();
            dismissActiveConfirmationDialog();
            AlertDialog dialog = new MaterialAlertDialogBuilder(requireContext())
                    .setTitle(R.string.delete_file_title)
                    .setMessage(getString(R.string.delete_file_message, file.getName()))
                    .setPositiveButton(R.string.delete, new DeleteDialogPositiveClickListener(file))
                    .setNegativeButton(R.string.button_cancel, null)
                    .show();
            trackConfirmationDialog(dialog);
            return true;
        }
    }

    private class DeleteDialogPositiveClickListener implements DialogInterface.OnClickListener {
        private final File file;

        DeleteDialogPositiveClickListener(File file) {
            this.file = file;
        }

        @Override
        public void onClick(DialogInterface dialog, int which) {
            if (!isAdded() || getContext() == null || mExecutor.isShutdown() || mIsEmptying) {
                return;
            }
            Context context = requireContext();
            if (isExecutionBusy(context)) {
                if (getView() != null) {
                    Snackbar.make(getView(), R.string.cannot_clear_running_tasks, Snackbar.LENGTH_SHORT).show();
                }
                return;
            }
            TaskRepository taskRepository = TaskRepository.getInstance(context.getApplicationContext());
            MainViewModel mainViewModel = mMainViewModel;
            try {
                mExecutor.execute(() -> {
                    if (SharedHistoryStorage.isReadOnlyFile(file)) {
                        return;
                    }
                    if (taskRepository.isFileBeingTranscribed(file)
                            || (mainViewModel != null && mainViewModel.getExecutionState() != AppExecutionState.IDLE)) {
                        FragmentActivity activity = getActivity();
                        if (activity != null) {
                            activity.runOnUiThread(() -> {
                                if (isAdded() && getContext() != null && getView() != null) {
                                    Snackbar.make(
                                            getView(),
                                            R.string.cannot_clear_running_tasks,
                                            Snackbar.LENGTH_SHORT
                                    ).show();
                                }
                            });
                        }
                        return;
                    }
                    boolean deleted = file.delete();
                    if (deleted) {
                        FragmentActivity activity = getActivity();
                        if (activity != null) {
                            activity.runOnUiThread(() -> {
                                if (isAdded() && getContext() != null) {
                                    loadFiles();
                                    if (getView() != null) {
                                        Snackbar.make(
                                                getView(),
                                                R.string.file_deleted,
                                                Snackbar.LENGTH_LONG
                                        ).show();
                                    }
                                }
                            });
                        }
                    } else {
                        FragmentActivity activity = getActivity();
                        if (activity != null) {
                            activity.runOnUiThread(() -> {
                                if (isAdded() && getContext() != null && getView() != null) {
                                    Snackbar.make(
                                            getView(),
                                            R.string.read_only_file_cannot_be_deleted,
                                            Snackbar.LENGTH_SHORT
                                    ).show();
                                }
                            });
                        }
                    }
                });
            } catch (RejectedExecutionException e) {
                Log.e("HistoryFilePicker", "Failed to schedule file deletion", e);
            }
        }
    }

    @Override
    public void onDestroyView() {
        dismissActiveConfirmationDialog();
        mIsEmptying = false;
        mTitleView = null;
        mRecyclerView = null;
        mEmptyText = null;
        mEmptyButton = null;
        mSortButton = null;
        mAdapter = null;
        super.onDestroyView();
    }

    @Override
    public void onDestroy() {
        super.onDestroy();
        mExecutor.shutdownNow();
    }
}
