package il.co.bensavit.beep.ui.dialogs;

import android.app.Application;
import android.content.DialogInterface;
import android.os.Bundle;
import android.os.Looper;
import android.widget.Button;

import androidx.annotation.Nullable;
import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.app.AppCompatActivity;
import androidx.fragment.app.DialogFragment;
import androidx.fragment.app.FragmentManager;

import org.junit.After;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.Shadows;
import org.robolectric.android.controller.ActivityController;
import org.robolectric.annotation.Config;

import java.lang.reflect.Field;
import java.util.Locale;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import il.co.bensavit.beep.R;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

/**
 * Unit and Robolectric tests for {@link SetupSessionDialogFragment} verifying SSOT, SRP, and UDF
 * architectural guardrails, dialog content, and Fragment Result API event routing.
 */
@RunWith(RobolectricTestRunner.class)
@Config(application = Application.class)
public class SetupSessionDialogFragmentTest {

    public static class TestHostActivity extends AppCompatActivity {
        @Override
        protected void onCreate(@Nullable Bundle savedInstanceState) {
            setTheme(R.style.Theme_Whisperandroidjava);
            super.onCreate(savedInstanceState);
        }
    }

    @Nullable
    private ActivityController<TestHostActivity> activityController;

    @After
    public void tearDown() {
        if (activityController != null) {
            activityController.destroy();
            activityController = null;
        }
    }

    private TestHostActivity createHostActivity() {
        ActivityController<TestHostActivity> controller = Robolectric.buildActivity(TestHostActivity.class).setup();
        activityController = controller;
        Shadows.shadowOf(Looper.getMainLooper()).idle();
        return controller.get();
    }

    private SetupSessionDialogFragment showDialog(TestHostActivity activity) {
        SetupSessionDialogFragment fragment = SetupSessionDialogFragment.newInstance();
        fragment.show(activity.getSupportFragmentManager(), SetupSessionDialogFragment.TAG);
        activity.getSupportFragmentManager().executePendingTransactions();
        Shadows.shadowOf(Looper.getMainLooper()).idle();
        return fragment;
    }

    @Test
    public void testNewInstance_createsValidFragment() {
        SetupSessionDialogFragment fragment = SetupSessionDialogFragment.newInstance();
        assertNotNull("SetupSessionDialogFragment instance should not be null", fragment);
        assertEquals("SetupSessionDialogFragment", SetupSessionDialogFragment.TAG);
    }

    @Test
    public void testArchitectureGuardrails_zeroRepositoryViewModelOrListenerFields() {
        Class<SetupSessionDialogFragment> clazz = SetupSessionDialogFragment.class;
        assertNotNull("SetupSessionDialogFragment class should exist", clazz);

        assertTrue(
                "SetupSessionDialogFragment MUST extend DialogFragment",
                DialogFragment.class.isAssignableFrom(clazz)
        );

        for (Field field : clazz.getDeclaredFields()) {
            String typeName = field.getType().getName();
            assertFalse(
                    "SetupSessionDialogFragment MUST NOT hold direct TaskRepository fields (SSOT violation): " + field.getName(),
                    typeName.contains("TaskRepository")
            );
            assertFalse(
                    "SetupSessionDialogFragment MUST NOT hold direct ModelRepository fields (SSOT violation): " + field.getName(),
                    typeName.contains("ModelRepository")
            );
            assertFalse(
                    "SetupSessionDialogFragment MUST NOT hold direct ViewModel fields (SRP violation): " + field.getName(),
                    typeName.contains("MainViewModel") || typeName.contains("SettingsViewModel")
            );
            assertFalse(
                    "SetupSessionDialogFragment MUST NOT retain raw listener fields (use Fragment Result API): " + field.getName(),
                    field.getName().toLowerCase(Locale.ROOT).contains("listener")
            );
        }
    }

    @Test
    public void testPositiveButton_emitsDownloadLargeModelAction() {
        TestHostActivity activity = createHostActivity();
        AtomicReference<String> receivedAction = new AtomicReference<>();
        activity.getSupportFragmentManager().setFragmentResultListener(
                SetupSessionDialogFragment.REQUEST_KEY,
                activity,
                (requestKey, result) -> receivedAction.set(result.getString(SetupSessionDialogFragment.RESULT_ACTION))
        );

        SetupSessionDialogFragment fragment = showDialog(activity);
        AlertDialog dialog = (AlertDialog) fragment.getDialog();
        assertNotNull("Dialog should be created", dialog);
        assertTrue("Dialog should be showing", dialog.isShowing());

        Button positiveButton = dialog.getButton(DialogInterface.BUTTON_POSITIVE);
        assertEquals(activity.getString(R.string.button_download_large_model), positiveButton.getText().toString());
        assertEquals(
                activity.getString(R.string.button_choose_other_model),
                dialog.getButton(DialogInterface.BUTTON_NEUTRAL).getText().toString()
        );
        assertEquals(
                activity.getString(R.string.button_skip_setup),
                dialog.getButton(DialogInterface.BUTTON_NEGATIVE).getText().toString()
        );

        positiveButton.performClick();
        Shadows.shadowOf(Looper.getMainLooper()).idle();

        assertEquals(SetupSessionDialogFragment.ACTION_DOWNLOAD_LARGE_MODEL, receivedAction.get());
    }

    @Test
    public void testNeutralButton_emitsChooseOtherModelAction() {
        TestHostActivity activity = createHostActivity();
        AtomicReference<String> receivedAction = new AtomicReference<>();
        activity.getSupportFragmentManager().setFragmentResultListener(
                SetupSessionDialogFragment.REQUEST_KEY,
                activity,
                (requestKey, result) -> receivedAction.set(result.getString(SetupSessionDialogFragment.RESULT_ACTION))
        );

        SetupSessionDialogFragment fragment = showDialog(activity);
        AlertDialog dialog = (AlertDialog) fragment.getDialog();
        assertNotNull(dialog);

        dialog.getButton(DialogInterface.BUTTON_NEUTRAL).performClick();
        Shadows.shadowOf(Looper.getMainLooper()).idle();

        assertEquals(SetupSessionDialogFragment.ACTION_CHOOSE_OTHER_MODEL, receivedAction.get());
    }

    @Test
    public void testNegativeButton_emitsSkipSetupAction() {
        TestHostActivity activity = createHostActivity();
        AtomicReference<String> receivedAction = new AtomicReference<>();
        activity.getSupportFragmentManager().setFragmentResultListener(
                SetupSessionDialogFragment.REQUEST_KEY,
                activity,
                (requestKey, result) -> receivedAction.set(result.getString(SetupSessionDialogFragment.RESULT_ACTION))
        );

        SetupSessionDialogFragment fragment = showDialog(activity);
        AlertDialog dialog = (AlertDialog) fragment.getDialog();
        assertNotNull(dialog);

        dialog.getButton(DialogInterface.BUTTON_NEGATIVE).performClick();
        Shadows.shadowOf(Looper.getMainLooper()).idle();

        assertEquals(SetupSessionDialogFragment.ACTION_SKIP_SETUP, receivedAction.get());
    }

    @Test
    public void testDialogCancel_emitsSkipSetupAction() {
        TestHostActivity activity = createHostActivity();
        AtomicReference<String> receivedAction = new AtomicReference<>();
        activity.getSupportFragmentManager().setFragmentResultListener(
                SetupSessionDialogFragment.REQUEST_KEY,
                activity,
                (requestKey, result) -> receivedAction.set(result.getString(SetupSessionDialogFragment.RESULT_ACTION))
        );

        SetupSessionDialogFragment fragment = showDialog(activity);
        AlertDialog dialog = (AlertDialog) fragment.getDialog();
        assertNotNull(dialog);

        dialog.cancel();
        Shadows.shadowOf(Looper.getMainLooper()).idle();

        assertEquals(SetupSessionDialogFragment.ACTION_SKIP_SETUP, receivedAction.get());
    }

    @Test
    public void testActivityRecreation_stillDeliversFragmentResult() {
        TestHostActivity activity = createHostActivity();
        showDialog(activity);

        assertNotNull(activityController);
        activityController.recreate();
        Shadows.shadowOf(Looper.getMainLooper()).idle();

        TestHostActivity recreatedActivity = activityController.get();
        AtomicReference<String> receivedAction = new AtomicReference<>();
        FragmentManager fm = recreatedActivity.getSupportFragmentManager();
        fm.setFragmentResultListener(
                SetupSessionDialogFragment.REQUEST_KEY,
                recreatedActivity,
                (requestKey, result) -> receivedAction.set(result.getString(SetupSessionDialogFragment.RESULT_ACTION))
        );

        SetupSessionDialogFragment recreatedFragment =
                (SetupSessionDialogFragment) fm.findFragmentByTag(SetupSessionDialogFragment.TAG);
        assertNotNull("SetupSessionDialogFragment should survive recreation", recreatedFragment);

        AlertDialog recreatedDialog = (AlertDialog) recreatedFragment.getDialog();
        assertNotNull("Recreated dialog should be active", recreatedDialog);

        recreatedDialog.getButton(DialogInterface.BUTTON_POSITIVE).performClick();
        Shadows.shadowOf(Looper.getMainLooper()).idle();

        assertEquals(SetupSessionDialogFragment.ACTION_DOWNLOAD_LARGE_MODEL, receivedAction.get());
    }

    @Test
    public void testDuplicateInteractionsBeforeDismiss_emitOnlyFirstActionOnce() {
        TestHostActivity activity = createHostActivity();
        AtomicInteger eventCount = new AtomicInteger(0);
        AtomicReference<String> receivedAction = new AtomicReference<>();
        activity.getSupportFragmentManager().setFragmentResultListener(
                SetupSessionDialogFragment.REQUEST_KEY,
                activity,
                (requestKey, result) -> {
                    eventCount.incrementAndGet();
                    receivedAction.set(result.getString(SetupSessionDialogFragment.RESULT_ACTION));
                }
        );

        SetupSessionDialogFragment fragment = showDialog(activity);
        AlertDialog dialog = (AlertDialog) fragment.getDialog();
        assertNotNull(dialog);

        // Rapidly invoke a second button and cancel before idling the async AlertDialog dismissal
        dialog.getButton(DialogInterface.BUTTON_POSITIVE).performClick();
        dialog.getButton(DialogInterface.BUTTON_NEUTRAL).performClick();
        dialog.cancel();
        Shadows.shadowOf(Looper.getMainLooper()).idle();

        assertEquals("Only the first action should be delivered", 1, eventCount.get());
        assertEquals(SetupSessionDialogFragment.ACTION_DOWNLOAD_LARGE_MODEL, receivedAction.get());
    }
}
