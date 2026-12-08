package il.co.bensavit.beep.ui.dialogs;

import android.Manifest;
import android.app.Dialog;
import android.content.Context;
import android.content.DialogInterface;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.media.MediaPlayer;
import android.media.MediaRecorder;
import android.net.Uri;
import android.os.Build;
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
import androidx.fragment.app.DialogFragment;
import androidx.lifecycle.ViewModelProvider;

import com.google.android.material.button.MaterialButton;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;

import java.io.File;
import java.util.Locale;

import il.co.bensavit.beep.R;
import il.co.bensavit.beep.utils.Logger;
import il.co.bensavit.beep.data.AppExecutionState;
import il.co.bensavit.beep.MainViewModel;

/**
 * Dialog fragment for recording and playing audio with a 4-control state machine.
 */
public class AudioRecordDialogFragment extends DialogFragment {

    private static final String TAG = "AudioRecordDialog";
    private static final String ARG_FILE_PATH = "arg_file_path";
    private static final String KEY_NEWLY_RECORDED_PATH = "key_newly_recorded_path";
    private static final String KEY_IS_NEWLY_RECORDED = "key_is_newly_recorded";
    private static final String KEY_RECORD_START_OFFSET_MS = "key_record_start_offset_ms";
    private static final String KEY_PENDING_TRANSCRIBE = "key_pending_transcribe";

    private MediaRecorder recorder;
    private MediaPlayer player;
    private File activeFile;
    private File newlyRecordedFile;
    private File tempRecordedSegment;
    private boolean isNewlyRecorded = false;
    private long recordStartOffsetMs = 0;
    private boolean pendingTranscribe = false;

    private boolean isStitching() {
        return viewModel != null && viewModel.getExecutionState() == AppExecutionState.STITCHING;
    }

    private TextView fileNameTextView;
    private TextView statusTextView;
    private TextView timerTextView;
    private TextView noticeTextView;

    private MaterialButton rewindButton;
    private MaterialButton playButton;
    private MaterialButton forwardButton;
    private MaterialButton recordButton;

    private MainViewModel viewModel;

    public enum AudioState {
        PAUSED,
        PLAYING,
        RECORDING,
        SEEKING_BACK,
        SEEKING_FORWARD
    }

    private AudioState currentState = AudioState.PAUSED;

    private final Handler timerHandler = new Handler(Looper.getMainLooper());
    private long startTimeMs = 0;

    private final Runnable timerRunnable = new Runnable() {
        @Override
        public void run() {
            if (currentState == AudioState.RECORDING) {
                long elapsedMs = System.currentTimeMillis() - startTimeMs;
                long totalRecordingTimeMs = recordStartOffsetMs + elapsedMs;
                updateTimerText(totalRecordingTimeMs);
                timerHandler.postDelayed(this, 300);
            } else if (currentState == AudioState.PLAYING && player != null) {
                try {
                    if (player.isPlaying()) {
                        long currentPos = player.getCurrentPosition();
                        long duration = player.getDuration();
                        updateTimerTextWithDuration(currentPos, duration);
                        updateUiControlsState();
                        timerHandler.postDelayed(this, 300);
                    }
                } catch (Exception ignored) {
                }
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
                    } else {
                        if (isAdded() && getContext() != null) {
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
                                        }
                                    })
                                    .setNegativeButton(R.string.button_cancel, null)
                                    .show();
                        }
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

        if (savedInstanceState != null) {
            String newlyRecordedPath = savedInstanceState.getString(KEY_NEWLY_RECORDED_PATH);
            if (newlyRecordedPath != null) {
                newlyRecordedFile = new File(newlyRecordedPath);
            }
            isNewlyRecorded = savedInstanceState.getBoolean(KEY_IS_NEWLY_RECORDED, false);
            recordStartOffsetMs = savedInstanceState.getLong(KEY_RECORD_START_OFFSET_MS, 0);
            pendingTranscribe = savedInstanceState.getBoolean(KEY_PENDING_TRANSCRIBE, false);
        }

        if (getArguments() != null) {
            String path = getArguments().getString(ARG_FILE_PATH);
            if (path != null) {
                activeFile = new File(path);
            }
        }

        View view = getLayoutInflater().inflate(R.layout.dialog_audio_record, null);
        fileNameTextView = view.findViewById(R.id.text_filename);
        statusTextView = view.findViewById(R.id.text_recording_status);
        timerTextView = view.findViewById(R.id.text_timer);
        noticeTextView = view.findViewById(R.id.text_transcribing_notice);

        rewindButton = view.findViewById(R.id.button_rewind);
        playButton = view.findViewById(R.id.button_play);
        forwardButton = view.findViewById(R.id.button_forward);
        recordButton = view.findViewById(R.id.button_record);

        setupInitialUI();
        setupClickListeners();

        viewModel.getTasksLiveData().observe(this, tasks -> updateRecordButtonState());
        viewModel.appExecutionState.observe(this, state -> updateRecordButtonState());

        viewModel.stitchResultLiveData.observe(this, result -> {
            if (result == null) return;
            if (!isStitching()) {
                if (result.stitchedFile != null && result.stitchedFile.exists()) {
                    if (!result.stitchedFile.delete()) {
                        Logger.w(TAG, "Failed to delete orphan stitched file after cancellation");
                    }
                }
                if (result.segmentFile != null && result.segmentFile.exists()) {
                    if (!result.segmentFile.delete()) {
                        Logger.w(TAG, "Failed to delete orphan segment file after cancellation");
                    }
                }
                if (isNewlyRecorded && newlyRecordedFile != null && newlyRecordedFile.exists()) {
                    if (!newlyRecordedFile.delete()) {
                        Logger.w(TAG, "Failed to delete orphan newlyRecordedFile after cancellation");
                    }
                    newlyRecordedFile = null;
                }
                if (viewModel != null) {
                    viewModel.clearStitchResult();
                    if (viewModel.getExecutionState() == AppExecutionState.STITCHING) {
                        viewModel.updateExecutionState(AppExecutionState.IDLE);
                    }
                }
                return;
            }

            try {
                if (result.success && result.stitchedFile != null) {
                    if (newlyRecordedFile != null && newlyRecordedFile.exists() && !newlyRecordedFile.equals(result.stitchedFile)) {
                        if (!newlyRecordedFile.delete()) {
                            Logger.w(TAG, "Failed to delete previous newlyRecordedFile");
                        }
                    }
                    newlyRecordedFile = result.stitchedFile;
                    isNewlyRecorded = true;
                    if (fileNameTextView != null) {
                        fileNameTextView.setText(newlyRecordedFile.getName());
                    }
                    if (isAdded() && getContext() != null) {
                        prepareMediaPlayer(newlyRecordedFile);
                    }
                    if (result.segmentFile != null && result.segmentFile.exists()) {
                        if (!result.segmentFile.delete()) {
                            Logger.w(TAG, "Failed to delete tempRecordedSegment after stitching");
                        }
                    }
                } else if (result.segmentFile != null && result.segmentFile.exists()) {
                    newlyRecordedFile = result.segmentFile;
                    isNewlyRecorded = true;
                    if (fileNameTextView != null) {
                        fileNameTextView.setText(newlyRecordedFile.getName());
                    }
                    if (isAdded() && getContext() != null) {
                        prepareMediaPlayer(newlyRecordedFile);
                        if (viewModel != null) {
                            viewModel.showUserMessage(getString(R.string.error_recording_failed));
                        }
                    }
                }
            } finally {
                currentState = AudioState.PAUSED;
                if (viewModel != null && viewModel.getExecutionState() == AppExecutionState.STITCHING) {
                    viewModel.updateExecutionState(AppExecutionState.IDLE);
                }
                if (isAdded()) {
                    if (statusTextView != null) {
                        statusTextView.setText(R.string.audio_dialog_paused);
                    }
                    setControlsEnabled(true);
                    updatePlayPauseButtonState();
                    updateRecordButtonState();
                }
                if (viewModel != null) {
                    viewModel.clearStitchResult();
                }
                if (pendingTranscribe && isAdded()) {
                    pendingTranscribe = false;
                    performTranscribe();
                    dismissAllowingStateLoss();
                }
            }
        });

        return new MaterialAlertDialogBuilder(requireContext())
                .setTitle(R.string.recording_dialog_title)
                .setView(view)
                .setCancelable(false)
                .setPositiveButton(R.string.button_stop_and_transcribe, null)
                .setNegativeButton(R.string.button_cancel, (d, which) -> {
                    pendingTranscribe = false;
                    boolean wasStitching = isStitching();
                    if (currentState == AudioState.RECORDING) {
                        abortRecording();
                    } else if (wasStitching) {
                        stopAllMedia();
                        if (isNewlyRecorded && newlyRecordedFile != null && newlyRecordedFile.exists()) {
                            final File fileToDelete = newlyRecordedFile;
                            newlyRecordedFile = null;
                            if (viewModel != null) {
                                viewModel.deleteFileAsync(fileToDelete);
                            }
                        }
                        if (viewModel != null && viewModel.getExecutionState() == AppExecutionState.STITCHING) {
                            viewModel.updateExecutionState(AppExecutionState.IDLE);
                        }
                    } else {
                        stopAllMedia();
                    }
                    if (!wasStitching && isNewlyRecorded && newlyRecordedFile != null && newlyRecordedFile.exists()) {
                        if (!newlyRecordedFile.delete()) {
                            Logger.w(TAG, "Failed to delete temp recording file on cancel");
                        }
                    }
                    if (!wasStitching && tempRecordedSegment != null && tempRecordedSegment.exists()) {
                        if (!tempRecordedSegment.delete()) {
                            Logger.w(TAG, "Failed to delete temp segment file on cancel");
                        }
                        tempRecordedSegment = null;
                    }
                })
                .create();
    }

    @Override
    public void onStart() {
        super.onStart();
        Dialog dialog = getDialog();
        if (dialog instanceof AlertDialog) {
            Button positiveButton = ((AlertDialog) dialog).getButton(AlertDialog.BUTTON_POSITIVE);
            if (positiveButton != null) {
                positiveButton.setOnClickListener(v -> handlePositiveButtonClick());
            }
        }
    }

    private void handlePositiveButtonClick() {
        stopAllMedia();
        if (isStitching()) {
            pendingTranscribe = true;
            return;
        }
        performTranscribe();
        dismiss();
    }

    private void performTranscribe() {
        File targetFile = newlyRecordedFile != null && newlyRecordedFile.exists() && newlyRecordedFile.length() > 0
                ? newlyRecordedFile
                : (tempRecordedSegment != null && tempRecordedSegment.exists() && tempRecordedSegment.length() > 0 ? tempRecordedSegment : activeFile);

        if (targetFile != null && targetFile.exists() && targetFile.length() > 0) {
            if (viewModel != null) {
                viewModel.handleSharedUri(Uri.fromFile(targetFile), targetFile.getName());
            }
        }
    }

    private void setupInitialUI() {
        File fileToDisplay = newlyRecordedFile != null && newlyRecordedFile.exists() ? newlyRecordedFile : activeFile;
        if (fileToDisplay != null && fileToDisplay.exists()) {
            fileNameTextView.setText(fileToDisplay.getName());
            statusTextView.setText(R.string.audio_dialog_paused);
            prepareMediaPlayer(fileToDisplay);
        } else {
            fileNameTextView.setText(R.string.action_record_audio);
            statusTextView.setText(R.string.audio_dialog_paused);
            updateTimerText(0);
        }
        if (isStitching()) {
            setControlsEnabled(false);
            if (statusTextView != null) {
                statusTextView.setText(R.string.converting_shared_file);
            }
        } else {
            currentState = AudioState.PAUSED;
            updatePlayPauseButtonState();
            updateRecordButtonState();
        }
    }

    private boolean isCurrentFileBeingTranscribed() {
        File fileToCheck = newlyRecordedFile != null ? newlyRecordedFile : activeFile;
        return fileToCheck != null && viewModel != null && viewModel.isFileBeingTranscribed(fileToCheck);
    }

    private void updateUiControlsState() {
        File targetFile = newlyRecordedFile != null && newlyRecordedFile.exists() ? newlyRecordedFile : activeFile;
        boolean hasAudioFile = targetFile != null && targetFile.exists() && targetFile.length() > 0;

        long currentPosMs = 0;
        long durationMs = 0;
        if (player != null && hasAudioFile) {
            try {
                currentPosMs = player.getCurrentPosition();
                durationMs = player.getDuration();
            } catch (Exception ignored) {
            }
        }

        boolean isTranscribing = isCurrentFileBeingTranscribed();
        if (viewModel != null && viewModel.getExecutionState() == AppExecutionState.TRANSCRIBING) {
            isTranscribing = true;
        }

        AudioRecordControlStateEvaluator.ControlState controlState = AudioRecordControlStateEvaluator.evaluate(
                currentState,
                hasAudioFile,
                currentPosMs,
                durationMs,
                isTranscribing,
                isStitching()
        );

        if (recordButton != null) {
            recordButton.setEnabled(controlState.isRecordEnabled);
            recordButton.setAlpha(controlState.isRecordEnabled ? 1.0f : 0.4f);
        }

        if (playButton != null) {
            playButton.setEnabled(controlState.isPlayEnabled);
            playButton.setAlpha(controlState.isPlayEnabled ? 1.0f : 0.4f);
            if (controlState.isPlayIconPause) {
                playButton.setIconResource(android.R.drawable.ic_media_pause);
                playButton.setContentDescription(getString(R.string.button_pause));
            } else {
                playButton.setIconResource(android.R.drawable.ic_media_play);
                playButton.setContentDescription(getString(R.string.button_play));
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

        if (noticeTextView != null) {
            noticeTextView.setVisibility(isTranscribing ? View.VISIBLE : View.GONE);
        }
    }

    private void updateRecordButtonState() {
        updateUiControlsState();
    }

    private void setControlsEnabled(boolean enabled) {
        if (!enabled) {
            if (playButton != null) {
                playButton.setEnabled(false);
                playButton.setAlpha(0.4f);
            }
            if (rewindButton != null) {
                rewindButton.setEnabled(false);
                rewindButton.setAlpha(0.4f);
            }
            if (forwardButton != null) {
                forwardButton.setEnabled(false);
                forwardButton.setAlpha(0.4f);
            }
            if (recordButton != null) {
                recordButton.setEnabled(false);
                recordButton.setAlpha(0.4f);
            }
        } else {
            updateUiControlsState();
        }
    }

    private void updatePlayPauseButtonState() {
        updateUiControlsState();
    }

    public void transitionTo(@NonNull AudioState targetState) {
        if (isStitching()) return;

        switch (targetState) {
            case PAUSED:
                onPauseAction();
                break;
            case PLAYING:
                onPlayAction();
                break;
            case RECORDING:
                onRecordAction();
                break;
            case SEEKING_BACK:
                onRewindBackAction();
                break;
            case SEEKING_FORWARD:
                onRewindForwardAction();
                break;
        }
    }

    private void setupClickListeners() {
        playButton.setOnClickListener(v -> {
            if (currentState == AudioState.PLAYING || currentState == AudioState.RECORDING) {
                transitionTo(AudioState.PAUSED);
            } else {
                transitionTo(AudioState.PLAYING);
            }
        });
        recordButton.setOnClickListener(v -> transitionTo(AudioState.RECORDING));
        rewindButton.setOnClickListener(v -> transitionTo(AudioState.SEEKING_BACK));
        if (forwardButton != null) {
            forwardButton.setOnClickListener(v -> transitionTo(AudioState.SEEKING_FORWARD));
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
            }
        } else if (currentState == AudioState.RECORDING) {
            stopRecording();
            if (isStitching()) {
                currentState = AudioState.PAUSED;
                timerHandler.removeCallbacks(timerRunnable);
                updatePlayPauseButtonState();
                return;
            }
            File targetFile = newlyRecordedFile != null ? newlyRecordedFile : activeFile;
            if (targetFile != null && targetFile.exists()) {
                prepareMediaPlayer(targetFile);
            }
        }

        currentState = AudioState.PAUSED;
        if (updateStatusText && statusTextView != null) {
            statusTextView.setText(R.string.audio_dialog_paused);
        }
        updatePlayPauseButtonState();
        timerHandler.removeCallbacks(timerRunnable);
    }

    private void onPlayAction() {
        if (currentState != AudioState.PAUSED) {
            onPauseAction();
        }

        File targetFile = newlyRecordedFile != null ? newlyRecordedFile : activeFile;
        if (targetFile == null || !targetFile.exists()) {
            if (viewModel != null) {
                viewModel.showUserMessage(getString(R.string.error_recording_failed));
            }
            return;
        }

        if (player == null) {
            prepareMediaPlayer(targetFile);
        }

        if (player != null) {
            try {
                player.start();
                currentState = AudioState.PLAYING;
                if (statusTextView != null) {
                    statusTextView.setText(R.string.audio_dialog_playing);
                }
                updatePlayPauseButtonState();
                timerHandler.post(timerRunnable);
            } catch (Exception e) {
                Logger.e(TAG, "Failed to start MediaPlayer playback", e);
            }
        }
    }

    private void onRecordAction() {
        if (!isAdded() || getContext() == null) {
            return;
        }

        if (isCurrentFileBeingTranscribed() || (viewModel != null && viewModel.getExecutionState() != AppExecutionState.IDLE && viewModel.getExecutionState() != AppExecutionState.RECORDING)) {
            return;
        }

        if (currentState == AudioState.RECORDING) {
            onPauseAction();
            return;
        }

        if (currentState == AudioState.PLAYING && player != null) {
            try {
                if (player.isPlaying()) {
                    player.pause();
                }
            } catch (Exception ignored) {
            }
        }

        if (player != null) {
            recordStartOffsetMs = player.getCurrentPosition();
            if (recordStartOffsetMs < 100) {
                recordStartOffsetMs = 0;
            }
        } else {
            recordStartOffsetMs = 0;
        }

        if (ContextCompat.checkSelfPermission(requireContext(), Manifest.permission.RECORD_AUDIO)
                != PackageManager.PERMISSION_GRANTED) {
            requestPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO);
            return;
        }

        stopAllMedia();
        boolean started = startRecording();
        if (!started) {
            if (viewModel != null && isAdded()) {
                viewModel.showUserMessage(getString(R.string.error_recording_failed));
            }
        }
    }

    private void onRewindBackAction() {
        if (isStitching()) return;

        boolean wasPlaying = currentState == AudioState.PLAYING;
        if (currentState == AudioState.RECORDING) {
            onPauseAction();
            return;
        } else if (currentState == AudioState.PLAYING && player != null) {
            try {
                if (player.isPlaying()) {
                    player.pause();
                }
            } catch (Exception ignored) {
            }
        }

        if (player != null) {
            try {
                int newPos = Math.max(0, player.getCurrentPosition() - 5000);
                player.seekTo(newPos);
                updateTimerTextWithDuration(newPos, player.getDuration());
                if (wasPlaying) {
                    timerHandler.removeCallbacks(timerRunnable);
                    player.start();
                    currentState = AudioState.PLAYING;
                    if (statusTextView != null) {
                        statusTextView.setText(R.string.audio_dialog_playing);
                    }
                    updatePlayPauseButtonState();
                    timerHandler.post(timerRunnable);
                    return;
                }
            } catch (Exception ignored) {
            }
        } else {
            updateTimerText(0);
        }
        currentState = AudioState.PAUSED;
        if (statusTextView != null) {
            statusTextView.setText(R.string.audio_dialog_paused);
        }
        updatePlayPauseButtonState();
    }

    private void onRewindForwardAction() {
        if (isStitching()) return;

        boolean wasPlaying = currentState == AudioState.PLAYING;
        if (currentState == AudioState.RECORDING) {
            onPauseAction();
            return;
        } else if (currentState == AudioState.PLAYING && player != null) {
            try {
                if (player.isPlaying()) {
                    player.pause();
                }
            } catch (Exception ignored) {
            }
        }

        if (player != null) {
            try {
                int duration = player.getDuration();
                int newPos = Math.min(duration, player.getCurrentPosition() + 5000);
                player.seekTo(newPos);
                updateTimerTextWithDuration(newPos, duration);
                if (wasPlaying) {
                    timerHandler.removeCallbacks(timerRunnable);
                    player.start();
                    currentState = AudioState.PLAYING;
                    if (statusTextView != null) {
                        statusTextView.setText(R.string.audio_dialog_playing);
                    }
                    updatePlayPauseButtonState();
                    timerHandler.post(timerRunnable);
                    return;
                }
            } catch (Exception ignored) {
            }
        } else {
            updateTimerText(0);
        }
        currentState = AudioState.PAUSED;
        if (statusTextView != null) {
            statusTextView.setText(R.string.audio_dialog_paused);
        }
        updatePlayPauseButtonState();
    }

    private void prepareMediaPlayer(@NonNull File file) {
        releaseMediaPlayer();
        try {
            player = new MediaPlayer();
            player.setDataSource(file.getAbsolutePath());
            player.prepare();
            player.setOnCompletionListener(mp -> {
                currentState = AudioState.PAUSED;
                if (statusTextView != null) {
                    statusTextView.setText(R.string.audio_dialog_paused);
                }
                updatePlayPauseButtonState();
                timerHandler.removeCallbacksAndMessages(null);
                try {
                    mp.seekTo(0);
                    updateTimerTextWithDuration(0, mp.getDuration());
                } catch (Exception ignored) {
                }
            });
            player.setOnErrorListener((mp, what, extra) -> {
                Logger.e(TAG, "MediaPlayer error during playback: what=" + what + ", extra=" + extra);
                stopAllMedia();
                if (statusTextView != null) {
                    statusTextView.setText(R.string.audio_dialog_paused);
                }
                updatePlayPauseButtonState();
                return true;
            });
            updateTimerTextWithDuration(0, player.getDuration());
        } catch (Exception e) {
            Logger.e(TAG, "Failed to prepare MediaPlayer for " + file.getName(), e);
            releaseMediaPlayer();
        }
    }

    @SuppressWarnings("deprecation")
    @NonNull
    private MediaRecorder createMediaRecorder(@NonNull Context context) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            return new MediaRecorder(context);
        } else {
            return new MediaRecorder();
        }
    }

    private boolean startRecording() {
        if (!isAdded() || getContext() == null) {
            return false;
        }
        try {
            if (tempRecordedSegment != null && tempRecordedSegment.exists()) {
                if (!tempRecordedSegment.delete()) {
                    Logger.w(TAG, "Failed to delete previous temp recording segment");
                }
            }
            File cacheDir = requireContext().getCacheDir();
            tempRecordedSegment = new File(cacheDir, "temp_rec_" + System.currentTimeMillis() + ".m4a");

            recorder = createMediaRecorder(requireContext());

            recorder.setAudioSource(MediaRecorder.AudioSource.MIC);
            recorder.setOutputFormat(MediaRecorder.OutputFormat.MPEG_4);
            recorder.setAudioEncoder(MediaRecorder.AudioEncoder.AAC);
            recorder.setAudioSamplingRate(16000);
            recorder.setAudioChannels(1);
            recorder.setOutputFile(tempRecordedSegment.getAbsolutePath());

            recorder.prepare();
            recorder.start();

            if (viewModel != null) {
                viewModel.updateExecutionState(AppExecutionState.RECORDING);
            }

            currentState = AudioState.RECORDING;
            if (statusTextView != null) {
                statusTextView.setText(R.string.audio_dialog_recording);
            }
            updatePlayPauseButtonState();

            startTimeMs = System.currentTimeMillis();
            timerHandler.post(timerRunnable);
            updateRecordButtonState();
            return true;
        } catch (Exception e) {
            Logger.e(TAG, "Failed to start MediaRecorder", e);
            if (recorder != null) {
                try {
                    recorder.release();
                } catch (Exception ignored) {
                }
                recorder = null;
            }
            currentState = AudioState.PAUSED;
            if (statusTextView != null) {
                statusTextView.setText(R.string.audio_dialog_paused);
            }
            updatePlayPauseButtonState();
            updateRecordButtonState();
            if (viewModel != null && viewModel.getExecutionState() == AppExecutionState.RECORDING) {
                viewModel.updateExecutionState(AppExecutionState.IDLE);
            }
            if (tempRecordedSegment != null && tempRecordedSegment.exists()) {
                if (!tempRecordedSegment.delete()) {
                    Logger.w(TAG, "Failed to delete temp recording segment after start failure");
                }
            }
            return false;
        }
    }

    private void abortRecording() {
        timerHandler.removeCallbacksAndMessages(null);
        if (recorder != null) {
            try {
                if (currentState == AudioState.RECORDING) {
                    recorder.stop();
                }
            } catch (Exception e) {
                Logger.e(TAG, "Failed to stop MediaRecorder during abort", e);
            } finally {
                try {
                    recorder.release();
                } catch (Exception e) {
                    Logger.e(TAG, "Failed to release MediaRecorder during abort", e);
                }
                recorder = null;
            }
        }
        currentState = AudioState.PAUSED;
        if (statusTextView != null) {
            statusTextView.setText(R.string.audio_dialog_paused);
        }
        updatePlayPauseButtonState();
        updateRecordButtonState();
        if (tempRecordedSegment != null && tempRecordedSegment.exists()) {
            if (!tempRecordedSegment.delete()) {
                Logger.w(TAG, "Failed to delete temp segment file during abort");
            }
            tempRecordedSegment = null;
        }
        if (viewModel != null && viewModel.getExecutionState() == AppExecutionState.RECORDING) {
            viewModel.updateExecutionState(AppExecutionState.IDLE);
        }
    }

    private void stopRecording() {
        timerHandler.removeCallbacksAndMessages(null);
        if (recorder != null) {
            boolean stopSuccess = false;
            try {
                if (currentState == AudioState.RECORDING) {
                    recorder.stop();
                    stopSuccess = true;
                }
            } catch (Exception e) {
                Logger.e(TAG, "Failed to stop MediaRecorder", e);
            } finally {
                try {
                    recorder.release();
                } catch (Exception e) {
                    Logger.e(TAG, "Failed to release MediaRecorder", e);
                }
                recorder = null;
            }

            if (stopSuccess && tempRecordedSegment != null && tempRecordedSegment.exists() && tempRecordedSegment.length() > 0) {
                final File segmentToStitch = tempRecordedSegment;
                final File sourceFile = newlyRecordedFile != null && newlyRecordedFile.exists() ? newlyRecordedFile : activeFile;
                final long offsetMs = recordStartOffsetMs;
                final File cacheDir = getContext() != null ? requireContext().getCacheDir() : segmentToStitch.getParentFile();

                if (viewModel != null) {
                    viewModel.updateExecutionState(AppExecutionState.STITCHING);
                }
                setControlsEnabled(false);
                if (statusTextView != null) {
                    statusTextView.setText(R.string.converting_shared_file);
                }

                try {
                    if (viewModel != null) {
                        viewModel.stitchAudio(sourceFile, offsetMs, segmentToStitch, cacheDir);
                    }
                } catch (Exception e) {
                    Logger.e(TAG, "Failed to dispatch stitching task", e);
                    pendingTranscribe = false;
                    currentState = AudioState.PAUSED;
                    if (viewModel != null && viewModel.getExecutionState() == AppExecutionState.STITCHING) {
                        viewModel.updateExecutionState(AppExecutionState.IDLE);
                    }
                    if (isAdded()) {
                        if (statusTextView != null) {
                            statusTextView.setText(R.string.audio_dialog_paused);
                        }
                        setControlsEnabled(true);
                        updatePlayPauseButtonState();
                        updateRecordButtonState();
                    }
                }
                return;
            } else if (tempRecordedSegment != null && tempRecordedSegment.exists()) {
                if (!tempRecordedSegment.delete()) {
                    Logger.w(TAG, "Failed to delete corrupted temp segment after MediaRecorder stop failure");
                }
                tempRecordedSegment = null;
            }
        }
        if (viewModel != null && viewModel.getExecutionState() == AppExecutionState.RECORDING) {
            viewModel.updateExecutionState(AppExecutionState.IDLE);
        }
        currentState = AudioState.PAUSED;
        if (statusTextView != null) {
            statusTextView.setText(R.string.audio_dialog_paused);
        }
        setControlsEnabled(true);
        updatePlayPauseButtonState();
        updateRecordButtonState();
    }

    private void stopAllMedia() {
        timerHandler.removeCallbacksAndMessages(null);
        if (currentState == AudioState.RECORDING) {
            stopRecording();
        }
        if (player != null) {
            try {
                if (player.isPlaying()) {
                    player.stop();
                }
            } catch (Exception ignored) {
            }
            releaseMediaPlayer();
        }
        currentState = AudioState.PAUSED;
        updatePlayPauseButtonState();
    }

    @Override
    public void onDismiss(@NonNull DialogInterface dialog) {
        super.onDismiss(dialog);
        if (getActivity() != null && !getActivity().isChangingConfigurations()) {
            pendingTranscribe = false;
            if (isStitching()) {
                if (isNewlyRecorded && newlyRecordedFile != null && newlyRecordedFile.exists()) {
                    final File fileToDelete = newlyRecordedFile;
                    newlyRecordedFile = null;
                    if (viewModel != null) {
                        viewModel.deleteFileAsync(fileToDelete);
                    }
                }
            }
            if (viewModel != null && (viewModel.getExecutionState() == AppExecutionState.RECORDING || viewModel.getExecutionState() == AppExecutionState.STITCHING)) {
                viewModel.updateExecutionState(AppExecutionState.IDLE);
            }
        }
    }

    private void releaseMediaPlayer() {
        if (player != null) {
            try {
                player.release();
            } catch (Exception ignored) {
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
                timerTextView.setText(String.format(Locale.getDefault(), "%02d:%02d / %02d:%02d", curMin, curSec, durMin, durSec));
            } else {
                timerTextView.setText(String.format(Locale.getDefault(), "%02d:%02d", curMin, curSec));
            }
        }
    }

    @Override
    public void onSaveInstanceState(@NonNull Bundle outState) {
        if (currentState == AudioState.RECORDING) {
            stopRecording();
        }
        super.onSaveInstanceState(outState);
        File fileToSave = newlyRecordedFile != null ? newlyRecordedFile : tempRecordedSegment;
        if (fileToSave != null) {
            outState.putString(KEY_NEWLY_RECORDED_PATH, fileToSave.getAbsolutePath());
        }
        outState.putBoolean(KEY_IS_NEWLY_RECORDED, isNewlyRecorded || fileToSave != null);
        outState.putLong(KEY_RECORD_START_OFFSET_MS, recordStartOffsetMs);
        outState.putBoolean(KEY_PENDING_TRANSCRIBE, pendingTranscribe);
    }

    @Override
    public void onStop() {
        super.onStop();
        stopAllMedia();
    }

    @Override
    public void onDestroy() {
        super.onDestroy();
        stopAllMedia();
    }
}
