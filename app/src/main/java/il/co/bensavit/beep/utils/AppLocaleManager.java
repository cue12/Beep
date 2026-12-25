package il.co.bensavit.beep.utils;

import android.content.Context;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.appcompat.app.AppCompatDelegate;
import androidx.core.os.LocaleListCompat;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

import il.co.bensavit.beep.R;

/**
 * Utility class encapsulating application UI locale configuration and AppCompat runtime language updates.
 *
 * <p>Single Responsibility (SRP): Manages discovery of supported resource languages, translation of locale tags
 * to human-readable display names, and delegation of locale changes to {@link AppCompatDelegate#setApplicationLocales(LocaleListCompat)}.</p>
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
        String systemLanguageName = getSystemDefaultLocaleDisplayName();
        String systemDefaultLabel = systemLanguageName != null && !systemLanguageName.isEmpty()
                ? systemDefaultBaseLabel + " (" + systemLanguageName + ")"
                : systemDefaultBaseLabel;
        locales.add(new AppLocale(TAG_SYSTEM_DEFAULT, systemDefaultLabel, true));

        // Option 2: English
        locales.add(new AppLocale(TAG_ENGLISH, getLocaleDisplayName("en"), false));

        // Option 3: Spanish
        locales.add(new AppLocale(TAG_SPANISH, getLocaleDisplayName("es"), false));

        // Option 4: Hebrew
        locales.add(new AppLocale(TAG_HEBREW, getLocaleDisplayName("he"), false));

        // Option 5: German
        locales.add(new AppLocale(TAG_GERMAN, getLocaleDisplayName(TAG_GERMAN), false));

        // Option 6: Dutch
        locales.add(new AppLocale(TAG_DUTCH, getLocaleDisplayName(TAG_DUTCH), false));

        return locales;
    }

    /**
     * Returns the native display name of the current system default locale.
     */
    @Nullable
    private static String getSystemDefaultLocaleDisplayName() {
        try {
            Locale systemLocale = Locale.getDefault();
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
        String normalized = tag.replace('_', '-');
        String[] parts = normalized.split("-");
        String lang = parts[0].toLowerCase(Locale.ROOT);
        if ("iw".equalsIgnoreCase(lang)) {
            parts[0] = TAG_HEBREW;
        } else if ("in".equalsIgnoreCase(lang)) {
            parts[0] = "id";
        } else if ("ji".equalsIgnoreCase(lang)) {
            parts[0] = "yi";
        }
        return String.join("-", parts);
    }

    /**
     * Applies the selected UI language tag to the application using AppCompatDelegate.
     *
     * @param languageTag Language tag ("system", "en", "es", "he", "de", "nl").
     */
    public static void applyLocale(@Nullable String languageTag) {
        String normalizedTag = normalizeLanguageTag(languageTag);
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
        LocaleListCompat locales = AppCompatDelegate.getApplicationLocales();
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
}
