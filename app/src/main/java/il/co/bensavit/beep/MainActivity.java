package il.co.bensavit.beep;

import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Intent;
import android.os.Bundle;
import android.view.GestureDetector;
import android.view.MenuItem;
import android.view.MotionEvent;
import android.view.View;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.appcompat.widget.PopupMenu;
import androidx.appcompat.widget.TooltipCompat;
import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.IntentSenderRequest;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.appcompat.app.AppCompatActivity;
import androidx.fragment.app.DialogFragment;
import androidx.fragment.app.Fragment;
import androidx.core.content.IntentCompat;
import androidx.core.text.HtmlCompat;
import androidx.lifecycle.ViewModelProvider;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;
import androidx.recyclerview.widget.SimpleItemAnimator;

import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.google.android.material.snackbar.Snackbar;
import uk.co.samuelwall.materialtaptargetprompt.MaterialTapTargetSequence;

import java.io.File;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Objects;
import java.util.function.Consumer;
import java.util.regex.Pattern;

import java.io.File;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Objects;
import java.util.regex.Pattern;

import il.co.bensavit.beep.data.AppExecutionState;
import il.co.bensavit.beep.data.ModelRepository;
import il.co.bensavit.beep.data.TaskEntry;
import il.co.bensavit.beep.data.TaskRepository;
import il.co.bensavit.beep.databinding.ActivityMainBinding;
import il.co.bensavit.beep.single.LocalWhisper;
import il.co.bensavit.beep.ui.HistoryFilePicker;
import il.co.bensavit.beep.ui.ModelPickerAndDownloader;
import il.co.bensavit.beep.ui.TutorialManager;
import il.co.bensavit.beep.ui.dialogs.UiLanguagePickerDialogFragment;
import il.co.bensavit.beep.ui.adapter.TaskActionListener;
import il.co.bensavit.beep.ui.adapter.TaskCardUiState;
import il.co.bensavit.beep.ui.adapter.TranscriptionTaskAdapter;
import il.co.bensavit.beep.ui.anim.BackgroundAnimator;
import il.co.bensavit.beep.ui.anim.ShimmerDrawable;
import il.co.bensavit.beep.ui.dialogs.AboutDialogFragment;
import il.co.bensavit.beep.ui.dialogs.AudioRecordDialogFragment;
import il.co.bensavit.beep.ui.dialogs.ChooseGeminiModelDialogFragment;
import il.co.bensavit.beep.ui.dialogs.DownloadProgressDialogFragment;
import il.co.bensavit.beep.ui.dialogs.DriveWebDownloadDialogFragment;
import il.co.bensavit.beep.ui.dialogs.GeminiConfigDialogFragment;
import il.co.bensavit.beep.ui.dialogs.LogWindowDialogFragment;
import il.co.bensavit.beep.ui.dialogs.ModelLoadingDialogFragment;
import il.co.bensavit.beep.ui.dialogs.PendingSharedModelTaskDialogFragment;
import il.co.bensavit.beep.ui.dialogs.SetupSessionDialogFragment;
import il.co.bensavit.beep.ui.dialogs.TaskOptionsBottomSheetDialogFragment;
import il.co.bensavit.beep.ui.dialogs.TranscriptionOptionsDialogFragment;
import il.co.bensavit.beep.utils.FileUtils;
import il.co.bensavit.beep.utils.InAppUpdateManager;
import il.co.bensavit.beep.utils.Logger;
import il.co.bensavit.beep.utils.ModelUtils;

/**
 * Main Activity host and primary presentation view for Beep.
 * Manages UI view bindings, incoming share intents, engine mode toggles, dialog displays,
 * and user onboarding sequences.
 *
 * <p><b>Architecture Metadata:</b></p>
 * <ul>
 *   <li><b>Threading Model:</b> Main Thread (UI Thread)</li>
 *   <li><b>Singleton / Scope:</b> Not a Singleton (Android Activity Component lifecycle managed by OS)</li>
 *   <li><b>Architectural Role:</b> Presentation View / UI Host</li>
 *   <li><b>Statefulness:</b> Stateful (Manages ViewBinding, dialog instances, and layout state)</li>
 * </ul>
 */
public class MainActivity extends AppCompatActivity {

    private ActivityMainBinding binding;
    private MainViewModel viewModel;
    private SettingsViewModel settingsViewModel;
    private InAppUpdateManager inAppUpdateManager;
    private TranscriptionTaskAdapter taskAdapter;
    private Snackbar activeSnackbar;
    private MaterialTapTargetSequence activeTutorialSequence;

    private static final String TAG = "MainActivity";
    private static final String STATE_SETUP_SESSION_HANDLED = "state_setup_session_handled";
    private static final int[] BUSY_LOCKED_MENU_IDS = new int[]{
            R.id.action_select_ui_language,
            R.id.action_record_audio,
            R.id.action_start_tutorial
    };

    private final ActivityResultLauncher<IntentSenderRequest> updateActivityResultLauncher =
            registerForActivityResult(new ActivityResultContracts.StartIntentSenderForResult(), result -> {
                if (result.getResultCode() != RESULT_OK) {
                    Logger.e(TAG, "In-app update flow failed or cancelled. Result code: " + result.getResultCode());
                }
            });

    private boolean pendingImportPersistAsGlobalDefault = true;
    private boolean isLocalModelImportPickerActive = false;
    @Nullable
    private Consumer<String> pendingImportOnModelReadyCallback = null;
    @Nullable
    private Runnable pendingImportOnFlowFinished = null;

    private final ActivityResultLauncher<String[]> localModelPickerLauncher =
            registerForActivityResult(new ActivityResultContracts.OpenDocument(), uri -> {
                isLocalModelImportPickerActive = false;
                Consumer<String> callback = pendingImportOnModelReadyCallback;
                Runnable onFlowFinished = pendingImportOnFlowFinished;
                pendingImportOnModelReadyCallback = null;
                pendingImportOnFlowFinished = null;
                if (uri != null) {
                    viewModel.importLocalModel(uri, pendingImportPersistAsGlobalDefault, success -> {
                        updateModelSubtitle();
                        if (Boolean.TRUE.equals(success) && callback != null) {
                            String fileName = ModelRepository.resolveFileNameFromUri(this, uri);
                            callback.accept(fileName);
                        }
                        if (onFlowFinished != null) {
                            onFlowFinished.run();
                        }
                    });
                } else if (onFlowFinished != null) {
                    onFlowFinished.run();
                }
            });

    public void launchLocalModelPicker(boolean persistAsGlobalDefault, @Nullable Consumer<String> onModelReadyCallback) {
        this.pendingImportPersistAsGlobalDefault = persistAsGlobalDefault;
        this.pendingImportOnModelReadyCallback = onModelReadyCallback;
        this.isLocalModelImportPickerActive = true;
        localModelPickerLauncher.launch(new String[]{"*/*"});
    }

    private final BackgroundAnimator backgroundAnimator = new BackgroundAnimator();
    private ShimmerDrawable cardShimmer;
    private final Runnable showTutorialRunnable = this::showTutorialPrompt;
    private boolean hasLoadedTasks = false;
    private boolean setupSessionHandled = false;
    private boolean suppressModelDialogsForPendingTutorial = false;
    private boolean pendingBackgroundDownloadSnackbar = false;
    @Nullable
    private String pendingScrollTaskKey;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setupSessionHandled = savedInstanceState != null
                && savedInstanceState.getBoolean(STATE_SETUP_SESSION_HANDLED, false);
        binding = ActivityMainBinding.inflate(getLayoutInflater());
        setContentView(binding.getRoot());

        viewModel = new ViewModelProvider(this).get(MainViewModel.class);
        settingsViewModel = new ViewModelProvider(this).get(SettingsViewModel.class);
        settingsViewModel.setAdditionalLockChecker(viewModel::isExecutionBusy);
        settingsViewModel.setOfflineModelLockChecker(viewModel::isOfflineTransactionOrShareEventActive);

        inAppUpdateManager = new InAppUpdateManager(this, updateActivityResultLauncher);
        inAppUpdateManager.checkForUpdates(false);

        setupRecyclerView();
        cardShimmer = ShimmerDrawable.attachTo(binding.outputCard, BackgroundAnimator.getModeAccentColor(settingsViewModel.isGeminiSelectedValue()));
        setupObservers();
        setupFragmentResultListeners();

        binding.toolbar.setOnMenuItemClickListener(item -> {
            int itemId = item.getItemId();
            if (itemId == R.id.action_record_audio) {
                onRecordAudioClick();
                return true;
            }
            if (isBusyGuardedMenuItem(itemId) && viewModel.isExecutionBusy()) {
                showSnackbar(getString(R.string.cannot_change_settings_while_transcribing));
                return true;
            }
            if (itemId == R.id.action_mode_toggle) {
                toggleMode();
                return true;
            } else if (itemId == R.id.action_select_language) {
                showLanguagePickerDialog();
                return true;
            } else if (itemId == R.id.action_select_ui_language) {
                new UiLanguagePickerDialogFragment().show(getSupportFragmentManager(), UiLanguagePickerDialogFragment.TAG);
                return true;
            } else if (itemId == R.id.action_download_model) {
                onDownloadModelClick(null);
                return true;
            } else if (itemId == R.id.action_about) {
                new AboutDialogFragment().show(getSupportFragmentManager(), "About");
                return true;
            } else if (itemId == R.id.action_configure_gemini) {
                new GeminiConfigDialogFragment().show(getSupportFragmentManager(), "GeminiConfig");
                return true;
            } else if (itemId == R.id.action_choose_gemini_model) {
                new ChooseGeminiModelDialogFragment().show(getSupportFragmentManager(), "ChooseGeminiModel");
                return true;
            } else if (itemId == R.id.action_transcription_options) {
                new TranscriptionOptionsDialogFragment().show(getSupportFragmentManager(), "TranscriptionOptions");
                return true;
            } else if (itemId == R.id.action_gemini_help) {
                Intent intent = new Intent(Intent.ACTION_VIEW, android.net.Uri.parse("https://youtu.be/6BRyynZkvf0?si=IWlTsfdl0J0GzbKP"));
                startActivity(intent);
                return true;
            } else if (itemId == R.id.action_start_tutorial) {
                settingsViewModel.setTutorialShown(false);
                showTutorialPrompt();
                return true;
            }
            return false;
        });

        binding.toolbar.setOnClickListener(v -> {
            if (settingsViewModel.isGeminiSelectedValue()) {
                if (settingsViewModel.getGeminiApiKey().trim().isEmpty()) {
                    new GeminiConfigDialogFragment().show(getSupportFragmentManager(), "GeminiConfig");
                }
            } else {
                onDownloadModelClick(null);
            }
        });

        binding.buttonHistory.setOnClickListener(this::onHistoryClick);
        binding.buttonClear.setOnClickListener(this::onClearClick);
        binding.buttonClear.setOnLongClickListener(this::onClearLongClick);

        binding.buttonSortTasks.setOnClickListener(v -> {
            boolean nextSortOrder = !settingsViewModel.isSortTasksNewestFirst();
            settingsViewModel.setSortTasksNewestFirst(nextSortOrder);
            showSnackbar(getString(nextSortOrder ? R.string.sort_newest_first : R.string.sort_oldest_first));
        });

        binding.buttonToggleAllTasks.setOnClickListener(v -> {
            boolean shouldMinimize = !areAllTasksMinimized();
            setAllTasksMinimized(shouldMinimize);
        });

        binding.buttonToggleAllTasks.setOnLongClickListener(v -> {
            showTaskCardContextMenu(v, null);
            return true;
        });

        updateToggleAllButtonState();

        binding.toolbar.setOnLongClickListener(v -> {
            if (viewModel.isExecutionBusy()) {
                showSnackbar(getString(R.string.cannot_change_settings_while_transcribing));
                return true;
            }
            settingsViewModel.setTutorialShown(false);
            showSnackbar("Tutorial state reset!");
            showTutorialPrompt();
            return true;
        });
        updateModeMenuTitle(settingsViewModel.isGeminiSelectedValue());
        updateExecutionBusyMenuState(viewModel.isExecutionBusy());

        setupToolbarSwipeGestures();

        if (savedInstanceState == null) {
            handleIntent(getIntent());
        }
    }

    private void setupRecyclerView() {
        binding.recyclerViewTasks.setLayoutManager(new LinearLayoutManager(this));
        RecyclerView.ItemAnimator itemAnimator = binding.recyclerViewTasks.getItemAnimator();
        if (itemAnimator instanceof SimpleItemAnimator) {
            ((SimpleItemAnimator) itemAnimator).setSupportsChangeAnimations(false);
        }

        taskAdapter = new TranscriptionTaskAdapter(new TaskActionListener() {
            @Override
            public void onTaskLongClicked(@NonNull TaskCardUiState item) {
                showTaskOptionsDialog(item);
            }

            @Override
            public void onPlayAudioRequested(@NonNull TaskCardUiState item) {
                if (item.file != null) {
                    showAudioRecordDialog(item.file);
                }
            }

            @Override
            public void onToggleSummaryRequested(@NonNull String taskKey) {
                viewModel.toggleSummaryExpanded(taskKey);
            }

            @Override
            public void onToggleTranscriptionRequested(@NonNull String taskKey) {
                viewModel.toggleTranscriptionExpanded(taskKey);
            }

            @Override
            public void onToggleCardExpandedRequested(@NonNull String taskKey) {
                viewModel.toggleCardExpanded(taskKey);
            }

            @Override
            public void onMinimizeOtherTasks(@NonNull String keepTaskKey) {
                minimizeOtherTasks(keepTaskKey);
            }

            @Override
            public void onSetAllTasksMinimized(boolean minimize) {
                setAllTasksMinimized(minimize);
            }

            @Override
            public void onCopyTextRequested(@NonNull String text) {
                copyTranscriptionToClipboard(text);
            }

            @Override
            public void onPendingModelTaskClicked(@NonNull TaskCardUiState item) {
                if (item.file != null && item.file.exists()) {
                    showPendingSharedModelTaskDialog(item.taskKey, item.file);
                } else {
                    showSnackbar(getString(R.string.error_failed_to_read_audio));
                }
            }
        });

        binding.recyclerViewTasks.setAdapter(taskAdapter);
        setupTaskContainerGesture();
    }

    private void checkEmptyState() {
        if (binding == null || taskAdapter == null || !hasLoadedTasks) return;
        boolean isEmpty = taskAdapter.getItemCount() == 0;
        boolean showEmptyState = isEmpty && activeTutorialSequence == null;
        binding.containerEmptyState.setVisibility(showEmptyState ? View.VISIBLE : View.GONE);
        updateLottieAnimationState(showEmptyState);
    }

    private void updateLottieAnimationState(boolean showEmptyState) {
        if (binding == null) return;
        if (showEmptyState) {
            if (!binding.lottieEmptyState.isAnimating()) {
                binding.lottieEmptyState.playAnimation();
            }
        } else {
            if (binding.lottieEmptyState.isAnimating()) {
                binding.lottieEmptyState.pauseAnimation();
            }
        }
    }

    private void scrollToPendingNewTask(@NonNull List<TaskCardUiState> items) {
        if (binding == null || pendingScrollTaskKey == null) return;
        for (int i = 0; i < items.size(); i++) {
            if (Objects.equals(items.get(i).taskKey, pendingScrollTaskKey)) {
                pendingScrollTaskKey = null;
                binding.recyclerViewTasks.scrollToPosition(i);
                return;
            }
        }
    }

    private void showSnackbar(String message) {
        showSnackbar(message, null, null);
    }

    private void showSnackbar(String message, String actionLabel, View.OnClickListener actionListener) {
        if (binding == null) return;
        dismissActiveSnackbar();
        activeSnackbar = Snackbar.make(binding.getRoot(),
                        HtmlCompat.fromHtml(message, HtmlCompat.FROM_HTML_MODE_LEGACY),
                        Snackbar.LENGTH_LONG);
        activeSnackbar.setTextMaxLines(5);
        if (actionLabel != null && actionListener != null) {
            activeSnackbar.setAction(actionLabel, actionListener);
        }
        activeSnackbar.addCallback(new Snackbar.Callback() {
            @Override
            public void onDismissed(Snackbar transientBottomBar, int event) {
                if (activeSnackbar == transientBottomBar) {
                    activeSnackbar = null;
                }
            }
        });
        activeSnackbar.show();
    }

    private void dismissActiveSnackbar() {
        if (activeSnackbar != null) {
            activeSnackbar.dismiss();
            activeSnackbar = null;
        }
    }

    private void setMode(boolean isNowGemini) {
        if (settingsViewModel.isGeminiSelectedValue() == isNowGemini) {
            return;
        }

        settingsViewModel.setGeminiSelected(isNowGemini);

        if (!isNowGemini) {
            if (viewModel != null) {
                viewModel.preWarmOfflineModel();
            }
            if (!il.co.bensavit.beep.single.LocalWhisper.INSTANCE.isInitialized()) {
                String currentModel = settingsViewModel.getCurrentModelName();
                if (currentModel == null || currentModel.trim().isEmpty()) {
                    onDownloadModelClick(null);
                }
            }
        }

        if (isNowGemini) {
            if (settingsViewModel.getGeminiApiKey().trim().isEmpty()) {
                showSnackbar(getString(R.string.gemini_key_required), getString(R.string.action_configure_gemini),
                        v -> new GeminiConfigDialogFragment().show(getSupportFragmentManager(), "GeminiConfig"));
                new GeminiConfigDialogFragment().show(getSupportFragmentManager(), "GeminiConfig");
            } else {
                showSnackbar(getString(R.string.switched_to_online_mode));
            }
        } else {
            String currentModel = settingsViewModel.getCurrentModelName();
            boolean modelReady = il.co.bensavit.beep.single.LocalWhisper.INSTANCE.isInitialized()
                    || (currentModel != null && !currentModel.trim().isEmpty() && ModelRepository.verifyModel(this, currentModel));
            if (!modelReady) {
                showSnackbar(getString(R.string.model_not_loaded_message), getString(R.string.button_load_model),
                        v -> onDownloadModelClick(null));
            } else {
                if (ModelUtils.isTinyModel(currentModel)) {
                    showSnackbar(getString(R.string.warning_tiny_model_testing_only));
                } else {
                    showSnackbar(getString(R.string.switched_to_offline_mode));
                }
            }
        }
    }

    private void toggleMode() {
        boolean currentIsGemini = settingsViewModel.isGeminiSelectedValue();
        setMode(!currentIsGemini);
    }

    private void updateModeMenuTitle(boolean isGemini) {
        if (binding == null) return;
        MenuItem modeItem = binding.toolbar.getMenu().findItem(R.id.action_mode_toggle);
        if (modeItem != null) {
            modeItem.setTitle(isGemini ? R.string.action_switch_to_offline : R.string.action_switch_to_online);
        }

        MenuItem selectLangItem = binding.toolbar.getMenu().findItem(R.id.action_select_language);
        if (selectLangItem != null) {
            selectLangItem.setVisible(!isGemini);
        }

        MenuItem chooseGeminiModelItem = binding.toolbar.getMenu().findItem(R.id.action_choose_gemini_model);
        if (chooseGeminiModelItem != null) {
            chooseGeminiModelItem.setVisible(isGemini);
        }

        MenuItem geminiHelpItem = binding.toolbar.getMenu().findItem(R.id.action_gemini_help);
        if (geminiHelpItem != null) {
            geminiHelpItem.setVisible(isGemini);
        }
    }

    private void setupToolbarSwipeGestures() {
        GestureDetector gestureDetector = new GestureDetector(this, new GestureDetector.SimpleOnGestureListener() {
            private static final int SWIPE_THRESHOLD = 50;
            private static final int SWIPE_VELOCITY_THRESHOLD = 50;

            @Override
            public boolean onDown(@NonNull MotionEvent e) {
                return true;
            }

            @Override
            public boolean onFling(MotionEvent e1, @NonNull MotionEvent e2, float velocityX, float velocityY) {
                if (e1 == null) return false;
                float diffX = e2.getX() - e1.getX();
                float diffY = e2.getY() - e1.getY();
                if (Math.abs(diffX) > Math.abs(diffY)) {
                    if (Math.abs(diffX) > SWIPE_THRESHOLD && Math.abs(velocityX) > SWIPE_VELOCITY_THRESHOLD) {
                        boolean currentIsGemini = settingsViewModel.isGeminiSelectedValue();
                        if (diffX < 0 && !currentIsGemini) {
                            setMode(true);
                            return true;
                        } else if (diffX > 0 && currentIsGemini) {
                            setMode(false);
                            return true;
                        }
                    }
                }
                return false;
            }
        });

        binding.toolbar.setOnTouchListener((v, event) -> {
            boolean handled = gestureDetector.onTouchEvent(event);
            if (event.getAction() == MotionEvent.ACTION_UP && !handled) {
                v.performClick();
            }
            return handled;
        });
    }

    private void updateCardShimmerAccent() {
        if (cardShimmer == null || settingsViewModel == null) {
            return;
        }
        TaskEntry runningTask = viewModel != null
                ? viewModel.getFirstRunningTask()
                : TaskRepository.getInstance(this).getFirstRunningTask();
        boolean useGeminiAccent = (runningTask != null && runningTask.executionConfig != null)
                ? runningTask.executionConfig.useGemini
                : settingsViewModel.isGeminiSelectedValue();
        cardShimmer.setHighlightColor(BackgroundAnimator.getModeAccentColor(useGeminiAccent));
    }

    private void setupObservers() {
        settingsViewModel.isShimmerEnabledLiveData.observe(this, enabled ->
                ShimmerDrawable.setGlobalEnabled(Boolean.TRUE.equals(enabled)));

        settingsViewModel.isGeminiSelected.observe(this, selected -> {
            updateBackgroundAnimatorState();
            updateCardShimmerAccent();
            updateModeMenuTitle(selected);
            updateModelSubtitle();
        });

        settingsViewModel.currentModelName.observe(this, this::updateModelSubtitle);
        settingsViewModel.isBareState.observe(this, isBare -> updateModelSubtitle());

        viewModel.taskUiItems.observe(this, items -> {
            List<TaskCardUiState> safeItems = items != null ? items : Collections.emptyList();
            hasLoadedTasks = true;
            updateCardShimmerAccent();
            updateModelSubtitle();
            taskAdapter.submitList(safeItems, () -> {
                if (binding == null) return;
                checkEmptyState();
                updateToggleAllButtonState();
                scrollToPendingNewTask(safeItems);
            });
        });

        viewModel.newlyAddedTaskKey.observe(this, taskKey -> {
            if (taskKey != null) {
                pendingScrollTaskKey = taskKey;
                viewModel.consumeNewlyAddedTaskKey();
                scrollToPendingNewTask(taskAdapter.getCurrentList());
            }
        });

        viewModel.downloadingModelName.observe(this, modelName -> {
            if (modelName != null && !shouldSuppressModelProgressDialogs()) {
                checkAndShowDownloadingProgressDialog();
            } else if (modelName == null) {
                DialogFragment fragment = (DialogFragment) getSupportFragmentManager().findFragmentByTag("DownloadProgress");
                if (fragment != null) fragment.dismissAllowingStateLoss();
            }
        });

        viewModel.loadingModelName.observe(this, modelName -> {
            if (modelName != null) {
                if (!shouldSuppressModelProgressDialogs()) {
                    checkAndShowModelLoadingDialog();
                }
            } else {
                DialogFragment fragment = (DialogFragment) getSupportFragmentManager().findFragmentByTag("ModelLoading");
                if (fragment != null) fragment.dismissAllowingStateLoss();
            }
        });

        viewModel.driveConfirmationRequest.observe(this, request -> {
            if (request != null) {
                androidx.fragment.app.DialogFragment progressFrag = (androidx.fragment.app.DialogFragment) getSupportFragmentManager().findFragmentByTag("DownloadProgress");
                if (progressFrag != null) {
                    progressFrag.dismissAllowingStateLoss();
                }
                if (getSupportFragmentManager().findFragmentByTag("DriveWebDownload") == null) {
                    DriveWebDownloadDialogFragment.newInstance(request.modelName, request.driveUrl)
                            .show(getSupportFragmentManager(), "DriveWebDownload");
                }
            } else {
                androidx.fragment.app.DialogFragment fragment = (androidx.fragment.app.DialogFragment) getSupportFragmentManager().findFragmentByTag("DriveWebDownload");
                if (fragment != null) fragment.dismissAllowingStateLoss();
            }
        });

        viewModel.showLogWindow.observe(this, show -> {
            if (Objects.equals(show, true)) {
                showLogWindowDialog();
                viewModel.onLogWindowShown();
            }
        });

        il.co.bensavit.beep.data.TaskRepository.getInstance(this).isAnyTaskRunningLiveData.observe(this, isRunning -> {
            updateBackgroundAnimatorState();
            updateCardShimmerAccent();
            updateModelSubtitle();
        });

        viewModel.isExecutionBusy.observe(this, busy -> updateExecutionBusyMenuState(Boolean.TRUE.equals(busy)));

        viewModel.userMessage.observe(this, userMessage -> {
            if (userMessage != null && userMessage.message != null && !userMessage.message.isEmpty() && binding != null) {
                if (userMessage.actionLabel != null && userMessage.actionRunnable != null) {
                    showSnackbar(userMessage.message, userMessage.actionLabel, v -> userMessage.actionRunnable.run());
                } else {
                    showSnackbar(userMessage.message);
                }
                binding.getRoot().post(() -> viewModel.clearUserMessage());
            }
        });

        viewModel.autoCopyTextEvent.observe(this, copyText -> {
            if (copyText != null && !copyText.isEmpty()) {
                viewModel.consumeAutoCopyTextEvent();
                copyTranscriptionToClipboard(copyText);
            }
        });

        viewModel.pendingSharedModelTaskEvent.observe(this, event -> {
            if (event != null && !event.isHandled() && event.taskKey != null && event.file != null) {
                viewModel.consumePendingSharedModelTaskEvent();
                showPendingSharedModelTaskDialog(event.taskKey, event.file);
            }
        });

        viewModel.isProgressVisible.observe(this, isVisible -> {
            if (binding != null) {
                boolean show = Boolean.TRUE.equals(isVisible);
                binding.progressBar.animate().cancel();
                if (show) {
                    binding.progressBar.setAlpha(0f);
                    binding.progressBar.setVisibility(View.VISIBLE);
                    binding.progressBar.animate().alpha(1f).setDuration(150).start();
                } else {
                    binding.progressBar.animate().alpha(0f).setDuration(150).withEndAction(() -> {
                        if (binding != null) {
                            binding.progressBar.setVisibility(View.GONE);
                        }
                    }).start();
                }
            }
        });
    }

    private void copyTranscriptionToClipboard(@NonNull String copyText) {
        try {
            ClipboardManager clipboard = getSystemService(ClipboardManager.class);
            if (clipboard != null) {
                ClipData clip = ClipData.newPlainText("Transcription", copyText);
                clipboard.setPrimaryClip(clip);
                Toast.makeText(this, R.string.copied_to_clipboard, Toast.LENGTH_SHORT).show();
            }
        } catch (SecurityException e) {
            Logger.w(TAG, "Auto-copy suppressed: clipboard access prohibited while app in background (" + e.getMessage() + ")");
        } catch (Exception e) {
            Logger.e(TAG, "Auto-copy to clipboard failed", e);
        }
    }

    private void setupFragmentResultListeners() {
        getSupportFragmentManager().setFragmentResultListener(HistoryFilePicker.REQUEST_KEY, this, (requestKey, bundle) -> {
            String filePath = bundle.getString(HistoryFilePicker.BUNDLE_KEY_FILE_PATH);
            if (filePath != null) {
                File file = new File(filePath);
                if (FileUtils.isImageFile(file.getName()) || FileUtils.isTextFile(file.getName())) {
                    viewModel.startTranscriptionTask(file);
                } else {
                    showAudioRecordDialog(file);
                }
            }
        });
        getSupportFragmentManager().setFragmentResultListener(
                TaskOptionsBottomSheetDialogFragment.REQUEST_KEY,
                this,
                (requestKey, result) -> {
                    String taskKey = result.getString(TaskOptionsBottomSheetDialogFragment.ARG_TASK_KEY);
                    if (taskKey != null && taskAdapter != null) {
                        for (TaskCardUiState item : taskAdapter.getCurrentList()) {
                            if (Objects.equals(item.taskKey, taskKey)) {
                                handleTaskOptionsResult(item, result);
                                break;
                            }
                        }
                    }
                }
        );
        getSupportFragmentManager().setFragmentResultListener(
                SetupSessionDialogFragment.REQUEST_KEY,
                this,
                (requestKey, result) -> {
                    String action = result.getString(SetupSessionDialogFragment.RESULT_ACTION);
                    if (SetupSessionDialogFragment.ACTION_DOWNLOAD_LARGE_MODEL.equals(action)) {
                        onDownloadLargeModelRequested();
                    } else if (SetupSessionDialogFragment.ACTION_CHOOSE_OTHER_MODEL.equals(action)) {
                        onChooseOtherModelRequested();
                    } else if (SetupSessionDialogFragment.ACTION_SKIP_SETUP.equals(action)) {
                        onSkipSetupRequested();
                    }
                }
        );
    }

    @Override
    protected void onSaveInstanceState(@NonNull Bundle outState) {
        super.onSaveInstanceState(outState);
        outState.putBoolean(STATE_SETUP_SESSION_HANDLED, setupSessionHandled);
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        handleIntent(intent);
    }

    private void handleIntent(Intent intent) {
        if (intent == null) {
            Logger.d(TAG, "handleIntent: intent is null");
            return;
        }
        String action = intent.getAction();
        String type = intent.getType();
        Logger.d(TAG, "handleIntent: action=" + action + ", type=" + type);

        if (Intent.ACTION_SEND.equals(action) && type != null) {
            android.net.Uri uri = IntentCompat.getParcelableExtra(intent, Intent.EXTRA_STREAM, android.net.Uri.class);
            Logger.d(TAG, "handleIntent: ACTION_SEND uri=" + uri);
            if (uri != null) {
                handleSharedUri(uri);
            } else {
                Logger.w(TAG, "handleIntent: EXTRA_STREAM is null");
            }
        } else if (Intent.ACTION_SEND_MULTIPLE.equals(action) && type != null) {
            ArrayList<android.net.Uri> uris = IntentCompat.getParcelableArrayListExtra(intent, Intent.EXTRA_STREAM, android.net.Uri.class);
            Logger.d(TAG, "handleIntent: ACTION_SEND_MULTIPLE uris=" + uris);
            if (uris != null) {
                for (android.net.Uri uri : uris) {
                    handleSharedUri(uri);
                }
            }
        } else if (Intent.ACTION_MAIN.equals(action)) {
            boolean isModelTransferActive = viewModel.downloadingModelName.getValue() != null
                    || viewModel.loadingModelName.getValue() != null;
            boolean hasDialogFragment = hasActiveDialogFragment();
            boolean isModelPickerActive = ModelPickerAndDownloader.isShowing(this)
                    || isLocalModelImportPickerActive;
            if (isModelTransferActive
                    || hasDialogFragment
                    || isModelPickerActive
                    || activeTutorialSequence != null) {
                return;
            }
            if (settingsViewModel.isBareState()
                    && !settingsViewModel.isTutorialShown()
                    && !setupSessionHandled) {
                if (!getSupportFragmentManager().isStateSaved()
                        && getSupportFragmentManager().findFragmentByTag(SetupSessionDialogFragment.TAG) == null) {
                    SetupSessionDialogFragment.newInstance().show(getSupportFragmentManager(), SetupSessionDialogFragment.TAG);
                }
            } else {
                binding.toolbar.post(showTutorialRunnable);
            }
        }
    }

    private boolean hasActiveDialogFragment() {
        for (Fragment fragment : getSupportFragmentManager().getFragments()) {
            if (fragment instanceof DialogFragment dialogFragment && fragment.isAdded()) {
                if (dialogFragment.getDialog() != null && dialogFragment.getDialog().isShowing()) {
                    return true;
                }
            }
        }
        return false;
    }

    private boolean shouldSuppressModelProgressDialogs() {
        return suppressModelDialogsForPendingTutorial || activeTutorialSequence != null;
    }

    private void onDownloadLargeModelRequested() {
        setupSessionHandled = true;
        suppressModelDialogsForPendingTutorial = true;
        pendingBackgroundDownloadSnackbar = true;
        settingsViewModel.setGeminiSelected(false);
        viewModel.loadLocalModel("ggml-large.bin", true, null);
        binding.toolbar.post(showTutorialRunnable);
    }

    private void onChooseOtherModelRequested() {
        setupSessionHandled = true;
        onDownloadModelClick(null, () -> {
            if (binding != null) {
                binding.toolbar.post(showTutorialRunnable);
            }
        });
    }

    private void onSkipSetupRequested() {
        setupSessionHandled = true;
        binding.toolbar.post(showTutorialRunnable);
    }

    private void checkAndShowDownloadingProgressDialog() {
        if (viewModel == null || shouldSuppressModelProgressDialogs()) return;
        if (viewModel.isDownloadDialogDismissedToBackground()) return;
        String downloadingModel = viewModel.downloadingModelName.getValue();
        if (downloadingModel != null && !getSupportFragmentManager().isStateSaved()) {
            if (getSupportFragmentManager().findFragmentByTag("DriveWebDownload") != null) {
                return;
            }
            if (getSupportFragmentManager().findFragmentByTag("DownloadProgress") == null) {
                DownloadProgressDialogFragment.newInstance(downloadingModel).show(getSupportFragmentManager(), "DownloadProgress");
            }
        }
    }

    private void checkAndShowModelLoadingDialog() {
        if (viewModel == null || shouldSuppressModelProgressDialogs()) return;
        if (viewModel.isDownloadDialogDismissedToBackground()) return;
        String loadingModel = viewModel.loadingModelName.getValue();
        if (loadingModel != null && !getSupportFragmentManager().isStateSaved()) {
            if (getSupportFragmentManager().findFragmentByTag("ModelLoading") == null) {
                ModelLoadingDialogFragment.newInstance(loadingModel).show(getSupportFragmentManager(), "ModelLoading");
            }
        }
    }

    private void showTutorialPrompt() {
        if (activeTutorialSequence != null) {
            activeTutorialSequence.dismiss();
            activeTutorialSequence = null;
        }

        MaterialTapTargetSequence sequence = TutorialManager.showTutorialPrompt(
                this,
                binding,
                settingsViewModel,
                showTutorialRunnable,
                new TutorialManager.TutorialListener() {
                    @Override
                    public void onTutorialCompleted() {
                        activeTutorialSequence = null;
                        suppressModelDialogsForPendingTutorial = false;
                        pendingBackgroundDownloadSnackbar = false;
                        checkEmptyState();
                        checkAndShowDownloadingProgressDialog();
                        checkAndShowModelLoadingDialog();
                        showSnackbar(getString(R.string.tutorial_completed));
                    }

                    @Override
                    public void onTutorialSkipped() {
                        activeTutorialSequence = null;
                        suppressModelDialogsForPendingTutorial = false;
                        pendingBackgroundDownloadSnackbar = false;
                        checkEmptyState();
                        checkAndShowDownloadingProgressDialog();
                        checkAndShowModelLoadingDialog();
                        showSnackbar(getString(R.string.tutorial_skipped));
                    }
                }
        );

        if (sequence != null) {
            activeTutorialSequence = sequence;
            suppressModelDialogsForPendingTutorial = false;
            checkEmptyState();
            dismissActiveSnackbar();
            if (pendingBackgroundDownloadSnackbar) {
                pendingBackgroundDownloadSnackbar = false;
                boolean isTransferActive = viewModel.downloadingModelName.getValue() != null
                        || viewModel.loadingModelName.getValue() != null;
                if (isTransferActive) {
                    showSnackbar(getString(R.string.tutorial_setup_download_started));
                }
            }
        } else {
            activeTutorialSequence = null;
            if (settingsViewModel.isTutorialShown()) {
                suppressModelDialogsForPendingTutorial = false;
                pendingBackgroundDownloadSnackbar = false;
            }
            checkEmptyState();
            checkAndShowDownloadingProgressDialog();
            checkAndShowModelLoadingDialog();
        }
    }

    private void handleSharedUri(android.net.Uri uri) {
        viewModel.handleSharedUri(uri, FileUtils.getFileName(this, uri));
    }

    private static boolean isBusyGuardedMenuItem(int itemId) {
        for (int lockedId : BUSY_LOCKED_MENU_IDS) {
            if (lockedId == itemId) {
                return true;
            }
        }
        return false;
    }

    private void updateExecutionBusyMenuState(boolean busy) {
        if (binding == null) return;
        for (int menuId : BUSY_LOCKED_MENU_IDS) {
            MenuItem menuItem = binding.toolbar.getMenu().findItem(menuId);
            if (menuItem != null) {
                menuItem.setEnabled(!busy);
                if (menuItem.getIcon() != null) {
                    menuItem.getIcon().setAlpha(busy ? 128 : 255);
                }
            }
        }
    }

    private void onRecordAudioClick() {
        if (viewModel.isExecutionBusy()) {
            AppExecutionState state = viewModel.getExecutionState();
            int messageRes = state == AppExecutionState.RECORDING
                    ? R.string.system_busy_recording
                    : R.string.cannot_record_while_transcribing;
            showSnackbar(getString(messageRes));
            return;
        }
        showAudioRecordDialog(null);
    }

    private void showAudioRecordDialog(@Nullable File audioFile) {
        if (getSupportFragmentManager().findFragmentByTag("AudioRecord") != null) {
            return;
        }
        AudioRecordDialogFragment.newInstance(audioFile).show(getSupportFragmentManager(), "AudioRecord");
    }

    private void showLogWindowDialog() {
        LogWindowDialogFragment dialog = new LogWindowDialogFragment();
        dialog.setOnLogClearedListener(() -> {
            if (binding != null) {
                showSnackbar(getString(R.string.logs_cleared));
            }
        });
        dialog.show(getSupportFragmentManager(), "Logs");
    }

    private void onDownloadModelClick(@Nullable View view) {
        if (viewModel != null) {
            if (viewModel.downloadingModelName.getValue() != null) {
                viewModel.restoreDownloadDialogFromBackground();
                checkAndShowDownloadingProgressDialog();
                return;
            }
            if (viewModel.loadingModelName.getValue() != null) {
                viewModel.restoreDownloadDialogFromBackground();
                checkAndShowModelLoadingDialog();
                return;
            }
        }
        onDownloadModelClick(view, null);
    }

    private void onDownloadModelClick(@Nullable View view, @Nullable Runnable onSetupFlowFinished) {
        final boolean[] finishedNotified = new boolean[]{false};
        Runnable notifyFinishedOnce = () -> {
            pendingImportOnFlowFinished = null;
            if (onSetupFlowFinished != null && !finishedNotified[0]) {
                finishedNotified[0] = true;
                onSetupFlowFinished.run();
            }
        };
        ModelPickerAndDownloader.show(this, viewModel, settingsViewModel, view, true, new ModelPickerAndDownloader.OnModelLoadingListener() {
            @Override
            public void onLoadingStarted() {
                if (view != null) view.setEnabled(false);
            }

            @Override
            public void onLoadingFinished() {
                if (view != null) view.setEnabled(true);
                updateModelSubtitle();
                notifyFinishedOnce.run();
            }

            @Override
            public void onSetupCancelled() {
                notifyFinishedOnce.run();
            }

            @Override
            public void onGeminiConfigured() {
                notifyFinishedOnce.run();
            }

            @Override
            public void onImportLocalModelRequested() {
                pendingImportOnFlowFinished = notifyFinishedOnce;
            }

            @Override
            public void onError(String message) {
                outputMsg(message);
            }
        });
    }

    private void updateModelSubtitle() {
        updateModelSubtitle(settingsViewModel.getCurrentModelName());
    }

    private void updateModelSubtitle(String rawModelName) {
        if (binding == null) return;

        boolean isOnline = settingsViewModel.isGeminiSelectedValue();
        boolean isReady;
        String displayName;

        if (isOnline) {
            displayName = getString(R.string.mode_online);
            isReady = !settingsViewModel.getGeminiApiKey().trim().isEmpty();
        } else {
            displayName = ModelUtils.formatModelDisplayName(this, rawModelName);
            boolean verifiedOnDisk = rawModelName != null
                    && !rawModelName.trim().isEmpty()
                    && ModelRepository.verifyModel(this, rawModelName);
            boolean loadedInNative = il.co.bensavit.beep.single.LocalWhisper.INSTANCE.isInitialized()
                    && (rawModelName == null || (il.co.bensavit.beep.single.LocalWhisper.INSTANCE.getCurrentModelName() != null && il.co.bensavit.beep.single.LocalWhisper.INSTANCE.getCurrentModelName().endsWith(rawModelName)));
            isReady = verifiedOnDisk || loadedInNative;
        }

        String subtitleText = ModelUtils.formatModelSubtitle(this, displayName, isOnline, isReady);

        int activeTasks = TaskRepository.getInstance(this).getActiveTaskCount();
        if (activeTasks > 0) {
            binding.toolbar.setSubtitle(subtitleText + " • " + getString(R.string.background_tasks_running, activeTasks));
        } else {
            binding.toolbar.setSubtitle(subtitleText);
        }
    }

    private void outputMsg(String msg) {
        showSnackbar(msg);
    }

    private void onHistoryClick(View v) {
        showHistory();
    }

    private void showHistory() {
        HistoryFilePicker.newInstance(viewModel.getSharedFilesDir())
                .show(getSupportFragmentManager(), "MaterialFilePicker");
    }

    private boolean onClearLongClick(View v) {
        performClear(true);
        return true;
    }

    private void onClearClick(View v) {
        performClear(false);
    }

    private void performClear(boolean unloadNativeModel) {
        if (TaskRepository.getInstance(this).hasRunningTask() || (viewModel != null && viewModel.getExecutionState() != AppExecutionState.IDLE)) {
            showSnackbar(getString(R.string.cannot_clear_running_tasks));
            return;
        }

        int titleRes = unloadNativeModel ? R.string.dialog_clear_all_title : R.string.dialog_clear_tasks_title;
        int messageRes = unloadNativeModel ? R.string.dialog_clear_all_message : R.string.dialog_clear_tasks_message;

        new MaterialAlertDialogBuilder(this)
                .setTitle(titleRes)
                .setMessage(messageRes)
                .setPositiveButton(R.string.button_clear, (dialog, which) -> {
                    if (TaskRepository.getInstance(this).hasRunningTask() || (viewModel != null && viewModel.getExecutionState() != AppExecutionState.IDLE)) {
                        showSnackbar(getString(R.string.cannot_clear_running_tasks));
                        return;
                    }
                    if (viewModel != null) {
                        viewModel.clearAllResources(unloadNativeModel);
                    }
                    updateModelSubtitle();
                    updateToggleAllButtonState();
                })
                .setNegativeButton(R.string.button_cancel, null)
                .show();
    }

    private boolean isModelMissing() {
        if (settingsViewModel.isGeminiSelectedValue()) {
            String apiKey = settingsViewModel.getGeminiApiKey();
            if (apiKey.trim().isEmpty()) {
                showSnackbar(getString(R.string.gemini_key_required), getString(R.string.action_configure_gemini),
                        v -> new GeminiConfigDialogFragment().show(getSupportFragmentManager(), "GeminiConfig"));
                new GeminiConfigDialogFragment().show(getSupportFragmentManager(), "GeminiConfig");
                return true;
            }
        } else {
            String modelName = settingsViewModel.getCurrentModelName();
            boolean modelOnDisk = il.co.bensavit.beep.data.ModelRepository.verifyModel(this, modelName);
            boolean isInitialized = il.co.bensavit.beep.single.LocalWhisper.INSTANCE.isInitialized();
            if (!modelOnDisk && !isInitialized) {
                showSnackbar(getString(R.string.model_not_loaded_message), getString(R.string.button_load_model),
                        v -> onDownloadModelClick(null));
                new MaterialAlertDialogBuilder(this)
                        .setTitle(R.string.model_not_loaded_title)
                        .setMessage(R.string.model_not_loaded_message)
                        .setPositiveButton(R.string.button_load_model, (dialog, which) -> onDownloadModelClick(null))
                        .setNegativeButton(R.string.button_cancel, null)
                        .show();
                return true;
            }
        }
        return false;
    }

    private void showPendingSharedModelTaskDialog(@NonNull String taskKey, @NonNull File file) {
        if (getSupportFragmentManager().findFragmentByTag("PendingSharedModelTask") == null) {
            PendingSharedModelTaskDialogFragment.newInstance(taskKey, file)
                    .show(getSupportFragmentManager(), "PendingSharedModelTask");
        }
    }

    public void checkForUpdatesManually() {
        if (inAppUpdateManager != null) {
            inAppUpdateManager.checkForUpdates(true);
        }
    }

    private void showLanguagePickerDialog() {
        String[] languages = getResources().getStringArray(R.array.languages);
        if (languages.length > 0) {
            languages[0] = getString(R.string.default_language);
        }
        String[] languageCodes = getResources().getStringArray(R.array.language_codes);
        String currentCode = settingsViewModel.getLanguage();
        if (currentCode == null || currentCode.trim().isEmpty()) {
            currentCode = "auto";
        }

        int selectedIndex = 0;
        for (int i = 0; i < languageCodes.length; i++) {
            if (languageCodes[i].equalsIgnoreCase(currentCode)) {
                selectedIndex = i;
                break;
            }
        }

        String currentLanguageName = (selectedIndex == 0 || selectedIndex >= languages.length) 
                ? getString(R.string.default_language) 
                : languages[selectedIndex];

        new MaterialAlertDialogBuilder(this)
                .setTitle(getString(R.string.language_selector_title_format, currentLanguageName))
                .setSingleChoiceItems(languages, selectedIndex, (dialog, which) -> {
                    if (which >= 0 && which < languageCodes.length) {
                        String selectedCode = languageCodes[which];
                        settingsViewModel.setLanguage(selectedCode);

                        String currentModel = settingsViewModel.getCurrentModelName();
                        boolean isGemini = settingsViewModel.isGeminiSelectedValue();
                        if (!isGemini && ModelUtils.isLanguageConflicting(MainActivity.this, currentModel, selectedCode)) {
                            String modelDisplayName = ModelUtils.formatModelDisplayName(MainActivity.this, currentModel);
                            String errorMessage = getString(R.string.error_language_model_conflict, modelDisplayName);
                            showSnackbar(errorMessage);
                        } else {
                            String langName = languages[which];
                            showSnackbar(getString(R.string.language_selector_hint) + ": " + langName);
                        }
                    }
                    dialog.dismiss();
                })
                .setNegativeButton(R.string.button_cancel, null)
                .show();
    }

    private boolean hasTasksWithResult() {
        if (taskAdapter == null) return false;
        for (TaskCardUiState item : taskAdapter.getCurrentList()) {
            if (item.hasSucceededResult()) {
                return true;
            }
        }
        return false;
    }

    private boolean areAllTasksMinimized() {
        if (taskAdapter == null) return true;
        for (TaskCardUiState item : taskAdapter.getCurrentList()) {
            if (item.hasSucceededResult() && item.isCardExpanded()) {
                return false;
            }
        }
        return true;
    }

    private void updateToggleAllButtonState() {
        if (binding == null) return;
        boolean hasTask = hasTasksWithResult();
        boolean allMinimized = areAllTasksMinimized();
        binding.buttonToggleAllTasks.setEnabled(hasTask);
        binding.buttonToggleAllTasks.setIconResource(allMinimized ? R.drawable.ic_unfold_more : R.drawable.ic_unfold_less);
        binding.buttonToggleAllTasks.setContentDescription(getString(allMinimized ? R.string.expand_all_tasks : R.string.minimize_all_tasks));
        TooltipCompat.setTooltipText(binding.buttonToggleAllTasks, getString(allMinimized ? R.string.expand_all_tasks : R.string.minimize_all_tasks));
    }

    private void setAllTasksMinimized(boolean minimize) {
        if (viewModel == null) return;
        viewModel.updateAllTaskExpandStates(!minimize, !minimize);
    }

    private void minimizeOtherTasks(String keepTaskKey) {
        if (viewModel == null) return;
        viewModel.setOtherTasksMinimized(keepTaskKey);
    }

    private void showTaskCardContextMenu(View anchorView, String currentTaskKey) {
        PopupMenu popup = new PopupMenu(this, anchorView);
        popup.getMenu().add(0, 1, 0, getString(R.string.minimize_all_tasks));
        popup.getMenu().add(0, 2, 1, getString(R.string.expand_all_tasks));
        if (currentTaskKey != null) {
            popup.getMenu().add(0, 3, 2, getString(R.string.minimize_other_tasks));
        }
        popup.setOnMenuItemClickListener(item -> {
            int id = item.getItemId();
            if (id == 1) {
                setAllTasksMinimized(true);
                return true;
            } else if (id == 2) {
                setAllTasksMinimized(false);
                return true;
            } else if (id == 3 && currentTaskKey != null) {
                minimizeOtherTasks(currentTaskKey);
                return true;
            }
            return false;
        });
        popup.show();
    }

    private void showTaskOptionsDialog(@NonNull TaskCardUiState item) {
        TaskOptionsBottomSheetDialogFragment.newInstance(item)
                .show(getSupportFragmentManager(), "TaskOptionsBottomSheetDialogFragment");
    }

    private void handleTaskOptionsResult(@NonNull TaskCardUiState item, @NonNull Bundle result) {
        String action = result.getString(TaskOptionsBottomSheetDialogFragment.RESULT_ACTION);
        if (action == null) {
            return;
        }

        switch (action) {
            case TaskOptionsBottomSheetDialogFragment.ACTION_COPY_TEXT:
                copyAllTaskTextToClipboard(item);
                break;
            case TaskOptionsBottomSheetDialogFragment.ACTION_PLAY_AUDIO:
                if (item.file != null) {
                    showAudioRecordDialog(item.file);
                }
                break;
            case TaskOptionsBottomSheetDialogFragment.ACTION_TRANSLATE:
                shareTextForTranslation(item);
                break;
            case TaskOptionsBottomSheetDialogFragment.ACTION_RESEND_TASK:
                showResendTaskDialog(item);
                break;
            case TaskOptionsBottomSheetDialogFragment.ACTION_VIEW_LOG:
                showTaskLogDialog(item);
                break;
            case TaskOptionsBottomSheetDialogFragment.ACTION_RENAME_FILE:
                if (item.isRunning() || (item.file != null && viewModel.isFileBeingTranscribed(item.file))) {
                    showSnackbar(getString(R.string.cannot_change_settings_while_transcribing));
                    return;
                }
                if (item.file != null) {
                    FileUtils.showRenameDialog(
                            MainActivity.this,
                            item.file,
                            (oldFile, targetFile) -> {
                                if (item.isRunning() || viewModel.isFileBeingTranscribed(oldFile)) {
                                    showSnackbar(getString(R.string.cannot_change_settings_while_transcribing));
                                    return false;
                                }
                                return true;
                            },
                            newFile -> viewModel.updateTaskEntryFile(item.taskKey, newFile)
                    );
                }
                break;
            case TaskOptionsBottomSheetDialogFragment.ACTION_REMOVE_TASK:
                if (item.isRunning()) {
                    new MaterialAlertDialogBuilder(MainActivity.this)
                            .setTitle(R.string.dialog_cancel_and_remove_task_title)
                            .setMessage(getString(R.string.dialog_cancel_and_remove_task_message, item.fileName))
                            .setPositiveButton(R.string.remove, (d, w) -> viewModel.removeTaskEntry(item.taskKey))
                            .setNegativeButton(R.string.button_cancel, null)
                            .show();
                } else {
                    viewModel.removeTaskEntry(item.taskKey);
                }
                break;
        }
    }

    private void copyAllTaskTextToClipboard(@NonNull TaskCardUiState item) {
        if (!item.hasSucceededResult()) {
            showSnackbar(getString(R.string.no_text_to_copy));
            return;
        }
        String cleanText = item.parsedResult.getAllText().trim();
        if (cleanText.isEmpty()) {
            showSnackbar(getString(R.string.no_text_to_copy));
            return;
        }
        copyTranscriptionToClipboard(cleanText);
    }

    private void showTaskLogDialog(@NonNull TaskCardUiState item) {
        LogWindowDialogFragment dialog = LogWindowDialogFragment.newInstanceForTask(
                item.taskKey,
                item.fileName,
                item.taskLogs
        );
        dialog.show(getSupportFragmentManager(), "TaskLogs");
    }

    private void shareTextForTranslation(@NonNull TaskCardUiState item) {
        if (!item.hasSucceededResult()) {
            return;
        }

        String cleanText = item.parsedResult.getPrimaryText().trim();
        if (cleanText.isEmpty()) {
            return;
        }

        Intent sendIntent = new Intent(Intent.ACTION_SEND);
        sendIntent.setType("text/plain");
        sendIntent.putExtra(Intent.EXTRA_TEXT, cleanText);

        List<android.content.pm.ResolveInfo> matches = getPackageManager().queryIntentActivities(sendIntent, 0);
        String targetPackage = null;
        for (android.content.pm.ResolveInfo info : matches) {
            if (info.activityInfo != null && info.activityInfo.packageName != null) {
                String pkg = info.activityInfo.packageName.toLowerCase();
                if (pkg.contains("translate") || pkg.contains("deepl") || pkg.contains("translator")) {
                    targetPackage = info.activityInfo.packageName;
                    break;
                }
            }
        }

        if (targetPackage != null) {
            sendIntent.setPackage(targetPackage);
            try {
                startActivity(sendIntent);
            } catch (Exception e) {
                sendIntent.setPackage(null);
                Intent chooserIntent = Intent.createChooser(sendIntent, getString(R.string.option_translate));
                startActivity(chooserIntent);
            }
        } else {
            showSnackbar(getString(R.string.no_translation_app));
            Intent chooserIntent = Intent.createChooser(sendIntent, getString(R.string.option_translate));
            startActivity(chooserIntent);
        }
    }

    private void showResendTaskDialog(@NonNull TaskCardUiState item) {
        // Disallow resending tasks while actively RUNNING to protect in-progress
        // native Whisper C++ or Gemini API inference from being prematurely aborted
        // and to prevent scheduling duplicate background WorkManager jobs.
        if (item.isRunning()) {
            showSnackbar(getString(R.string.cannot_resend_running_task));
            return;
        }

        MaterialAlertDialogBuilder builder = new MaterialAlertDialogBuilder(this)
                .setTitle(R.string.dialog_resend_title)
                .setMessage(getString(R.string.dialog_resend_message, item.fileName))
                .setPositiveButton(R.string.button_resend_current, (dialog, which) -> {
                    boolean isNonAudio = item.file != null && (FileUtils.isImageFile(item.file.getName()) || FileUtils.isTextFile(item.file.getName()));
                    boolean isGemini = isNonAudio || settingsViewModel.isGeminiSelectedValue();
                    if (isGemini) {
                        if (settingsViewModel.getGeminiApiKey().trim().isEmpty()) {
                            String keyRequestKey = "GeminiConfig_resend_current_" + item.taskKey;
                            getSupportFragmentManager().setFragmentResultListener(keyRequestKey, MainActivity.this, (requestKey, bundle) -> {
                                getSupportFragmentManager().clearFragmentResultListener(keyRequestKey);
                                if (bundle.getBoolean(GeminiConfigDialogFragment.RESULT_SETUP_CONFIGURED)
                                        && !settingsViewModel.getGeminiApiKey().trim().isEmpty()) {
                                    viewModel.resendTask(item.taskKey, item.file, settingsViewModel.getGeminiModelName(), true);
                                }
                            });
                            showSnackbar(getString(R.string.gemini_key_required), getString(R.string.action_configure_gemini),
                                    v -> GeminiConfigDialogFragment.newInstance(keyRequestKey, false).show(getSupportFragmentManager(), "GeminiConfig"));
                            GeminiConfigDialogFragment.newInstance(keyRequestKey, false).show(getSupportFragmentManager(), "GeminiConfig");
                            return;
                        }
                    } else if (isModelMissing()) {
                        return;
                    }
                    String currentModel = isGemini ? settingsViewModel.getGeminiModelName() : settingsViewModel.getCurrentModelName();
                    viewModel.resendTask(item.taskKey, item.file, currentModel, isGemini);
                })
                .setNeutralButton(R.string.button_choose_model, (dialog, which) -> {
                    boolean isNonAudio = item.file != null && (FileUtils.isImageFile(item.file.getName()) || FileUtils.isTextFile(item.file.getName()));
                    boolean isGemini = isNonAudio || settingsViewModel.isGeminiSelectedValue();
                    if (isGemini) {
                        String resendRequestKey = "ChooseGeminiModelResult_resend_" + item.taskKey;
                        getSupportFragmentManager().setFragmentResultListener(resendRequestKey, MainActivity.this, (requestKey, bundle) -> {
                            getSupportFragmentManager().clearFragmentResultListener(resendRequestKey);
                            String selectedModel = bundle.getString("selected_model", settingsViewModel.getGeminiModelName());
                            viewModel.resendTask(item.taskKey, item.file, selectedModel, true);
                        });
                        ChooseGeminiModelDialogFragment.newInstance(resendRequestKey, false)
                                .show(getSupportFragmentManager(), "ChooseGeminiModel");
                        showSnackbar(getString(R.string.action_choose_gemini_model));
                    } else {
                        ModelPickerAndDownloader.show(
                                MainActivity.this,
                                viewModel,
                                settingsViewModel,
                                null,
                                false,
                                new ModelPickerAndDownloader.OnModelLoadingListener() {
                                    @Override
                                    public void onLoadingStarted() {}

                                    @Override
                                    public void onLoadingFinished() {}

                                    @Override
                                    public void onModelReady(@NonNull String selectedModelName) {
                                        if (ModelRepository.verifyModel(getApplicationContext(), selectedModelName)
                                                || (LocalWhisper.INSTANCE.isInitialized()
                                                    && LocalWhisper.INSTANCE.getCurrentModelName() != null
                                                    && LocalWhisper.INSTANCE.getCurrentModelName().endsWith(selectedModelName))) {
                                            viewModel.resendTask(item.taskKey, item.file, selectedModelName, false);
                                        }
                                    }

                                    @Override
                                    public void onGeminiConfigured() {
                                        if (!settingsViewModel.getGeminiApiKey().trim().isEmpty()) {
                                            viewModel.resendTask(item.taskKey, item.file, settingsViewModel.getGeminiModelName(), true);
                                        }
                                    }

                                    @Override
                                    public void onError(String message) {
                                        outputMsg(message);
                                    }
                                }
                        );
                    }
                })
                .setNegativeButton(R.string.button_cancel, null);

        builder.show();
    }

    private void setupTaskContainerGesture() {
        GestureDetector doubleTapDetector = new GestureDetector(this, new GestureDetector.SimpleOnGestureListener() {
            @Override
            public boolean onDown(@NonNull MotionEvent e) {
                return true;
            }

            @Override
            public boolean onDoubleTap(@NonNull MotionEvent e) {
                if (binding == null || !hasTasksWithResult()) return false;
                boolean shouldMinimize = !areAllTasksMinimized();
                setAllTasksMinimized(shouldMinimize);
                showSnackbar(getString(shouldMinimize ? R.string.minimize_all_tasks : R.string.expand_all_tasks));
                return true;
            }
        });

        binding.recyclerViewTasks.addOnItemTouchListener(new androidx.recyclerview.widget.RecyclerView.SimpleOnItemTouchListener() {
            @Override
            public boolean onInterceptTouchEvent(@NonNull androidx.recyclerview.widget.RecyclerView rv, @NonNull MotionEvent e) {
                doubleTapDetector.onTouchEvent(e);
                return false;
            }
        });
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (viewModel != null) {
            viewModel.preWarmOfflineModel();
        }
        if (inAppUpdateManager != null) {
            inAppUpdateManager.checkOnResume();
        }
        checkEmptyState();
        updateModelSubtitle();
        updateBackgroundAnimatorState();
        checkAndShowDownloadingProgressDialog();
        checkAndShowModelLoadingDialog();
    }

    private void updateBackgroundAnimatorState() {
        if (backgroundAnimator != null && binding != null && viewModel != null) {
            if (Boolean.TRUE.equals(il.co.bensavit.beep.data.TaskRepository.getInstance(this).isAnyTaskRunningLiveData.getValue())) {
                backgroundAnimator.pause(binding.getRoot());
            } else {
                backgroundAnimator.start(binding.getRoot());
            }
        }
    }

    @Override
    protected void onPause() {
        super.onPause();
        if (binding != null && binding.lottieEmptyState.isAnimating()) {
            binding.lottieEmptyState.pauseAnimation();
        }
        suppressModelDialogsForPendingTutorial = false;
        pendingBackgroundDownloadSnackbar = false;
        if (activeTutorialSequence != null) {
            activeTutorialSequence.dismiss();
            activeTutorialSequence = null;
        }
        if (backgroundAnimator != null) {
            backgroundAnimator.pause(binding != null ? binding.getRoot() : null);
        }
    }

    @Override
    protected void onDestroy() {
        if (settingsViewModel != null) {
            settingsViewModel.setAdditionalLockChecker(null);
            settingsViewModel.setOfflineModelLockChecker(null);
        }
        isLocalModelImportPickerActive = false;
        suppressModelDialogsForPendingTutorial = false;
        pendingBackgroundDownloadSnackbar = false;
        pendingImportOnFlowFinished = null;
        dismissActiveSnackbar();
        if (activeTutorialSequence != null) {
            activeTutorialSequence.dismiss();
            activeTutorialSequence = null;
        }
        if (binding != null) {
            binding.toolbar.removeCallbacks(showTutorialRunnable);
        }
        if (inAppUpdateManager != null) {
            inAppUpdateManager.unregister();
        }
        backgroundAnimator.stop();
        binding = null;
        super.onDestroy();
    }
}
