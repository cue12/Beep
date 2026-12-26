package il.co.bensavit.beep.utils;

import android.app.LocaleManager;
import android.content.Context;
import android.content.res.Resources;
import android.os.Build;
import android.os.LocaleList;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.appcompat.app.AppCompatDelegate;
import androidx.core.os.LocaleListCompat;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

import il.co.bensavit.beep.R;

/**
 * Utility class encapsulating application UI locale configuration and runtime language updates.
 *
 * <p>Single Responsibility (SRP): Manages discovery of supported resource languages, translation of locale tags
 * to human-readable display names, and delegation of locale changes to Android 13+ {@link LocaleManager}
 * or {@link AppCompatDelegate#setApplicationLocales(LocaleListCompat)} on earlier API levels.</p>
 */
public final class AppLocaleManager {

    public static final String TAG_SYSTEM_DEFAULT = "system";
    public static final String TAG_ENGLISH = "en";
    public static final String TAG_SPANISH = "es";
    public static final String TAG_HEBREW = "he";
    public static final String TAG_GERMAN = "de";
    public static final String TAG_DUTCH = "nl";

    private AppLocaleManager() {
        // Utility class
    }

    /**
     * Value class representing a selectable UI language option.
     */
    public static final class AppLocale {
        private final String tag;
        private final String displayName;
        private final boolean systemDefault;

        public AppLocale(@NonNull String tag, @NonNull String displayName, boolean systemDefault) {
            this.tag = tag;
            this.displayName = displayName;
            this.systemDefault = systemDefault;
        }

        @NonNull
        public String getTag() {
            return tag;
        }

        @NonNull
        public String getDisplayName() {
            return displayName;
        }

        public boolean isSystemDefault() {
            return systemDefault;
        }

        @Override
        public boolean equals(Object o) {
            if (this == o) return true;
            if (o == null || getClass() != o.getClass()) return false;
            AppLocale appLocale = (AppLocale) o;
            return tag.equals(appLocale.tag);
        }

        @Override
        public int hashCode() {
            return tag.hashCode();
        }
    }

    /**
     * Returns the list of UI languages supported by the application resources.
     * Includes system default with contextual description of current system language.
     */
    @NonNull
    public static List<AppLocale> getSupportedLocales(@NonNull Context context) {
        List<AppLocale> locales = new ArrayList<>();

        // Option 1: System Default with contextual language description
        String systemDefaultBaseLabel = context.getString(R.string.ui_language_system_default);
        String systemLanguageName = getSystemDefaultLocaleDisplayName(context);
        String systemDefaultLabel = systemLanguageName != null && !systemLanguageName.isEmpty()
                ? systemDefaultBaseLabel + " (" + systemLanguageName + ")"
                : systemDefaultBaseLabel;
        locales.add(new AppLocale(TAG_SYSTEM_DEFAULT, systemDefaultLabel, true));

        // Option 2: English
        locales.add(new AppLocale(TAG_ENGLISH, getLocaleDisplayName(TAG_ENGLISH), false));

        // Option 3: Spanish
        locales.add(new AppLocale(TAG_SPANISH, getLocaleDisplayName(TAG_SPANISH), false));

        // Option 4: Hebrew
        locales.add(new AppLocale(TAG_HEBREW, getLocaleDisplayName(TAG_HEBREW), false));

        // Option 5: German
        locales.add(new AppLocale(TAG_GERMAN, getLocaleDisplayName(TAG_GERMAN), false));

        // Option 6: Dutch
        locales.add(new AppLocale(TAG_DUTCH, getLocaleDisplayName(TAG_DUTCH), false));

        return locales;
    }

    /**
     * Returns the native display name of the current device system locale, independent of per-app overrides.
     */
    @Nullable
    private static String getSystemDefaultLocaleDisplayName(@Nullable Context context) {
        try {
            Locale systemLocale = resolveSystemDefaultLocale(context);
            String name = systemLocale.getDisplayLanguage(systemLocale);
            if (name != null && !name.isEmpty()) {
                int firstCodePoint = name.codePointAt(0);
                return new String(Character.toChars(firstCodePoint)).toUpperCase(systemLocale) + name.substring(Character.charCount(firstCodePoint));
            }
        } catch (Throwable ignored) {
            // Fall back to null if the system locale display name cannot be resolved.
        }
        return null;
    }

    @NonNull
    private static Locale resolveSystemDefaultLocale(@Nullable Context context) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && context != null) {
            LocaleManager localeManager = context.getSystemService(LocaleManager.class);
            if (localeManager != null) {
                LocaleList systemLocales = localeManager.getSystemLocales();
                if (!systemLocales.isEmpty()) {
                    Locale primary = systemLocales.get(0);
                    if (primary != null) {
                        return primary;
                    }
                }
            }
        }
        Resources systemResources = Resources.getSystem();
        if (systemResources != null) {
            LocaleList systemLocales = systemResources.getConfiguration().getLocales();
            if (!systemLocales.isEmpty()) {
                Locale primary = systemLocales.get(0);
                if (primary != null) {
                    return primary;
                }
            }
        }
        return Locale.getDefault();
    }

    /**
     * Translates a BCP-47 language tag into its native display name (e.g. "English", "Español", "עברית").
     */
    @NonNull
    private static String getLocaleDisplayName(@NonNull String languageTag) {
        try {
            Locale locale = Locale.forLanguageTag(normalizeLanguageTag(languageTag));
            String name = locale.getDisplayLanguage(locale);
            if (name != null && !name.isEmpty()) {
                int firstCodePoint = name.codePointAt(0);
                return new String(Character.toChars(firstCodePoint)).toUpperCase(locale) + name.substring(Character.charCount(firstCodePoint));
            }
        } catch (Throwable ignored) {
            // Fall back to the raw language tag if locale formatting fails.
        }
        return languageTag;
    }

    /**
     * Normalizes language tags, mapping legacy ISO codes like "iw" to BCP-47 standard "he" while preserving sub-tags.
     */
    @NonNull
    public static String normalizeLanguageTag(@Nullable String tag) {
        if (tag == null || tag.trim().isEmpty() || TAG_SYSTEM_DEFAULT.equalsIgnoreCase(tag)) {
            return TAG_SYSTEM_DEFAULT;
        }
        String normalized = tag.trim().replace('_', '-');
        String[] parts = normalized.split("-");
        String lang = parts[0].toLowerCase(Locale.ROOT);
        if ("iw".equalsIgnoreCase(lang)) {
            parts[0] = TAG_HEBREW;
        } else if ("in".equalsIgnoreCase(lang)) {
            parts[0] = "id";
        } else if ("ji".equalsIgnoreCase(lang)) {
            parts[0] = "yi";
        } else {
            parts[0] = lang;
        }
        return String.join("-", parts);
    }

    /**
     * Returns the normalized primary language tag suitable for matching against supported picker options
     * (e.g. "he-IL" or "iw_IL" -> "he", "en-US" -> "en", null/"system" -> "system").
     */
    @NonNull
    public static String resolvePrimaryLanguageTag(@Nullable String tag) {
        String normalized = normalizeLanguageTag(tag);
        if (TAG_SYSTEM_DEFAULT.equalsIgnoreCase(normalized)) {
            return TAG_SYSTEM_DEFAULT;
        }
        int dashIndex = normalized.indexOf('-');
        String primary = dashIndex > 0 ? normalized.substring(0, dashIndex) : normalized;
        return primary.toLowerCase(Locale.ROOT);
    }

    /**
     * Returns {@code true} if {@code candidateTag} represents the same selectable language option
     * as {@code currentTag}, ignoring region/script subtags and legacy ISO aliases.
     */
    public static boolean matchesSelectableOption(@Nullable String candidateTag, @Nullable String currentTag) {
        return resolvePrimaryLanguageTag(candidateTag).equalsIgnoreCase(resolvePrimaryLanguageTag(currentTag));
    }

    /**
     * Applies the selected UI language tag to the application using AppCompatDelegate.
     *
     * @param languageTag Language tag ("system", "en", "es", "he", "de", "nl").
     */
    public static void applyLocale(@Nullable String languageTag) {
        applyLocale(null, languageTag);
    }

    /**
     * Applies the selected UI language tag to the application.
     * Uses Android 13+ {@link LocaleManager} directly when a {@link Context} is provided to avoid
     * depending on {@link AppCompatDelegate}'s active delegate list, and falls back to
     * {@link AppCompatDelegate#setApplicationLocales(LocaleListCompat)} on earlier API levels.
     *
     * @param context     Application or Activity context.
     * @param languageTag Language tag ("system", "en", "es", "he", "de", "nl").
     */
    public static void applyLocale(@Nullable Context context, @Nullable String languageTag) {
        String normalizedTag = normalizeLanguageTag(languageTag);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && context != null) {
            LocaleManager localeManager = context.getSystemService(LocaleManager.class);
            if (localeManager != null) {
                LocaleList targetLocales = TAG_SYSTEM_DEFAULT.equalsIgnoreCase(normalizedTag)
                        ? LocaleList.getEmptyLocaleList()
                        : LocaleList.forLanguageTags(normalizedTag);
                localeManager.setApplicationLocales(targetLocales);
                return;
            }
        }
        if (TAG_SYSTEM_DEFAULT.equalsIgnoreCase(normalizedTag)) {
            // Empty LocaleListCompat tells AppCompatDelegate to follow device system locale
            AppCompatDelegate.setApplicationLocales(LocaleListCompat.getEmptyLocaleList());
        } else {
            AppCompatDelegate.setApplicationLocales(LocaleListCompat.forLanguageTags(normalizedTag));
        }
    }

    /**
     * Returns the current application language tag set in AppCompatDelegate.
     * Returns "system" if set to system default.
     */
    @NonNull
    public static String getCurrentLocaleTag() {
        return getCurrentLocaleTag(null);
    }

    /**
     * Returns the current application language tag.
     * Uses Android 13+ {@link LocaleManager} directly when a {@link Context} is provided so
     * reads work reliably even before any Activity is created.
     * Returns "system" if set to system default.
     */
    @NonNull
    public static String getCurrentLocaleTag(@Nullable Context context) {
        LocaleListCompat locales = resolveApplicationLocales(context);
        if (locales.isEmpty()) {
            return TAG_SYSTEM_DEFAULT;
        }
        Locale primary = locales.get(0);
        if (primary == null) {
            return TAG_SYSTEM_DEFAULT;
        }
        String tag = primary.toLanguageTag();
        if (tag.isEmpty() || "und".equalsIgnoreCase(tag)) {
            return TAG_SYSTEM_DEFAULT;
        }
        return normalizeLanguageTag(tag);
    }

    @NonNull
    private static LocaleListCompat resolveApplicationLocales(@Nullable Context context) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && context != null) {
            LocaleManager localeManager = context.getSystemService(LocaleManager.class);
            if (localeManager != null) {
                return LocaleListCompat.wrap(localeManager.getApplicationLocales());
            }
        }
        return AppCompatDelegate.getApplicationLocales();
    }
}
