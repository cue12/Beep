# ProGuard rules used ONLY by the `releaseTest` build type when running
# instrumented tests against an R8-minified + resource-shrunk APK.
#
# AGP excludes libraries present on the app classpath from the androidTest APK,
# assuming the app APK provides them. Keeping these shared runtime libraries
# prevents ClassNotFoundException in AndroidJUnitRunner / Espresso while still
# running full R8 minification and resource shrinking on `il.co.bensavit.beep.**`
# and leaving the production `release` APK untouched.
-keep class androidx.tracing.** { *; }
-keep class androidx.concurrent.** { *; }
-keep class androidx.lifecycle.** { *; }
-keep class kotlin.** { *; }
-keep class kotlinx.** { *; }
-keep class com.google.common.** { *; }

# Keep only the specific R fields referenced by AppUiLanguageInstrumentedTest
# (R8 inlines and removes R$id / R$string classes in minified builds).
-keep class il.co.bensavit.beep.R$id {
    public static int toolbar;
    public static int button_history;
    public static int button_clear;
}
-keep class il.co.bensavit.beep.R$string {
    public static int action_select_ui_language;
    public static int ui_language_system_default;
}

# Keep AppCompat per-app locale APIs used by AppUiLanguageInstrumentedTest on API < 33
-keep class androidx.appcompat.app.AppCompatDelegate {
    public static void setApplicationLocales(androidx.core.os.LocaleListCompat);
    public static androidx.core.os.LocaleListCompat getApplicationLocales();
}
-keep class androidx.core.os.LocaleListCompat {
    public static androidx.core.os.LocaleListCompat getEmptyLocaleList();
    public boolean isEmpty();
}
