package il.co.bensavit.beep.ui.dialogs;

import android.Manifest;
import android.app.Dialog;
import android.content.Context;
import android.content.DialogInterface;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.media.MediaPlayer;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.view.View;
import android.widget.Button;
import android.widget.TextView;

import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.appcompat.app.AlertDialog;
import androidx.core.content.ContextCompat;
import androidx.appcompat.app.AppCompatActivity;
import androidx.fragment.app.DialogFragment;
import androidx.fragment.app.FragmentManager;
import androidx.lifecycle.ViewModelProvider;

import com.google.android.material.button.MaterialButton;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;

import java.io.File;
import java.util.Locale;

import il.co.bensavit.beep.MainViewModel;
import il.co.bensavit.beep.R;
import il.co.bensavit.beep.SettingsViewModel;
import il.co.bensavit.beep.audio.PcmWavRecorder;
import il.co.bensavit.beep.data.AppExecutionState;
import il.co.bensavit.beep.data.ModelRepository;
import il.co.bensavit.beep.single.LocalWhisper;
import il.co.bensavit.beep.ui.ModelPickerAndDownloader;
import il.co.bensavit.beep.utils.FileUtils;
import il.co.bensavit.beep.utils.Logger;

/**
 * Dialog fragment providing two distinct, linear audio modes:
 * <ul>
 *   <li><b>Player Mode ({@code existingFile != null}):</b> Read-only playback and optional
 *       transcription of an existing task or history audio file.</li>
 *   <li><b>Recorder Mode ({@code existingFile == null}):</b> Direct 16kHz mono PCM WAV capture
 *       supporting append-only Pause/Resume, preview playback, explicit Reset, and Transcribe.</li>
 * </ul>
 */
public class AudioRecordDialogFragment extends DialogFragment {

    private static final String TAG = "AudioRecordDialog";
    private static final String ARG_FILE_PATH = "arg_file_path";
    private static final String KEY_RECORDED_WAV_PATH = "key_recorded_wav_path";
    private static final String KEY_SAVED_PLAYBACK_POS_MS = "key_saved_playback_pos_ms";
    private static final String KEY_GEMINI_SETUP_PENDING = "key_gemini_setup_pending";
    static final String REQUEST_KEY_GEMINI_CONFIG = "request_key_gemini_config";

    public enum AudioState {
        PAUSED,
        PLAYING,
        RECORDING
    }

    static final class EngineSetupRequest {
        private boolean pending;

        void begin() {
            pending = true;
        }

        boolean isPending() {
            return pending;
        }

        boolean complete(boolean engineReady) {
            if (!pending || !engineReady) {
                return false;
            }
            pending = false;
            return true;
        }

        void cancel() {
            pending = false;
        }
    }

    private final PcmWavRecorder wavRecorder = new PcmWavRecorder();
    private final Handler timerHandler = new Handler(Looper.getMainLooper());
    private final EngineSetupRequest engineSetupRequest = new EngineSetupRequest();

    @Nullable
    private MediaPlayer player;
    @Nullable
    private File existingFile;
    @Nullable
    private File recordedWavFile;

    private int savedPlaybackPosMs = 0;
    private boolean isSeekPending = false;
    private boolean isGeminiSetupPending = false;
    private AudioState currentState = AudioState.PAUSED;

    private TextView fileNameTextView;
    private TextView statusTextView;
    private TextView timerTextView;
    private TextView noticeTextView;
    private TextView bareStateNoticeTextView;

    private MaterialButton rewindButton;
    private MaterialButton playButton;
    private MaterialButton forwardButton;
    private MaterialButton recordButton;
    private MaterialButton resetButton;

    private MainViewModel viewModel;

    static boolean isValidAudioFile(@Nullable File file) {
        if (file == null || !file.exists()) {
            return false;
        }
        if (file.getName().toLowerCase(Locale.ROOT).endsWith(".wav")) {
            return file.length() > PcmWavRecorder.WAV_HEADER_SIZE;
        }
        return file.length() > 0L;
    }

    static int clampPlaybackPosition(int savedPosMs, int durationMs) {
        if (savedPosMs <= 0 || durationMs <= 0) {
            return 0;
        }
        return Math.min(savedPosMs, durationMs);
    }

    static boolean shouldSampleLivePlayerPosition(
            @NonNull AudioState currentState,
            boolean isSeekPending
    ) {
        return currentState == AudioState.PLAYING && !isSeekPending;
    }

    static int resolveEffectivePlaybackPositionMs(
            @NonNull AudioState currentState,
            boolean isSeekPending,
            boolean hasPlayer,
            int livePlayerPosMs,
            int savedPosMs
    ) {
        if (hasPlayer && shouldSampleLivePlayerPosition(currentState, isSeekPending)) {
            return Math.max(0, livePlayerPosMs);
        }
        return Math.max(0, savedPosMs);
    }

    static boolean shouldRewindBeforePlay(int positionMs, int durationMs) {
        return durationMs > 0 && positionMs >= durationMs;
    }

    static boolean requiresGeminiEngine(@Nullable File file) {
        if (file == null) {
            return false;
        }
        String name = file.getName();
        return FileUtils.isImageFile(name) || FileUtils.isTextFile(name);
    }

    static boolean resolveBareState(
            boolean requiresGemini,
            boolean isGeminiConfigured,
            boolean isViewModelBareState
    ) {
        return requiresGemini ? !isGeminiConfigured : isViewModelBareState;
    }

    static void clearGeminiConfigResult(@NonNull FragmentManager fragmentManager) {
        fragmentManager.clearFragmentResultListener(REQUEST_KEY_GEMINI_CONFIG);
        fragmentManager.clearFragmentResult(REQUEST_KEY_GEMINI_CONFIG);
    }

    private boolean isReadOnlyPlayback() {
        return existingFile != null;
    }

    private final Runnable timerRunnable = new Runnable() {
        @Override
        public void run() {
            if (currentState == AudioState.RECORDING) {
                if (!wavRecorder.isRecording()) {
                    boolean failed = wavRecorder.hasCaptureFailed();
                    stopRecording(true);
                    if (failed && viewModel != null && isAdded()) {
                        viewModel.showUserMessage(getString(R.string.error_recording_failed));
                    }
                    return;
                }
                updateTimerText(wavRecorder.getRecordedDurationMs());
                timerHandler.postDelayed(this, 250);
            } else if (currentState == AudioState.PLAYING && player != null) {
                final boolean sampled;
                final int currentPos;
                final int duration;
                try {
                    if (!isSeekPending && player.isPlaying()) {
                        currentPos = Math.max(0, player.getCurrentPosition());
                        duration = player.getDuration();
                        sampled = true;
                    } else {
                        currentPos = 0;
                        duration = 0;
                        sampled = false;
                    }
                } catch (Exception e) {
                    handlePlaybackError("Error polling MediaPlayer playback state", e);
                    return;
                }
                if (sampled) {
                    savedPlaybackPosMs = currentPos;
                    updateTimerTextWithDuration(currentPos, duration);
                    updateUiControlsState();
                }
                timerHandler.postDelayed(this, 250);
            }
        }
    };

    private final ActivityResultLauncher<String> requestPermissionLauncher =
            registerForActivityResult(new ActivityResultContracts.RequestPermission(), isGranted -> {
                if (!isAdded() || getContext() == null) return;
                if (isGranted) {
                    onRecordAction();
                } else {
                    onPauseAction(false);
                    if (statusTextView != null) {
                        statusTextView.setText(R.string.permission_record_audio_required);
                    }
                    if (shouldShowRequestPermissionRationale(Manifest.permission.RECORD_AUDIO)) {
                        if (viewModel != null && isAdded()) {
                            viewModel.showUserMessage(getString(R.string.permission_record_audio_required));
                        }
                    } else if (isAdded() && getContext() != null) {
                        new MaterialAlertDialogBuilder(requireContext())
                                .setTitle(R.string.recording_dialog_title)
                                .setMessage(R.string.permission_record_audio_required)
                                .setPositiveButton(R.string.button_configure, (dialog, which) -> {
                                    try {
                                        Context context = getContext();
                                        if (context != null) {
                                            Intent intent = new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS);
                                            Uri uri = Uri.fromParts("package", context.getPackageName(), null);
                                            intent.setData(uri);
                                            startActivity(intent);
                                        }
                                    } catch (Exception ignored) {
                                        // Ignore if system settings activity cannot be resolved on this device.
                                    }
                                })
                                .setNegativeButton(R.string.button_cancel, null)
                                .show();
                    }
                }
            });

    public static AudioRecordDialogFragment newInstance(@Nullable File audioFile) {
        AudioRecordDialogFragment fragment = new AudioRecordDialogFragment();
        if (audioFile != null) {
            Bundle args = new Bundle();
            args.putString(ARG_FILE_PATH, audioFile.getAbsolutePath());
            fragment.setArguments(args);
        }
        return fragment;
    }

    @NonNull
    @Override
    public Dialog onCreateDialog(@Nullable Bundle savedInstanceState) {
        setCancelable(false);
        viewModel = new ViewModelProvider(requireActivity()).get(MainViewModel.class);

        if (getArguments() != null) {
            String path = getArguments().getString(ARG_FILE_PATH);
            if (path != null) {
                existingFile = new File(path);
            }
        }

        if (savedInstanceState != null) {
            if (!isReadOnlyPlayback()) {
                String recordedPath = savedInstanceState.getString(KEY_RECORDED_WAV_PATH);
                if (recordedPath != null) {
                    recordedWavFile = new File(recordedPath);
                }
            }
            savedPlaybackPosMs = Math.max(0, savedInstanceState.getInt(KEY_SAVED_PLAYBACK_POS_MS, 0));
            if (savedInstanceState.getBoolean(KEY_GEMINI_SETUP_PENDING, false)) {
                isGeminiSetupPending = true;
                engineSetupRequest.begin();
                registerGeminiConfigResultListener();
            }
        } else if (!isReadOnlyPlayback() && viewModel.getExecutionState() == AppExecutionState.RECORDING) {
            viewModel.finishRecording();
        }

        View view = getLayoutInflater().inflate(R.layout.dialog_audio_record, null);
        fileNameTextView = view.findViewById(R.id.text_filename);
        statusTextView = view.findViewById(R.id.text_recording_status);
        timerTextView = view.findViewById(R.id.text_timer);
        noticeTextView = view.findViewById(R.id.text_transcribing_notice);
        bareStateNoticeTextView = view.findViewById(R.id.text_bare_state_notice);

        rewindButton = view.findViewById(R.id.button_rewind);
        playButton = view.findViewById(R.id.button_play);
        forwardButton = view.findViewById(R.id.button_forward);
        recordButton = view.findViewById(R.id.button_record);
        resetButton = view.findViewById(R.id.button_reset);

        setupInitialUI();
        setupClickListeners();

        viewModel.taskUiItems.observe(this, items -> syncPlaybackWithTranscriptionState());
        viewModel.appExecutionState.observe(this, state -> syncPlaybackWithTranscriptionState());
        viewModel.isBareState.observe(this, isBare -> updateUiControlsState());

        int dialogTitleRes = isReadOnlyPlayback()
                ? R.string.audio_player_dialog_title
                : R.string.recording_dialog_title;

        return new MaterialAlertDialogBuilder(requireContext())
                .setTitle(dialogTitleRes)
                .setView(view)
                .setCancelable(false)
                .setPositiveButton(R.string.button_transcribe, null)
                .setNegativeButton(R.string.button_cancel, (d, which) -> cleanupOnCancelOrDismiss())
                .create();
    }

    @Nullable
    private Button getPositiveButton() {
        Dialog dialog = getDialog();
        if (dialog instanceof AlertDialog alertDialog) {
            return alertDialog.getButton(AlertDialog.BUTTON_POSITIVE);
        }
        return null;
    }

    @Override
    public void onStart() {
        super.onStart();
        if (isGeminiSetupPending && getParentFragmentManager().findFragmentByTag("GeminiConfig") == null) {
            isGeminiSetupPending = false;
            engineSetupRequest.cancel();
        }
        Button positiveButton = getPositiveButton();
        if (positiveButton != null) {
            positiveButton.setOnClickListener(v -> handlePositiveButtonClick());
        }
        if (currentState != AudioState.RECORDING) {
            if (statusTextView != null) {
                statusTextView.setText(R.string.audio_dialog_paused);
            }
            if (player == null) {
                restoreExistingAudioOrResetUi();
            }
        }
        updateUiControlsState();
    }

    private void setupInitialUI() {
        currentState = AudioState.PAUSED;
        restoreExistingAudioOrResetUi();
        if (statusTextView != null) {
            statusTextView.setText(R.string.audio_dialog_paused);
        }
        updateUiControlsState();
    }

    private void setupClickListeners() {
        playButton.setOnClickListener(v -> {
            if (currentState == AudioState.PLAYING || currentState == AudioState.RECORDING) {
                onPauseAction();
            } else {
                onPlayAction();
            }
        });
        rewindButton.setOnClickListener(v -> onRewindBackAction());
        forwardButton.setOnClickListener(v -> onRewindForwardAction());
        recordButton.setOnClickListener(v -> onRecordAction());
        resetButton.setOnClickListener(v -> onResetAction());
    }

    @Nullable
    private File resolveValidAudioFile() {
        File candidate = isReadOnlyPlayback() ? existingFile : recordedWavFile;
        return isValidAudioFile(candidate) ? candidate : null;
    }

    private boolean isCurrentFileBeingTranscribed() {
        return isFileBeingTranscribed(resolveValidAudioFile());
    }

    private boolean isFileBeingTranscribed(@Nullable File fileToCheck) {
        return fileToCheck != null && viewModel != null && viewModel.isFileBeingTranscribed(fileToCheck);
    }

    private boolean isBlockedByTranscription(@Nullable File fileToCheck) {
        return isFileBeingTranscribed(fileToCheck)
                || (!isReadOnlyPlayback()
                        && viewModel != null
                        && viewModel.getExecutionState() == AppExecutionState.TRANSCRIBING);
    }

    private boolean isCurrentTargetBlockedByTranscription() {
        return isBlockedByTranscription(resolveValidAudioFile());
    }

    private void deleteFileIfNotTranscribingAsync(@Nullable File file) {
        if (file == null || isReadOnlyPlayback() || isFileBeingTranscribed(file)) {
            return;
        }
        if (viewModel != null) {
            viewModel.deleteFileAsync(file);
        } else if (file.exists() && !file.delete()) {
            Logger.w(TAG, "Failed to delete file: " + file.getName());
        }
    }

    private boolean isGeminiConfigured() {
        if (getActivity() instanceof AppCompatActivity activity) {
            SettingsViewModel settingsViewModel = new ViewModelProvider(activity).get(SettingsViewModel.class);
            return !settingsViewModel.getGeminiApiKey().trim().isEmpty();
        }
        return false;
    }

    private void beginEngineSetup(boolean geminiDialogFlow) {
        isGeminiSetupPending = geminiDialogFlow;
        engineSetupRequest.begin();
        updateUiControlsState();
    }

    private void cancelEngineSetup() {
        isGeminiSetupPending = false;
        engineSetupRequest.cancel();
        if (isAdded()) {
            updateUiControlsState();
        }
    }

    private void registerGeminiConfigResultListener() {
        FragmentManager fragmentManager = getParentFragmentManager();
        fragmentManager.setFragmentResultListener(REQUEST_KEY_GEMINI_CONFIG, this, (key, result) -> {
            fragmentManager.clearFragmentResultListener(REQUEST_KEY_GEMINI_CONFIG);
            isGeminiSetupPending = false;
            if (result.getBoolean(GeminiConfigDialogFragment.RESULT_SETUP_CONFIGURED) && isGeminiConfigured()) {
                completePendingEngineSetup(true, Boolean.TRUE, null);
            } else {
                cancelEngineSetup();
            }
        });
    }

    private void handlePositiveButtonClick() {
        if (engineSetupRequest.isPending()) {
            return;
        }
        AppExecutionState executionState = viewModel != null ? viewModel.getExecutionState() : null;
        boolean canEnqueue = isReadOnlyPlayback()
                ? (executionState == AppExecutionState.IDLE
                        || executionState == AppExecutionState.TRANSCRIBING)
                : (executionState == AppExecutionState.IDLE);
        if (currentState != AudioState.PAUSED || viewModel == null || !canEnqueue) {
            updateUiControlsState();
            return;
        }
        File targetFile = resolveValidAudioFile();
        if (targetFile == null) {
            handleMissingAudioFile();
            return;
        }
        if (isBlockedByTranscription(targetFile)) {
            updateUiControlsState();
            return;
        }

        boolean requiresGemini = requiresGeminiEngine(targetFile);
        if (requiresGemini && !isGeminiConfigured()) {
            if (getActivity() == null) {
                viewModel.showUserMessage(getString(R.string.image_text_requires_gemini));
                return;
            }
            beginEngineSetup(true);
            FragmentManager fragmentManager = getParentFragmentManager();
            fragmentManager.clearFragmentResult(REQUEST_KEY_GEMINI_CONFIG);
            registerGeminiConfigResultListener();
            GeminiConfigDialogFragment.newInstance(REQUEST_KEY_GEMINI_CONFIG, false).show(fragmentManager, "GeminiConfig");
            return;
        }

        if (requiresGemini) {
            executeTranscription(targetFile, Boolean.TRUE, null);
            return;
        }

        if (viewModel.isBareState()) {
            if (!(getActivity() instanceof AppCompatActivity activity)) {
                viewModel.showUserMessage(getString(R.string.model_not_loaded_message));
                return;
            }
            beginEngineSetup(false);
            SettingsViewModel settingsViewModel = new ViewModelProvider(activity).get(SettingsViewModel.class);
            ModelPickerAndDownloader.show(activity, viewModel, settingsViewModel, null, false, new ModelPickerAndDownloader.OnModelLoadingListener() {
                @Override
                public void onLoadingStarted() {}

                @Override
                public void onLoadingFinished() {}

                @Override
                public void onModelReady(@NonNull String selectedModelName) {
                    if (!isAdded() || viewModel == null) {
                        cancelEngineSetup();
                        return;
                    }
                    boolean localEngineReady = ModelRepository.verifyModel(activity.getApplicationContext(), selectedModelName)
                            || (LocalWhisper.INSTANCE.isInitialized()
                                && LocalWhisper.INSTANCE.getCurrentModelName() != null
                                && LocalWhisper.INSTANCE.getCurrentModelName().endsWith(selectedModelName));
                    if (localEngineReady) {
                        completePendingEngineSetup(true, Boolean.FALSE, selectedModelName);
                    } else {
                        cancelEngineSetup();
                        viewModel.showUserMessage(getString(R.string.model_not_loaded_message));
                    }
                }

                @Override
                public void onError(String message) {
                    cancelEngineSetup();
                    if (isAdded() && viewModel != null) {
                        viewModel.showUserMessage(message);
                    }
                }

                @Override
                public void onSetupCancelled() {
                    cancelEngineSetup();
                }

                @Override
                public void onGeminiConfigured() {
                    if (!isAdded() || viewModel == null) {
                        cancelEngineSetup();
                        return;
                    }
                    boolean configured = !settingsViewModel.getGeminiApiKey().trim().isEmpty();
                    if (configured) {
                        completePendingEngineSetup(true, Boolean.TRUE, settingsViewModel.getGeminiModelName());
                    } else {
                        cancelEngineSetup();
                    }
                }
            });
            return;
        }

        executeTranscription(targetFile);
    }

    private void completePendingEngineSetup(
            boolean engineReady,
            @Nullable Boolean overrideUseGemini,
            @Nullable String overrideModelName
    ) {
        isGeminiSetupPending = false;
        if (!engineSetupRequest.complete(engineReady)) {
            return;
        }
        if (!isAdded()
                || viewModel == null
                || currentState != AudioState.PAUSED) {
            if (isAdded()) {
                updateUiControlsState();
            }
            return;
        }
        AppExecutionState executionState = viewModel.getExecutionState();
        boolean canEnqueue = isReadOnlyPlayback()
                ? (executionState == AppExecutionState.IDLE
                        || executionState == AppExecutionState.TRANSCRIBING)
                : (executionState == AppExecutionState.IDLE);
        if (!canEnqueue) {
            updateUiControlsState();
            return;
        }
        File targetFile = resolveValidAudioFile();
        if (targetFile == null) {
            handleMissingAudioFile();
            return;
        }
        if (isBlockedByTranscription(targetFile)) {
            updateUiControlsState();
            return;
        }
        executeTranscription(targetFile, overrideUseGemini, overrideModelName);
    }

    private void executeTranscription(@NonNull File targetFile) {
        executeTranscription(targetFile, null, null);
    }

    private void executeTranscription(
            @NonNull File targetFile,
            @Nullable Boolean overrideUseGemini,
            @Nullable String overrideModelName
    ) {
        final File tempFileToCleanup;
        if (!isReadOnlyPlayback() && targetFile.equals(recordedWavFile)) {
            tempFileToCleanup = recordedWavFile;
            recordedWavFile = null;
            savedPlaybackPosMs = 0;
        } else {
            tempFileToCleanup = null;
        }

        releaseMediaPlayer();
        if (viewModel != null) {
            viewModel.handleSharedUri(
                    Uri.fromFile(targetFile),
                    targetFile.getName(),
                    true,
                    tempFileToCleanup,
                    overrideUseGemini,
                    overrideModelName
            );
        }
        dismissAllowingStateLoss();
    }

    private void handleMissingAudioFile() {
        savedPlaybackPosMs = 0;
        releaseMediaPlayer();
        if (fileNameTextView != null) {
            if (existingFile != null) {
                fileNameTextView.setText(existingFile.getName());
            } else {
                fileNameTextView.setText(R.string.action_record_audio);
            }
        }
        updateTimerText(0);
        updateUiControlsState();
        if (viewModel != null && isAdded()) {
            viewModel.showUserMessage(getString(R.string.error_failed_to_read_audio));
        }
    }

    private void updateUiControlsState() {
        boolean readOnly = isReadOnlyPlayback();
        File validAudioFile = resolveValidAudioFile();
        boolean hasAudioFile = validAudioFile != null;
        boolean isAudioFile = hasAudioFile && FileUtils.isAudioVideoFile(validAudioFile.getName());
        boolean isImageFile = hasAudioFile && FileUtils.isImageFile(validAudioFile.getName());
        boolean requiresGemini = hasAudioFile && requiresGeminiEngine(validAudioFile);

        long currentPosMs = 0;
        long durationMs = 0;
        if (player != null && isAudioFile) {
            try {
                currentPosMs = getEffectivePlaybackPositionMs();
                durationMs = player.getDuration();
            } catch (Exception ignored) {
                // MediaPlayer may be in an invalid state during teardown/reconfiguration.
            }
        } else if (isAudioFile) {
            currentPosMs = Math.max(0, savedPlaybackPosMs);
            if (!readOnly) {
                durationMs = PcmWavRecorder.getWavDurationMs(validAudioFile);
            }
        }

        AppExecutionState executionState = viewModel != null ? viewModel.getExecutionState() : null;
        boolean fileBeingTranscribed = isFileBeingTranscribed(validAudioFile);
        boolean geminiConfigured = requiresGemini && isGeminiConfigured();
        boolean isMissingRequiredGemini = requiresGemini && !geminiConfigured;
        boolean isBareState = resolveBareState(
                requiresGemini,
                geminiConfigured,
                viewModel != null && viewModel.isBareState()
        );

        AudioRecordControlStateEvaluator.EvaluationContext evalContext = AudioRecordControlStateEvaluator.EvaluationContext.builder()
                .setState(currentState)
                .setReadOnlyPlayback(readOnly)
                .setHasTargetFile(hasAudioFile)
                .setCurrentPosMs(currentPosMs)
                .setDurationMs(durationMs)
                .setFileBeingTranscribed(fileBeingTranscribed)
                .setExecutionState(executionState)
                .setBareState(isBareState)
                .setAudioFile(isAudioFile)
                .setImageFile(isImageFile)
                .build();

        AudioRecordControlStateEvaluator.ControlState controlState = AudioRecordControlStateEvaluator.evaluate(evalContext);

        if (timerTextView != null) {
            timerTextView.setVisibility(controlState.isTimerVisible ? View.VISIBLE : View.GONE);
        }

        if (recordButton != null) {
            recordButton.setVisibility(controlState.isRecordVisible ? View.VISIBLE : View.GONE);
            recordButton.setEnabled(controlState.isRecordEnabled);
            recordButton.setAlpha(controlState.isRecordEnabled ? 1.0f : 0.4f);
        }

        if (resetButton != null) {
            resetButton.setVisibility(controlState.isResetVisible ? View.VISIBLE : View.GONE);
            resetButton.setEnabled(controlState.isResetEnabled);
            resetButton.setAlpha(controlState.isResetEnabled ? 1.0f : 0.4f);
        }

        if (playButton != null) {
            playButton.setEnabled(controlState.isPlayEnabled);
            playButton.setAlpha(controlState.isPlayEnabled ? 1.0f : 0.4f);
            if (controlState.isPlayIconPause) {
                playButton.setIconResource(android.R.drawable.ic_media_pause);
                playButton.setContentDescription(playButton.getContext().getString(R.string.button_pause));
            } else {
                playButton.setIconResource(android.R.drawable.ic_media_play);
                playButton.setContentDescription(playButton.getContext().getString(R.string.button_play));
            }
        }

        if (rewindButton != null) {
            rewindButton.setEnabled(controlState.isRewindBackEnabled);
            rewindButton.setAlpha(controlState.isRewindBackEnabled ? 1.0f : 0.4f);
        }

        if (forwardButton != null) {
            forwardButton.setEnabled(controlState.isRewindForwardEnabled);
            forwardButton.setAlpha(controlState.isRewindForwardEnabled ? 1.0f : 0.4f);
        }

        Button positiveButton = getPositiveButton();
        if (positiveButton != null) {
            positiveButton.setEnabled(controlState.isTranscribeEnabled && !engineSetupRequest.isPending());
            positiveButton.setText(controlState.positiveButtonTextRes);
        }

        if (noticeTextView != null) {
            noticeTextView.setVisibility(controlState.isTranscribingNoticeVisible ? View.VISIBLE : View.GONE);
        }

        if (bareStateNoticeTextView != null) {
            boolean showNotice = (controlState.isBareStateNoticeVisible || isMissingRequiredGemini)
                    && !controlState.isTranscribingNoticeVisible;
            bareStateNoticeTextView.setVisibility(showNotice ? View.VISIBLE : View.GONE);
            if (isMissingRequiredGemini) {
                bareStateNoticeTextView.setText(R.string.image_text_requires_gemini);
            } else {
                bareStateNoticeTextView.setText(R.string.audio_dialog_bare_state_notice);
            }
        }
    }

    private void restoreExistingAudioOrResetUi() {
        File targetFile = resolveValidAudioFile();
        if (targetFile != null) {
            if (fileNameTextView != null) {
                fileNameTextView.setText(targetFile.getName());
            }
            if (FileUtils.isAudioVideoFile(targetFile.getName())) {
                prepareMediaPlayer(targetFile);
            } else {
                releaseMediaPlayer();
                updateTimerText(0);
            }
            if (player == null) {
                updateTimerText(0);
            }
        } else {
            savedPlaybackPosMs = 0;
            releaseMediaPlayer();
            if (fileNameTextView != null) {
                if (existingFile != null) {
                    fileNameTextView.setText(existingFile.getName());
                } else {
                    fileNameTextView.setText(R.string.action_record_audio);
                }
            }
            updateTimerText(0);
        }
    }

    private void syncPlaybackWithTranscriptionState() {
        boolean blockedByRecording = viewModel != null
                && viewModel.getExecutionState() == AppExecutionState.RECORDING;
        if ((isCurrentTargetBlockedByTranscription() || blockedByRecording) && currentState == AudioState.PLAYING) {
            onPauseAction();
        } else {
            updateUiControlsState();
        }
    }

    private int getEffectivePlaybackPositionMs() {
        int livePosMs = 0;
        if (player != null && shouldSampleLivePlayerPosition(currentState, isSeekPending)) {
            try {
                livePosMs = player.getCurrentPosition();
            } catch (Exception ignored) {
                return Math.max(0, savedPlaybackPosMs);
            }
        }
        return resolveEffectivePlaybackPositionMs(
                currentState,
                isSeekPending,
                player != null,
                livePosMs,
                savedPlaybackPosMs
        );
    }

    private void captureCurrentPlaybackPosition() {
        if (player != null && shouldSampleLivePlayerPosition(currentState, isSeekPending)) {
            try {
                savedPlaybackPosMs = Math.max(0, player.getCurrentPosition());
            } catch (Exception ignored) {
                // MediaPlayer may be in an invalid state while querying playback position.
            }
        }
    }

    private void onPauseAction() {
        onPauseAction(true);
    }

    private void onPauseAction(boolean updateStatusText) {
        if (currentState == AudioState.PLAYING && player != null) {
            try {
                if (player.isPlaying()) {
                    player.pause();
                }
            } catch (Exception ignored) {
                // Ignore invalid MediaPlayer state when pausing.
            }
            captureCurrentPlaybackPosition();
            currentState = AudioState.PAUSED;
            timerHandler.removeCallbacks(timerRunnable);
        } else if (currentState == AudioState.RECORDING) {
            stopRecording(true);
        } else {
            currentState = AudioState.PAUSED;
            timerHandler.removeCallbacks(timerRunnable);
        }

        if (updateStatusText && statusTextView != null) {
            statusTextView.setText(R.string.audio_dialog_paused);
        }
        updateUiControlsState();
    }

    private void onPlayAction() {
        if (currentState == AudioState.RECORDING) {
            onPauseAction();
            return;
        }
        if (currentState != AudioState.PAUSED) {
            onPauseAction();
        }
        if (viewModel != null && viewModel.getExecutionState() == AppExecutionState.RECORDING) {
            updateUiControlsState();
            return;
        }

        File targetFile = resolveValidAudioFile();
        if (targetFile == null) {
            handleMissingAudioFile();
            return;
        }
        if (!FileUtils.isAudioVideoFile(targetFile.getName()) || isBlockedByTranscription(targetFile)) {
            updateUiControlsState();
            return;
        }

        if (player == null) {
            prepareMediaPlayer(targetFile);
        }

        if (player == null) {
            updateUiControlsState();
            if (viewModel != null && isAdded()) {
                viewModel.showUserMessage(getString(R.string.error_failed_to_read_audio));
            }
            return;
        }

        try {
            int duration = player.getDuration();
            if (shouldRewindBeforePlay(getEffectivePlaybackPositionMs(), duration)) {
                savedPlaybackPosMs = 0;
                isSeekPending = true;
                player.seekTo(0);
                updateTimerTextWithDuration(0, duration);
            }
            player.start();
            currentState = AudioState.PLAYING;
            if (statusTextView != null) {
                statusTextView.setText(R.string.audio_dialog_playing);
            }
            updateUiControlsState();
            timerHandler.removeCallbacks(timerRunnable);
            timerHandler.post(timerRunnable);
        } catch (Exception e) {
            handlePlaybackError("Failed to start MediaPlayer playback", e);
        }
    }

    private void onRecordAction() {
        if (isReadOnlyPlayback() || !isAdded() || getContext() == null) {
            return;
        }
        if (currentState == AudioState.RECORDING) {
            onPauseAction();
            return;
        }
        if (viewModel == null
                || viewModel.getExecutionState() != AppExecutionState.IDLE
                || isCurrentFileBeingTranscribed()) {
            updateUiControlsState();
            return;
        }

        if (currentState == AudioState.PLAYING) {
            onPauseAction(false);
        }

        if (ContextCompat.checkSelfPermission(requireContext(), Manifest.permission.RECORD_AUDIO)
                != PackageManager.PERMISSION_GRANTED) {
            requestPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO);
            return;
        }

        releaseMediaPlayer();

        boolean resumingExistingTake = isValidAudioFile(recordedWavFile);
        if (!resumingExistingTake) {
            if (recordedWavFile != null) {
                deleteFileIfNotTranscribingAsync(recordedWavFile);
            }
            recordedWavFile = new File(
                    requireContext().getCacheDir(),
                    "record_" + System.currentTimeMillis() + ".wav"
            );
        }

        File targetWav = recordedWavFile;
        boolean started = targetWav != null && wavRecorder.start(targetWav);
        if (!started) {
            if (!resumingExistingTake && recordedWavFile != null) {
                File failedStub = recordedWavFile;
                recordedWavFile = null;
                deleteFileIfNotTranscribingAsync(failedStub);
            }
            restoreExistingAudioOrResetUi();
            updateUiControlsState();
            if (viewModel != null && isAdded()) {
                viewModel.showUserMessage(getString(R.string.error_recording_failed));
            }
            return;
        }

        savedPlaybackPosMs = 0;
        if (fileNameTextView != null) {
            fileNameTextView.setText(targetWav.getName());
        }
        viewModel.updateExecutionState(AppExecutionState.RECORDING);
        currentState = AudioState.RECORDING;
        if (statusTextView != null) {
            statusTextView.setText(R.string.audio_dialog_recording);
        }
        updateTimerText(wavRecorder.getRecordedDurationMs());
        updateUiControlsState();
        timerHandler.removeCallbacks(timerRunnable);
        timerHandler.postDelayed(timerRunnable, 250);
    }

    private void onResetAction() {
        if (isReadOnlyPlayback() || currentState != AudioState.PAUSED) {
            return;
        }
        if (viewModel != null && viewModel.getExecutionState() != AppExecutionState.IDLE) {
            updateUiControlsState();
            return;
        }
        timerHandler.removeCallbacks(timerRunnable);
        releaseMediaPlayer();
        if (recordedWavFile != null) {
            File fileToDelete = recordedWavFile;
            recordedWavFile = null;
            deleteFileIfNotTranscribingAsync(fileToDelete);
        }
        savedPlaybackPosMs = 0;
        if (fileNameTextView != null) {
            fileNameTextView.setText(R.string.action_record_audio);
        }
        if (statusTextView != null) {
            statusTextView.setText(R.string.audio_dialog_paused);
        }
        updateTimerText(0);
        updateUiControlsState();
    }

    private void onRewindBackAction() {
        seekByDeltaMs(-5000);
    }

    private void onRewindForwardAction() {
        seekByDeltaMs(5000);
    }

    private void seekByDeltaMs(int deltaMs) {
        if (currentState == AudioState.RECORDING) {
            return;
        }
        boolean wasPlaying = currentState == AudioState.PLAYING;
        if (abortSeekIfBlocked(wasPlaying)) {
            return;
        }
        if (wasPlaying && player != null) {
            try {
                if (player.isPlaying()) {
                    player.pause();
                }
            } catch (Exception ignored) {
                // Ignore invalid MediaPlayer state when pausing before seek.
            }
        }

        if (player == null) {
            File targetFile = resolveValidAudioFile();
            if (targetFile != null) {
                prepareMediaPlayer(targetFile);
            }
        }

        if (player != null) {
            try {
                int duration = player.getDuration();
                int basePos = getEffectivePlaybackPositionMs();
                int unclamped = basePos + deltaMs;
                int newPos = duration > 0
                        ? Math.max(0, Math.min(duration, unclamped))
                        : Math.max(0, unclamped);
                isSeekPending = true;
                player.seekTo(newPos);
                savedPlaybackPosMs = newPos;
                updateTimerTextWithDuration(newPos, duration);
                if (wasPlaying) {
                    timerHandler.removeCallbacks(timerRunnable);
                    player.start();
                    currentState = AudioState.PLAYING;
                    if (statusTextView != null) {
                        statusTextView.setText(R.string.audio_dialog_playing);
                    }
                    updateUiControlsState();
                    timerHandler.post(timerRunnable);
                    return;
                }
            } catch (Exception ignored) {
                isSeekPending = false;
            }
        } else {
            savedPlaybackPosMs = 0;
            updateTimerText(0);
        }

        currentState = AudioState.PAUSED;
        if (statusTextView != null) {
            statusTextView.setText(R.string.audio_dialog_paused);
        }
        updateUiControlsState();
    }

    private boolean abortSeekIfBlocked(boolean isPlaying) {
        if (viewModel != null && viewModel.getExecutionState() == AppExecutionState.RECORDING) {
            if (isPlaying) {
                onPauseAction();
            } else {
                updateUiControlsState();
            }
            return true;
        }
        File targetFile = resolveValidAudioFile();
        if (targetFile == null) {
            if (isPlaying) {
                onPauseAction();
            }
            handleMissingAudioFile();
            return true;
        }
        if (!FileUtils.isAudioVideoFile(targetFile.getName()) || isBlockedByTranscription(targetFile)) {
            if (isPlaying) {
                onPauseAction();
            } else {
                updateUiControlsState();
            }
            return true;
        }
        return false;
    }

    private void prepareMediaPlayer(@NonNull File file) {
        releaseMediaPlayer();
        try {
            MediaPlayer mp = new MediaPlayer();
            mp.setDataSource(file.getAbsolutePath());
            mp.prepare();
            mp.setOnSeekCompleteListener(mediaPlayer -> {
                isSeekPending = false;
                updateUiControlsState();
            });
            mp.setOnCompletionListener(mediaPlayer -> {
                currentState = AudioState.PAUSED;
                savedPlaybackPosMs = 0;
                isSeekPending = false;
                if (statusTextView != null) {
                    statusTextView.setText(R.string.audio_dialog_paused);
                }
                timerHandler.removeCallbacksAndMessages(null);
                try {
                    isSeekPending = true;
                    mediaPlayer.seekTo(0);
                    updateTimerTextWithDuration(0, mediaPlayer.getDuration());
                } catch (Exception ignored) {
                    isSeekPending = false;
                }
                updateUiControlsState();
            });
            mp.setOnErrorListener((mediaPlayer, what, extra) -> {
                handlePlaybackError("MediaPlayer error during playback: what=" + what + ", extra=" + extra, null);
                return true;
            });
            player = mp;
            int duration = mp.getDuration();
            int restoredPos = clampPlaybackPosition(savedPlaybackPosMs, duration);
            savedPlaybackPosMs = restoredPos;
            if (restoredPos > 0) {
                isSeekPending = true;
                mp.seekTo(restoredPos);
            }
            updateTimerTextWithDuration(restoredPos, duration);
        } catch (Exception e) {
            Logger.e(TAG, "Failed to prepare MediaPlayer for " + file.getName(), e);
            releaseMediaPlayer();
        }
    }

    private void stopRecording(boolean preparePlayerForPreview) {
        timerHandler.removeCallbacks(timerRunnable);
        wavRecorder.stop();
        currentState = AudioState.PAUSED;
        if (viewModel != null && viewModel.getExecutionState() == AppExecutionState.RECORDING) {
            viewModel.finishRecording();
        }
        savedPlaybackPosMs = 0;
        if (!isValidAudioFile(recordedWavFile)) {
            recordedWavFile = null;
            if (fileNameTextView != null) {
                fileNameTextView.setText(R.string.action_record_audio);
            }
            updateTimerText(0);
        } else if (preparePlayerForPreview && isAdded() && getContext() != null && recordedWavFile != null) {
            prepareMediaPlayer(recordedWavFile);
            if (player == null) {
                updateTimerText(PcmWavRecorder.getWavDurationMs(recordedWavFile));
            }
        }
        if (statusTextView != null) {
            statusTextView.setText(R.string.audio_dialog_paused);
        }
        updateUiControlsState();
    }

    private void stopAllMedia() {
        timerHandler.removeCallbacksAndMessages(null);
        if (currentState == AudioState.RECORDING || wavRecorder.isRecording()) {
            stopRecording(false);
        }
        if (player != null) {
            captureCurrentPlaybackPosition();
            try {
                if (player.isPlaying()) {
                    player.stop();
                }
            } catch (Exception ignored) {
                // Ignore invalid MediaPlayer state when stopping during teardown.
            }
            releaseMediaPlayer();
        }
        currentState = AudioState.PAUSED;
        if (statusTextView != null) {
            statusTextView.setText(R.string.audio_dialog_paused);
        }
        updateUiControlsState();
    }

    private void cleanupOnCancelOrDismiss() {
        isGeminiSetupPending = false;
        engineSetupRequest.cancel();
        if (isAdded()) {
            clearGeminiConfigResult(getParentFragmentManager());
        } else if (getActivity() != null) {
            clearGeminiConfigResult(getActivity().getSupportFragmentManager());
        }
        timerHandler.removeCallbacksAndMessages(null);
        if (currentState == AudioState.RECORDING || wavRecorder.isRecording()) {
            wavRecorder.stop();
            currentState = AudioState.PAUSED;
        }
        releaseMediaPlayer();
        if (!isReadOnlyPlayback() && recordedWavFile != null) {
            File fileToDelete = recordedWavFile;
            recordedWavFile = null;
            savedPlaybackPosMs = 0;
            deleteFileIfNotTranscribingAsync(fileToDelete);
        }
        if (!isReadOnlyPlayback() && viewModel != null) {
            viewModel.finishRecording();
        }
    }

    @Override
    public void onDismiss(@NonNull DialogInterface dialog) {
        super.onDismiss(dialog);
        if (getActivity() != null && !getActivity().isChangingConfigurations()) {
            cleanupOnCancelOrDismiss();
        }
    }

    private void handlePlaybackError(@NonNull String logMessage, @Nullable Throwable error) {
        if (error != null) {
            Logger.e(TAG, logMessage, error);
        } else {
            Logger.e(TAG, logMessage);
        }
        timerHandler.removeCallbacks(timerRunnable);
        releaseMediaPlayer();
        currentState = AudioState.PAUSED;
        if (statusTextView != null) {
            statusTextView.setText(R.string.audio_dialog_paused);
        }
        updateUiControlsState();
        if (viewModel != null && isAdded()) {
            viewModel.showUserMessage(getString(R.string.error_failed_to_read_audio));
        }
    }

    private void releaseMediaPlayer() {
        isSeekPending = false;
        if (player != null) {
            try {
                player.release();
            } catch (Exception ignored) {
                // Best-effort MediaPlayer release during teardown.
            }
            player = null;
        }
    }

    private void updateTimerText(long elapsedMs) {
        long seconds = (elapsedMs / 1000) % 60;
        long minutes = elapsedMs / (1000 * 60);
        if (timerTextView != null) {
            timerTextView.setText(String.format(Locale.getDefault(), "%02d:%02d", minutes, seconds));
        }
    }

    private void updateTimerTextWithDuration(long currentMs, long durationMs) {
        long curSec = (currentMs / 1000) % 60;
        long curMin = currentMs / (1000 * 60);
        long durSec = (durationMs / 1000) % 60;
        long durMin = durationMs / (1000 * 60);

        if (timerTextView != null) {
            if (durationMs > 0) {
                timerTextView.setText(String.format(
                        Locale.getDefault(),
                        "%02d:%02d / %02d:%02d",
                        curMin,
                        curSec,
                        durMin,
                        durSec
                ));
            } else {
                timerTextView.setText(String.format(Locale.getDefault(), "%02d:%02d", curMin, curSec));
            }
        }
    }

    @Override
    public void onSaveInstanceState(@NonNull Bundle outState) {
        if (currentState == AudioState.RECORDING || wavRecorder.isRecording()) {
            stopRecording(false);
        } else if (player != null) {
            captureCurrentPlaybackPosition();
        }
        super.onSaveInstanceState(outState);
        if (!isReadOnlyPlayback() && recordedWavFile != null) {
            outState.putString(KEY_RECORDED_WAV_PATH, recordedWavFile.getAbsolutePath());
        }
        outState.putInt(KEY_SAVED_PLAYBACK_POS_MS, savedPlaybackPosMs);
        outState.putBoolean(KEY_GEMINI_SETUP_PENDING, isGeminiSetupPending && engineSetupRequest.isPending());
    }

    @Override
    public void onStop() {
        super.onStop();
        stopAllMedia();
    }

    @Override
    public void onDestroy() {
        super.onDestroy();
        if (getActivity() == null || !getActivity().isChangingConfigurations()) {
            cleanupOnCancelOrDismiss();
        } else {
            stopAllMedia();
        }
    }
}
