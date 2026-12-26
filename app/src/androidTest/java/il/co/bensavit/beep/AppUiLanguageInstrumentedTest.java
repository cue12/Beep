package il.co.bensavit.beep;

import android.app.LocaleManager;
import android.content.Context;
import android.content.SharedPreferences;
import android.os.Build;
import android.os.LocaleList;
import android.os.SystemClock;
import android.view.View;
import android.widget.ImageView;

import androidx.annotation.NonNull;
import androidx.appcompat.app.AppCompatDelegate;
import androidx.core.os.LocaleListCompat;
import androidx.test.core.app.ActivityScenario;
import androidx.test.espresso.NoActivityResumedException;
import androidx.test.espresso.NoMatchingRootException;
import androidx.test.espresso.NoMatchingViewException;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;

import java.io.BufferedReader;
import java.io.File;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BooleanSupplier;

import static androidx.test.espresso.Espresso.onView;
import static androidx.test.espresso.action.ViewActions.click;
import static androidx.test.espresso.assertion.ViewAssertions.matches;
import static androidx.test.espresso.matcher.RootMatchers.isDialog;
import static androidx.test.espresso.matcher.RootMatchers.isPlatformPopup;
import static androidx.test.espresso.matcher.ViewMatchers.isAssignableFrom;
import static androidx.test.espresso.matcher.ViewMatchers.isChecked;
import static androidx.test.espresso.matcher.ViewMatchers.isClickable;
import static androidx.test.espresso.matcher.ViewMatchers.isDescendantOfA;
import static androidx.test.espresso.matcher.ViewMatchers.isDisplayed;
import static androidx.test.espresso.matcher.ViewMatchers.withId;
import static androidx.test.espresso.matcher.ViewMatchers.withText;
import static org.hamcrest.Matchers.allOf;
import static org.hamcrest.Matchers.startsWith;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

/**
 * End-to-end instrumented test verifying that selecting each "App UI Language" option from the
 * toolbar menu actually updates the rendered UI strings, toolbar title, and RTL/LTR layout
 * direction, persists across Activity recreation, and resets cleanly to System Default.
 *
 * <p>Uses Android framework APIs, Espresso view interactions, and targeted {@code releaseTest}
 * keep rules (for {@link AppCompatDelegate} and {@link LocaleListCompat}) so the same test runs
 * reliably against both {@code debug} and R8-minified/resource-shrunk {@code releaseTest}
 * builds.</p>
 */
@RunWith(AndroidJUnit4.class)
public class AppUiLanguageInstrumentedTest {

    private static final String PREFS_NAME = "BeepPrefs";
    private static final String KEY_TUTORIAL_SHOWN = "tutorial_shown";
    private static final String APPCOMPAT_LOCALES_FILE =
            "androidx.appcompat.app.AppCompatDelegate.application_locales_record_file";
    private static final long UI_UPDATE_TIMEOUT_MS = 10_000L;
    private static final long POLL_INTERVAL_MS = 100L;

    @Before
    public void setUp() {
        Context appContext = InstrumentationRegistry.getInstrumentation().getTargetContext();
        SharedPreferences prefs = appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
        assertTrue(prefs.edit().putBoolean(KEY_TUTORIAL_SHOWN, true).commit());
        resetApplicationLocales(appContext);
    }

    @After
    public void tearDown() {
        Context appContext = InstrumentationRegistry.getInstrumentation().getTargetContext();
        resetApplicationLocales(appContext);
    }

    @Test
    public void selectingEachUiLanguage_updatesRenderedUiLayoutDirectionAndPersists() {
        try (ActivityScenario<MainActivity> scenario = ActivityScenario.launch(MainActivity.class)) {
            // 1. Switch to Spanish
            selectUiLanguageFromMenu(scenario, "Español");
            assertUiLanguageApplied(scenario, "Historial", "Limpiar", "Beep", View.LAYOUT_DIRECTION_LTR);

            // 2. Switch to Hebrew (verifies values-iw mapping, localized app_name, and RTL)
            selectUiLanguageFromMenu(scenario, "עברית");
            assertUiLanguageApplied(scenario, "היסטוריה", "נקה", "ביפ", View.LAYOUT_DIRECTION_RTL);

            // 3. Verify selection survives Activity recreation
            scenario.recreate();
            assertUiLanguageApplied(scenario, "היסטוריה", "נקה", "ביפ", View.LAYOUT_DIRECTION_RTL);
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
                Context appContext = InstrumentationRegistry.getInstrumentation().getTargetContext();
                waitForCondition(() -> {
                    String persisted = readPersistedAppCompatLocales(appContext);
                    return persisted.contains("application_locales=\"he\"")
                            || persisted.contains("application_locales=\"iw\"");
                }, "Timed out waiting for AppLocalesMetadataHolderService to persist Hebrew locale");
            }

            // 4. Switch to German
            selectUiLanguageFromMenu(scenario, "Deutsch");
            assertUiLanguageApplied(scenario, "Verlauf", "Leeren", "Beep", View.LAYOUT_DIRECTION_LTR);

            // 5. Switch to Dutch
            selectUiLanguageFromMenu(scenario, "Nederlands");
            assertUiLanguageApplied(scenario, "Geschiedenis", "Wissen", "Beep", View.LAYOUT_DIRECTION_LTR);

            // 6. Switch to English
            selectUiLanguageFromMenu(scenario, "English");
            assertUiLanguageApplied(scenario, "History", "Clear", "Beep", View.LAYOUT_DIRECTION_LTR);

            // 7. Reset to System Default and verify per-app locale override is cleared
            openUiLanguageDialog(scenario);
            onView(withText(startsWith("System Default")))
                    .inRoot(isDialog())
                    .perform(click());

            Context appContext = InstrumentationRegistry.getInstrumentation().getTargetContext();
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                waitForCondition(
                        () -> isPlatformApplicationLocaleEmpty(appContext),
                        "Timed out waiting for application locales to reset to System Default"
                );
                assertTrue(isPlatformApplicationLocaleEmpty(appContext));
            } else {
                // On pre-Android 13, wait for AppCompat's in-memory and persisted locales to clear
                // before reopening the picker and verifying System Default is selected.
                waitForCondition(
                        () -> AppCompatDelegate.getApplicationLocales().isEmpty()
                                && !appContext.getFileStreamPath(APPCOMPAT_LOCALES_FILE).exists(),
                        "Timed out waiting for AppCompat application locales to reset to System Default"
                );
                InstrumentationRegistry.getInstrumentation().waitForIdleSync();

                AtomicReference<String> systemDefaultPrefix = new AtomicReference<>();
                waitForCondition(() -> {
                    try {
                        scenario.onActivity(activity ->
                                systemDefaultPrefix.set(activity.getString(R.string.ui_language_system_default))
                        );
                        String prefix = systemDefaultPrefix.get();
                        if (prefix == null || prefix.isEmpty()) {
                            return false;
                        }
                        openUiLanguageDialog(scenario);
                        return true;
                    } catch (NoMatchingViewException | NoMatchingRootException | NoActivityResumedException
                             | IllegalStateException ignored) {
                        return false;
                    }
                }, "Timed out waiting to reopen UI language picker after resetting to System Default");

                onView(withText(startsWith(systemDefaultPrefix.get())))
                        .inRoot(isDialog())
                        .check(matches(isChecked()));
            }
        }
    }

    private static void selectUiLanguageFromMenu(
            @NonNull ActivityScenario<MainActivity> scenario,
            @NonNull String languageDisplayName
    ) {
        openUiLanguageDialog(scenario);
        onView(withText(languageDisplayName))
                .inRoot(isDialog())
                .perform(click());
    }

    private static void openUiLanguageDialog(@NonNull ActivityScenario<MainActivity> scenario) {
        AtomicReference<String> menuTitle = new AtomicReference<>();
        scenario.onActivity(activity ->
                menuTitle.set(activity.getString(R.string.action_select_ui_language))
        );

        // Tap the Toolbar overflow button directly (locale-independent and R8-safe)
        onView(allOf(
                isDescendantOfA(withId(R.id.toolbar)),
                isAssignableFrom(ImageView.class),
                isClickable()
        )).perform(click());

        onView(withText(menuTitle.get()))
                .inRoot(isPlatformPopup())
                .perform(click());
    }

    private static void assertUiLanguageApplied(
            @NonNull ActivityScenario<MainActivity> scenario,
            @NonNull String expectedHistoryText,
            @NonNull String expectedClearText,
            @NonNull String expectedToolbarTitle,
            int expectedLayoutDirection
    ) {
        // LocaleManager / AppCompatDelegate recreation is asynchronous; wait until the recreated
        // Activity renders the expected localized label before running strict assertions.
        waitForCondition(() -> {
            try {
                onView(withId(R.id.button_history)).check(matches(withText(expectedHistoryText)));
                return true;
            } catch (AssertionError | NoMatchingViewException | NoMatchingRootException
                     | NoActivityResumedException ignored) {
                return false;
            }
        }, "Timed out waiting for UI language to update to '" + expectedHistoryText + "'");

        onView(withId(R.id.button_history))
                .check(matches(isDisplayed()))
                .check(matches(withText(expectedHistoryText)));
        onView(withId(R.id.button_clear))
                .check(matches(isDisplayed()))
                .check(matches(withText(expectedClearText)));
        onView(allOf(
                isDescendantOfA(withId(R.id.toolbar)),
                withText(expectedToolbarTitle)
        )).check(matches(isDisplayed()));

        scenario.onActivity(activity ->
                assertEquals(expectedLayoutDirection, activity.getWindow().getDecorView().getLayoutDirection())
        );
    }

    private static void resetApplicationLocales(@NonNull Context appContext) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            InstrumentationRegistry.getInstrumentation().runOnMainSync(() -> {
                LocaleManager localeManager = appContext.getSystemService(LocaleManager.class);
                if (localeManager != null) {
                    localeManager.setApplicationLocales(LocaleList.getEmptyLocaleList());
                }
            });
            waitForCondition(
                    () -> isPlatformApplicationLocaleEmpty(appContext),
                    "Timed out waiting for application locales to clear"
            );
        } else {
            InstrumentationRegistry.getInstrumentation().runOnMainSync(() ->
                    AppCompatDelegate.setApplicationLocales(LocaleListCompat.getEmptyLocaleList())
            );
            waitForCondition(() -> {
                if (appContext.getFileStreamPath(APPCOMPAT_LOCALES_FILE).exists()) {
                    appContext.deleteFile(APPCOMPAT_LOCALES_FILE);
                }
                return AppCompatDelegate.getApplicationLocales().isEmpty()
                        && !appContext.getFileStreamPath(APPCOMPAT_LOCALES_FILE).exists();
            }, "Timed out waiting for AppCompat application locales to clear");
        }
    }

    @NonNull
    private static String readPersistedAppCompatLocales(@NonNull Context appContext) {
        File localesFile = appContext.getFileStreamPath(APPCOMPAT_LOCALES_FILE);
        if (!localesFile.exists()) {
            return "";
        }
        StringBuilder content = new StringBuilder();
        try (BufferedReader reader = new BufferedReader(
                new InputStreamReader(appContext.openFileInput(APPCOMPAT_LOCALES_FILE), StandardCharsets.UTF_8))) {
            String line;
            while ((line = reader.readLine()) != null) {
                content.append(line);
            }
        } catch (IOException ignored) {
            return "";
        }
        return content.toString();
    }

    private static boolean isPlatformApplicationLocaleEmpty(@NonNull Context appContext) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            LocaleManager localeManager = appContext.getSystemService(LocaleManager.class);
            return localeManager == null || localeManager.getApplicationLocales().isEmpty();
        }
        return true;
    }

    private static void waitForCondition(@NonNull BooleanSupplier condition, @NonNull String timeoutMessage) {
        long deadline = SystemClock.uptimeMillis() + UI_UPDATE_TIMEOUT_MS;
        while (SystemClock.uptimeMillis() < deadline) {
            if (condition.getAsBoolean()) {
                return;
            }
            SystemClock.sleep(POLL_INTERVAL_MS);
        }
        if (!condition.getAsBoolean()) {
            throw new AssertionError(timeoutMessage);
        }
    }
}
