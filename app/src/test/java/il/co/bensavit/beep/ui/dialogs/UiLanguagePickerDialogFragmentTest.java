package il.co.bensavit.beep.ui.dialogs;

import android.app.LocaleManager;
import android.os.Build;
import android.os.Bundle;
import android.os.LocaleList;
import android.os.Looper;
import android.widget.ListView;

import androidx.annotation.Nullable;
import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.app.AppCompatActivity;
import androidx.appcompat.app.AppCompatDelegate;
import androidx.core.os.LocaleListCompat;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.Shadows;
import org.robolectric.android.controller.ActivityController;
import org.robolectric.annotation.Config;
import org.robolectric.shadows.ShadowDialog;

import il.co.bensavit.beep.R;
import il.co.bensavit.beep.app.RobolectricTestApp;
import il.co.bensavit.beep.data.SettingsManager;
import il.co.bensavit.beep.utils.AppLocaleManager;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

@RunWith(RobolectricTestRunner.class)
@Config(application = RobolectricTestApp.class, sdk = 34)
public class UiLanguagePickerDialogFragmentTest {

    public static class TestActivity extends AppCompatActivity {
        @Override
        protected void onCreate(@Nullable Bundle savedInstanceState) {
            setTheme(R.style.Theme_Whisperandroidjava);
            super.onCreate(savedInstanceState);
        }
    }

    @Nullable
    private ActivityController<TestActivity> activityController;

    @Before
    public void setUp() {
        clearLocales();
    }

    @After
    public void tearDown() {
        if (activityController != null) {
            activityController.destroy();
            activityController = null;
        }
        clearLocales();
    }

    private static void clearLocales() {
        RobolectricTestApp app = (RobolectricTestApp) RuntimeEnvironment.getApplication();
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            LocaleManager localeManager = app.getSystemService(LocaleManager.class);
            if (localeManager != null) {
                localeManager.setApplicationLocales(LocaleList.getEmptyLocaleList());
            }
        }
        AppCompatDelegate.setApplicationLocales(LocaleListCompat.getEmptyLocaleList());
    }

    private TestActivity createHostActivity() {
        ActivityController<TestActivity> controller = Robolectric.buildActivity(TestActivity.class).setup();
        activityController = controller;
        Shadows.shadowOf(Looper.getMainLooper()).idle();
        return controller.get();
    }

    @Test
    public void regionalSystemSettingsLocale_preselectsMatchingLanguageAndAllowsSwitching() {
        RobolectricTestApp app = (RobolectricTestApp) RuntimeEnvironment.getApplication();
        SettingsManager settingsManager = app.getSettingsManager();
        LocaleManager localeManager = app.getSystemService(LocaleManager.class);
        assertNotNull(localeManager);

        // Simulate Hebrew (Israel) chosen via Android System Settings -> App Languages
        localeManager.setApplicationLocales(LocaleList.forLanguageTags("he-IL"));

        TestActivity activity = createHostActivity();
        UiLanguagePickerDialogFragment dialogFragment = new UiLanguagePickerDialogFragment();
        dialogFragment.show(activity.getSupportFragmentManager(), UiLanguagePickerDialogFragment.TAG);
        Shadows.shadowOf(Looper.getMainLooper()).idle();

        AlertDialog dialog = (AlertDialog) ShadowDialog.getLatestDialog();
        assertNotNull(dialog);
        ListView listView = dialog.getListView();
        assertNotNull(listView);

        // Option order: 0=system, 1=en, 2=es, 3=he, 4=de, 5=nl
        assertEquals(3, listView.getCheckedItemPosition());

        // Clicking System Default (index 0) should clear the regional override
        listView.performItemClick(listView.getChildAt(0), 0, listView.getAdapter().getItemId(0));
        Shadows.shadowOf(Looper.getMainLooper()).idle();

        assertEquals(AppLocaleManager.TAG_SYSTEM_DEFAULT, settingsManager.getUiLanguage());
        assertTrue(localeManager.getApplicationLocales().isEmpty());
    }

    @Test
    public void selectingLanguage_updatesApplicationLocaleViaLocaleManager() {
        RobolectricTestApp app = (RobolectricTestApp) RuntimeEnvironment.getApplication();
        SettingsManager settingsManager = app.getSettingsManager();
        LocaleManager localeManager = app.getSystemService(LocaleManager.class);
        assertNotNull(localeManager);

        TestActivity activity = createHostActivity();
        UiLanguagePickerDialogFragment dialogFragment = new UiLanguagePickerDialogFragment();
        dialogFragment.show(activity.getSupportFragmentManager(), UiLanguagePickerDialogFragment.TAG);
        Shadows.shadowOf(Looper.getMainLooper()).idle();

        AlertDialog dialog = (AlertDialog) ShadowDialog.getLatestDialog();
        assertNotNull(dialog);
        ListView listView = dialog.getListView();
        assertNotNull(listView);
        assertEquals(0, listView.getCheckedItemPosition());

        // Select Spanish (index 2)
        listView.performItemClick(listView.getChildAt(2), 2, listView.getAdapter().getItemId(2));
        Shadows.shadowOf(Looper.getMainLooper()).idle();

        assertEquals(AppLocaleManager.TAG_SPANISH, settingsManager.getUiLanguage());
        assertEquals(AppLocaleManager.TAG_SPANISH, localeManager.getApplicationLocales().toLanguageTags());
    }
}
