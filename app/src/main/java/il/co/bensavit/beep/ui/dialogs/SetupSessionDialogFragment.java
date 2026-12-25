package il.co.bensavit.beep.ui.dialogs;

import android.app.Dialog;
import android.content.DialogInterface;
import android.os.Bundle;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.fragment.app.DialogFragment;

import com.google.android.material.dialog.MaterialAlertDialogBuilder;

import il.co.bensavit.beep.R;

/**
 * First-run onboarding setup dialog presented when the application is launched in a bare state
 * (no offline model binary verified and no Gemini API key configured).
 *
 * <p><b>Architecture Metadata:</b></p>
 * <ul>
 *   <li><b>Threading Model:</b> Main Thread (UI Thread)</li>
 *   <li><b>Singleton / Scope:</b> Not a Singleton (DialogFragment UI instance)</li>
 *   <li><b>Architectural Role:</b> Presentation View / Setup Session Onboarding Dialog</li>
 *   <li><b>Statefulness:</b> Stateless (Emits user actions upward via AndroidX Fragment Result API)</li>
 * </ul>
 */
public class SetupSessionDialogFragment extends DialogFragment {

    public static final String TAG = "SetupSessionDialogFragment";
    public static final String REQUEST_KEY = "request_key_setup_session";
    public static final String RESULT_ACTION = "result_action";

    public static final String ACTION_DOWNLOAD_LARGE_MODEL = "action_download_large_model";
    public static final String ACTION_CHOOSE_OTHER_MODEL = "action_choose_other_model";
    public static final String ACTION_SKIP_SETUP = "action_skip_setup";

    private boolean resultSent = false;

    public static SetupSessionDialogFragment newInstance() {
        return new SetupSessionDialogFragment();
    }

    private void sendResult(@NonNull String action) {
        if (resultSent || !isAdded()) {
            return;
        }
        resultSent = true;
        Bundle result = new Bundle();
        result.putString(RESULT_ACTION, action);
        getParentFragmentManager().setFragmentResult(REQUEST_KEY, result);
    }

    @Override
    public void onCancel(@NonNull DialogInterface dialog) {
        super.onCancel(dialog);
        sendResult(ACTION_SKIP_SETUP);
    }

    @NonNull
    @Override
    public Dialog onCreateDialog(@Nullable Bundle savedInstanceState) {
        return new MaterialAlertDialogBuilder(requireContext())
                .setTitle(R.string.dialog_setup_session_title)
                .setMessage(R.string.dialog_setup_session_message)
                .setPositiveButton(R.string.button_download_large_model, (dialog, which) ->
                        sendResult(ACTION_DOWNLOAD_LARGE_MODEL))
                .setNeutralButton(R.string.button_choose_other_model, (dialog, which) ->
                        sendResult(ACTION_CHOOSE_OTHER_MODEL))
                .setNegativeButton(R.string.button_skip_setup, (dialog, which) ->
                        sendResult(ACTION_SKIP_SETUP))
                .create();
    }
}
