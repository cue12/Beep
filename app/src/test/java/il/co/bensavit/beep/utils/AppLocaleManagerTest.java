package il.co.bensavit.beep.utils;

import android.app.Application;
import android.content.Context;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;

import il.co.bensavit.beep.data.SettingsManager;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

@RunWith(RobolectricTestRunner.class)
@Config(application = Application.class)
public class AppLocaleManagerTest {

    @Test
    public void getSupportedLocales_returnsAllOptions() {
        Context context = RuntimeEnvironment.getApplication();
        var locales = AppLocaleManager.getSupportedLocales(context);

        assertEquals(4, locales.size());
        assertEquals(AppLocaleManager.TAG_SYSTEM_DEFAULT, locales.get(0).getTag());
        assertTrue(locales.get(0).isSystemDefault());
        assertEquals(AppLocaleManager.TAG_ENGLISH, locales.get(1).getTag());
        assertEquals(AppLocaleManager.TAG_SPANISH, locales.get(2).getTag());
        assertEquals(AppLocaleManager.TAG_HEBREW, locales.get(3).getTag());
    }

    @Test
    public void settingsManager_uiLanguage_defaultAndMutation() {
        Context context = RuntimeEnvironment.getApplication();
        SettingsManager settingsManager = new SettingsManager(context);

        assertEquals(AppLocaleManager.TAG_SYSTEM_DEFAULT, settingsManager.getUiLanguage());

        settingsManager.setUiLanguage("es");
        assertEquals("es", settingsManager.getUiLanguage());

        settingsManager.setUiLanguage("system");
        assertEquals("system", settingsManager.getUiLanguage());
    }

    @Test
    public void settingsManager_appliesLocaleOnInitialization() {
        Context context = RuntimeEnvironment.getApplication();
        SettingsManager settingsManager = new SettingsManager(context);
        settingsManager.setUiLanguage("es");

        // Simulate app restart / new SettingsManager instance
        SettingsManager newSettingsManager = new SettingsManager(context);

        assertEquals("es", newSettingsManager.getUiLanguage());
    }
}

