package il.co.bensavit.beep.utils;

import android.app.Application;
import android.content.Context;

import androidx.appcompat.app.AppCompatDelegate;
import androidx.core.os.LocaleListCompat;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;

import il.co.bensavit.beep.data.SettingsManager;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

@RunWith(RobolectricTestRunner.class)
@Config(application = Application.class, sdk = 32)
public class AppLocaleManagerTest {

    @Before
    public void clearApplicationLocales() {
        AppCompatDelegate.setApplicationLocales(LocaleListCompat.getEmptyLocaleList());
    }

    @After
    public void resetApplicationLocales() {
        AppCompatDelegate.setApplicationLocales(LocaleListCompat.getEmptyLocaleList());
    }

    @Test
    public void getSupportedLocales_returnsAllOptions() {
        Context context = RuntimeEnvironment.getApplication();
        var locales = AppLocaleManager.getSupportedLocales(context);

        assertEquals(6, locales.size());
        assertEquals(AppLocaleManager.TAG_SYSTEM_DEFAULT, locales.get(0).getTag());
        assertTrue(locales.get(0).isSystemDefault());
        assertEquals(AppLocaleManager.TAG_ENGLISH, locales.get(1).getTag());
        assertEquals(AppLocaleManager.TAG_SPANISH, locales.get(2).getTag());
        assertEquals(AppLocaleManager.TAG_HEBREW, locales.get(3).getTag());
        assertEquals(AppLocaleManager.TAG_GERMAN, locales.get(4).getTag());
        assertEquals(AppLocaleManager.TAG_DUTCH, locales.get(5).getTag());
    }

    @Test
    public void normalizeLanguageTag_handlesLegacyIsoCodesRegionAndNull() {
        assertEquals("he", AppLocaleManager.normalizeLanguageTag("iw"));
        assertEquals("he-IL", AppLocaleManager.normalizeLanguageTag("iw-IL"));
        assertEquals("he-IL", AppLocaleManager.normalizeLanguageTag("iw_IL"));
        assertEquals("id", AppLocaleManager.normalizeLanguageTag("in"));
        assertEquals("yi", AppLocaleManager.normalizeLanguageTag("ji"));
        assertEquals("he", AppLocaleManager.normalizeLanguageTag("he"));
        assertEquals("system", AppLocaleManager.normalizeLanguageTag(null));
        assertEquals("system", AppLocaleManager.normalizeLanguageTag("system"));
        assertEquals("es", AppLocaleManager.normalizeLanguageTag("es"));
    }

    @Test
    public void settingsManager_uiLanguage_defaultAndMutation() {
        Context context = RuntimeEnvironment.getApplication();
        SettingsManager settingsManager = new SettingsManager(context);

        assertEquals(AppLocaleManager.TAG_SYSTEM_DEFAULT, settingsManager.getUiLanguage());

        settingsManager.setUiLanguage("es");
        assertEquals("es", settingsManager.getUiLanguage());

        settingsManager.setUiLanguage(AppLocaleManager.TAG_GERMAN);
        assertEquals(AppLocaleManager.TAG_GERMAN, settingsManager.getUiLanguage());

        settingsManager.setUiLanguage(AppLocaleManager.TAG_DUTCH);
        assertEquals(AppLocaleManager.TAG_DUTCH, settingsManager.getUiLanguage());

        settingsManager.setUiLanguage("system");
        assertEquals("system", settingsManager.getUiLanguage());
    }

    @Test
    public void settingsManager_persistsUiLanguageAndRestoresOnNewInstance() {
        Context context = RuntimeEnvironment.getApplication();
        SettingsManager settingsManager1 = new SettingsManager(context);

        settingsManager1.setUiLanguage("he");
        assertEquals("he", settingsManager1.getUiLanguage());

        // Create new instance simulate process restart
        SettingsManager settingsManager2 = new SettingsManager(context);
        assertEquals("he", settingsManager2.getUiLanguage());
    }

    @Test
    public void settingsManager_readsLocaleChangedOutsideApp() {
        Context context = RuntimeEnvironment.getApplication();
        AppCompatDelegate.setApplicationLocales(LocaleListCompat.forLanguageTags("he-IL"));

        SettingsManager settingsManager = new SettingsManager(context);

        assertEquals("he-IL", settingsManager.getUiLanguage());
        assertEquals("he-IL", AppCompatDelegate.getApplicationLocales().get(0).toLanguageTag());
    }
}
