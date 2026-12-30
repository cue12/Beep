package il.co.bensavit.beep;

import android.app.LocaleManager;
import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Rect;
import android.os.Build;
import android.os.LocaleList;
import android.os.SystemClock;
import android.view.View;
import android.widget.CheckedTextView;
import android.widget.ImageButton;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.appcompat.app.AppCompatDelegate;
import androidx.core.os.LocaleListCompat;
import androidx.test.core.app.ActivityScenario;
import androidx.test.espresso.NoActivityResumedException;
import androidx.test.espresso.NoMatchingRootException;
import androidx.test.espresso.NoMatchingViewException;
import androidx.test.espresso.PerformException;
import androidx.test.espresso.UiController;
import androidx.test.espresso.ViewAction;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;

import org.hamcrest.Matcher;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;

import java.io.BufferedReader;
import java.io.File;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BooleanSupplier;

import static androidx.test.espresso.Espresso.onView;
import static androidx.test.espresso.action.ViewActions.click;
import static androidx.test.espresso.assertion.ViewAssertions.matches;
import static androidx.test.espresso.matcher.ViewMatchers.isAssignableFrom;
import static androidx.test.espresso.matcher.ViewMatchers.isChecked;
import static androidx.test.espresso.matcher.ViewMatchers.isClickable;
import static androidx.test.espresso.matcher.ViewMatchers.isDescendantOfA;
import static androidx.test.espresso.matcher.ViewMatchers.isDisplayed;
import static androidx.test.espresso.matcher.ViewMatchers.withEffectiveVisibility;
import static androidx.test.espresso.matcher.ViewMatchers.Visibility;
import static androidx.test.espresso.matcher.ViewMatchers.withId;
import static androidx.test.espresso.matcher.ViewMatchers.withText;
import static org.hamcrest.Matchers.allOf;
import static org.hamcrest.Matchers.startsWith;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

/**
 * End-to-end instrumented test verifying that selecting each "App language" option from the
 * unified Settings Hub actually updates the rendered UI strings, toolbar title, and RTL/LTR layout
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

    private boolean capturedTutorialShownPref;
    private boolean hadTutorialShownPref;
    private boolean previousTutorialShownValue;

    @Before
    public void setUp() {
        Context appContext = InstrumentationRegistry.getInstrumentation().getTargetContext();
        SharedPreferences prefs = appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
        hadTutorialShownPref = prefs.contains(KEY_TUTORIAL_SHOWN);
        previousTutorialShownValue = prefs.getBoolean(KEY_TUTORIAL_SHOWN, false);
        capturedTutorialShownPref = true;
        assertTrue(prefs.edit().putBoolean(KEY_TUTORIAL_SHOWN, true).commit());
        resetApplicationLocalesWithoutActivity(appContext);
    }

    @After
    public void tearDown() {
        Context appContext = InstrumentationRegistry.getInstrumentation().getTargetContext();
        Throwable primaryFailure = null;
        try {
            resetApplicationLocalesWithoutActivity(appContext);
        } catch (Throwable t) {
            primaryFailure = t;
        }
        if (capturedTutorialShownPref) {
            boolean committed = false;
            Throwable cleanupFailure = null;
            try {
                SharedPreferences prefs = appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
                SharedPreferences.Editor editor = prefs.edit();
                if (hadTutorialShownPref) {
                    editor.putBoolean(KEY_TUTORIAL_SHOWN, previousTutorialShownValue);
                } else {
                    editor.remove(KEY_TUTORIAL_SHOWN);
                }
                committed = editor.commit();
            } catch (Throwable t) {
                cleanupFailure = t;
            }
            if (cleanupFailure == null && !committed) {
                cleanupFailure = new AssertionError("Failed to restore tutorial_shown preference");
            }
            if (cleanupFailure != null) {
                if (primaryFailure != null) {
                    primaryFailure.addSuppressed(cleanupFailure);
                } else {
                    primaryFailure = cleanupFailure;
                }
            }
        }
        if (primaryFailure != null) {
            if (primaryFailure instanceof RuntimeException) {
                throw (RuntimeException) primaryFailure;
            }
            if (primaryFailure instanceof Error) {
                throw (Error) primaryFailure;
            }
            throw new AssertionError("Tear down failed", primaryFailure);
        }
    }

    @FunctionalInterface
    private interface LocaleResetGuard extends AutoCloseable {
        @Override
        void close();
    }

    @Test
    public void selectingEachUiLanguage_updatesRenderedUiLayoutDirectionAndPersists() {
        Context appContext = InstrumentationRegistry.getInstrumentation().getTargetContext();
        // Declare LocaleResetGuard after ActivityScenario so try-with-resources resets locales
        // while MainActivity is still attached and preserves any primary test failure via addSuppressed.
        try (ActivityScenario<MainActivity> scenario = ActivityScenario.launch(MainActivity.class);
             LocaleResetGuard ignored = () -> resetApplicationLocalesWithActiveActivity(appContext)) {
            // Capture the device's initial System Default UI state so Step 7 can verify true reversion.
            AtomicReference<String> initialHistoryText = new AtomicReference<>();
            AtomicReference<String> initialClearText = new AtomicReference<>();
            AtomicReference<String> initialToolbarTitle = new AtomicReference<>();
            AtomicInteger initialLayoutDirection = new AtomicInteger();
            scenario.onActivity(activity -> {
                initialHistoryText.set(activity.getString(R.string.button_history));
                initialClearText.set(activity.getString(R.string.button_clear));
                initialToolbarTitle.set(activity.getString(R.string.app_name));
                initialLayoutDirection.set(activity.getWindow().getDecorView().getLayoutDirection());
            });

            if ("Historial".equals(initialHistoryText.get())) {
                // Avoid a no-op text transition on Spanish-locale devices so Step 1 waits for recreation.
                selectUiLanguageFromSettings("English");
                assertUiLanguageApplied(
                        scenario, appContext, "en", "History", "Clear", "Beep", View.LAYOUT_DIRECTION_LTR);

                selectUiLanguageFromSettings("Español");
                assertUiLanguageApplied(
                        scenario, appContext, "es", "Historial", "Limpiar", "Beep", View.LAYOUT_DIRECTION_LTR);
            } else {
                // 1. Switch to Spanish
                selectUiLanguageFromSettings("Español");
                assertUiLanguageApplied(
                        scenario, appContext, "es", "Historial", "Limpiar", "Beep", View.LAYOUT_DIRECTION_LTR);

                // 2. Switch to English
                selectUiLanguageFromSettings("English");
                assertUiLanguageApplied(
                        scenario, appContext, "en", "History", "Clear", "Beep", View.LAYOUT_DIRECTION_LTR);
            }

            // 3. Switch to German
            selectUiLanguageFromSettings("Deutsch");
            assertUiLanguageApplied(
                    scenario, appContext, "de", "Verlauf", "Leeren", "Beep", View.LAYOUT_DIRECTION_LTR);

            // 4. Switch to Dutch
            selectUiLanguageFromSettings("Nederlands");
            assertUiLanguageApplied(
                    scenario, appContext, "nl", "Geschiedenis", "Wissen", "Beep", View.LAYOUT_DIRECTION_LTR);

            // 5. Switch to Hebrew (verifies values-iw mapping, localized app_name, and RTL)
            selectUiLanguageFromSettings("עברית");
            assertUiLanguageApplied(
                    scenario, appContext, "he", "היסטוריה", "נקה", "ביפ", View.LAYOUT_DIRECTION_RTL);

            // 6. Verify selection survives Activity recreation and persists
            scenario.recreate();
            assertUiLanguageApplied(
                    scenario, appContext, "he", "היסטוריה", "נקה", "ביפ", View.LAYOUT_DIRECTION_RTL);
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
                waitForCondition(() -> {
                    String persisted = readPersistedAppCompatLocales(appContext);
                    return persisted.contains("application_locales=\"he\"")
                            || persisted.contains("application_locales=\"iw\"");
                }, "Timed out waiting for AppLocalesMetadataHolderService to persist Hebrew locale");
            }

            // Ensure Step 7 resets from a language different from the device's system default
            // so resetting to System Default exercises an observable UI and/or direction change.
            if ("היסטוריה".equals(initialHistoryText.get())) {
                selectUiLanguageFromSettings("English");
                assertUiLanguageApplied(
                        scenario, appContext, "en", "History", "Clear", "Beep", View.LAYOUT_DIRECTION_LTR);
            }

            // 7. Reset to System Default and verify per-app locale override clears and UI reverts
            AtomicReference<String> currentSystemDefaultLabel = new AtomicReference<>();
            scenario.onActivity(activity ->
                    currentSystemDefaultLabel.set(activity.getString(R.string.ui_language_system_default))
            );
            openUiLanguageDialog();
            onView(allOf(
                    isAssignableFrom(CheckedTextView.class),
                    withText(startsWith(currentSystemDefaultLabel.get()))
            )).perform(click());

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                waitForCondition(
                        () -> isPlatformApplicationLocaleEmpty(appContext),
                        "Timed out waiting for application locales to reset to System Default"
                );
            } else {
                waitForCondition(
                        () -> AppCompatDelegate.getApplicationLocales().isEmpty()
                                && !appContext.getFileStreamPath(APPCOMPAT_LOCALES_FILE).exists(),
                        "Timed out waiting for AppCompat application locales to reset to System Default"
                );
            }

            closeSettingsHubIfOpen();

            assertUiLanguageApplied(
                    scenario,
                    appContext,
                    null,
                    initialHistoryText.get(),
                    initialClearText.get(),
                    initialToolbarTitle.get(),
                    initialLayoutDirection.get()
            );

            // Reopen picker on all API levels and verify System Default is checked
            openUiLanguageDialog();
            AtomicReference<String> systemDefaultPrefix = new AtomicReference<>();
            scenario.onActivity(activity ->
                    systemDefaultPrefix.set(activity.getString(R.string.ui_language_system_default))
            );
            onView(allOf(
                    isAssignableFrom(CheckedTextView.class),
                    withText(startsWith(systemDefaultPrefix.get()))
            )).check(matches(isChecked()));
        }
    }

    private static void selectUiLanguageFromSettings(@NonNull String languageDisplayName) {
        openUiLanguageDialog();
        onView(allOf(
                isAssignableFrom(CheckedTextView.class),
                withText(languageDisplayName)
        )).perform(click());
        closeSettingsHubIfOpen();
    }

    private static void openUiLanguageDialog() {
        waitForCondition(() -> {
            try {
                onView(allOf(
                        isAssignableFrom(CheckedTextView.class),
                        withText("English")
                )).check(matches(isDisplayed()));
                return true;
            } catch (AssertionError | NoMatchingViewException | NoMatchingRootException
                     | NoActivityResumedException | IllegalStateException ignored) {
                // App language picker dialog is not open yet.
            }
            try {
                // Open the unified Settings Hub via the Settings toolbar action if not already open.
                try {
                    onView(withId(R.id.action_settings)).perform(click());
                } catch (NoMatchingViewException | NoMatchingRootException | PerformException ignored) {
                    // Settings Hub may already be open on screen.
                }

                onView(withId(R.id.row_app_language))
                        .perform(scrollNestedTo(), click());
                return false;
            } catch (NoMatchingViewException | NoMatchingRootException | NoActivityResumedException
                     | PerformException | IllegalStateException ignored) {
                return false;
            }
        }, "Timed out waiting to open App language picker dialog");
    }

    private static void closeSettingsHubIfOpen() {
        waitForCondition(() -> {
            try {
                // Check if MainActivity is already visible at top level.
                onView(withId(R.id.button_history)).check(matches(isDisplayed()));
                return true;
            } catch (AssertionError | NoMatchingViewException | NoMatchingRootException
                     | NoActivityResumedException | IllegalStateException ignored) {
                // Settings Hub is likely covering MainActivity; tap its toolbar Back button.
            }
            try {
                onView(allOf(
                        isDescendantOfA(withId(R.id.toolbar_settings)),
                        isAssignableFrom(ImageButton.class),
                        isClickable(),
                        isDisplayed()
                )).perform(click());
                return false;
            } catch (NoMatchingViewException | NoMatchingRootException | NoActivityResumedException
                     | PerformException | IllegalStateException ignored) {
                return false;
            }
        }, "Timed out waiting to return from Settings Hub to MainActivity");
    }

    @NonNull
    private static ViewAction scrollNestedTo() {
        return new ViewAction() {
            @Override
            public Matcher<View> getConstraints() {
                return withEffectiveVisibility(Visibility.VISIBLE);
            }

            @Override
            public String getDescription() {
                return "scroll view into visibility inside NestedScrollView";
            }

            @Override
            public void perform(UiController uiController, View view) {
                Rect rect = new Rect(0, 0, view.getWidth(), view.getHeight());
                view.requestRectangleOnScreen(rect, true);
                uiController.loopMainThreadUntilIdle();
            }
        };
    }

    private static void assertUiLanguageApplied(
            @NonNull ActivityScenario<MainActivity> scenario,
            @NonNull Context appContext,
            @Nullable String expectedLanguageTag,
            @NonNull String expectedHistoryText,
            @NonNull String expectedClearText,
            @NonNull String expectedToolbarTitle,
            int expectedLayoutDirection
    ) {
        // LocaleManager / AppCompatDelegate recreation is asynchronous; wait until BOTH the
        // per-app locale API reports the expected language tag AND the recreated Activity
        // renders the expected localized label and layout direction before running strict checks.
        waitForCondition(() -> {
            if (!hasExpectedApplicationLocale(appContext, expectedLanguageTag)) {
                return false;
            }
            try {
                onView(withId(R.id.button_history)).check(matches(withText(expectedHistoryText)));
                AtomicInteger actualDirection = new AtomicInteger(-1);
                try {
                    scenario.onActivity(activity ->
                            actualDirection.set(activity.getWindow().getDecorView().getLayoutDirection())
                    );
                } catch (IllegalStateException | NullPointerException ignored) {
                    return false;
                }
                return actualDirection.get() == expectedLayoutDirection;
            } catch (AssertionError | NoMatchingViewException | NoMatchingRootException
                     | NoActivityResumedException | PerformException | IllegalStateException ignored) {
                return false;
            }
        }, "Timed out waiting for UI language to update to '" + expectedHistoryText + "'");

        InstrumentationRegistry.getInstrumentation().waitForIdleSync();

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

    private static boolean hasExpectedApplicationLocale(
            @NonNull Context appContext,
            @Nullable String expectedLanguageTag
    ) {
        if (expectedLanguageTag == null) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                return isPlatformApplicationLocaleEmpty(appContext);
            }
            return AppCompatDelegate.getApplicationLocales().isEmpty();
        }
        String activeTags;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            LocaleManager localeManager = appContext.getSystemService(LocaleManager.class);
            if (localeManager == null) {
                return false;
            }
            activeTags = localeManager.getApplicationLocales().toLanguageTags();
        } else {
            activeTags = AppCompatDelegate.getApplicationLocales().toLanguageTags();
        }
        return matchesPrimaryLanguageTag(activeTags, expectedLanguageTag);
    }

    private static boolean matchesPrimaryLanguageTag(
            @Nullable String activeTags,
            @NonNull String expectedPrimaryTag
    ) {
        if (activeTags == null || activeTags.trim().isEmpty()) {
            return false;
        }
        int commaIndex = activeTags.indexOf(',');
        String firstTag = (commaIndex >= 0 ? activeTags.substring(0, commaIndex) : activeTags)
                .trim()
                .replace('_', '-');
        int dashIndex = firstTag.indexOf('-');
        String primary = (dashIndex > 0 ? firstTag.substring(0, dashIndex) : firstTag)
                .toLowerCase(Locale.ROOT);
        if ("iw".equals(primary)) {
            primary = "he";
        }
        String normalizedExpected = expectedPrimaryTag.toLowerCase(Locale.ROOT);
        if ("iw".equals(normalizedExpected)) {
            normalizedExpected = "he";
        }
        return normalizedExpected.equals(primary);
    }

    private static void resetApplicationLocalesWithActiveActivity(@NonNull Context appContext) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            resetPlatformApplicationLocales(appContext);
        } else {
            InstrumentationRegistry.getInstrumentation().runOnMainSync(() ->
                    AppCompatDelegate.setApplicationLocales(LocaleListCompat.getEmptyLocaleList())
            );
            waitForCondition(
                    () -> AppCompatDelegate.getApplicationLocales().isEmpty()
                            && !appContext.getFileStreamPath(APPCOMPAT_LOCALES_FILE).exists(),
                    "Timed out waiting for AppCompatDelegate to clear persisted application locales"
            );
        }
    }

    private static void resetApplicationLocalesWithoutActivity(@NonNull Context appContext) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            resetPlatformApplicationLocales(appContext);
        } else {
            InstrumentationRegistry.getInstrumentation().runOnMainSync(() ->
                    AppCompatDelegate.setApplicationLocales(LocaleListCompat.getEmptyLocaleList())
            );
            File localesFile = appContext.getFileStreamPath(APPCOMPAT_LOCALES_FILE);
            waitForCondition(() -> {
                if (localesFile.exists()) {
                    assertTrue(
                            "Failed to delete stale AppCompat locales file",
                            appContext.deleteFile(APPCOMPAT_LOCALES_FILE) || !localesFile.exists()
                    );
                }
                return AppCompatDelegate.getApplicationLocales().isEmpty()
                        && !localesFile.exists();
            }, "Timed out waiting for AppCompat application locales to clear");
        }
    }

    private static void resetPlatformApplicationLocales(@NonNull Context appContext) {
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
            return localeManager != null && localeManager.getApplicationLocales().isEmpty();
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
