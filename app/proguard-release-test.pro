# ProGuard rules used ONLY by the `releaseTest` build type when running
# instrumented tests against an R8-minified + resource-shrunk APK.
#
# AGP excludes libraries present on the app classpath from the androidTest APK,
# assuming the app APK provides them. Keeping ONLY the specific shared runtime
# types referenced by AndroidJUnitRunner / ActivityScenario / Espresso prevents
# ClassNotFoundException and NoSuchMethodError while preserving R8 parity with
# the production `release` APK across `il.co.bensavit.beep.**`, `androidx.lifecycle.**`,
# and `com.google.common.**`.

# Referenced by androidx.test.platform.tracing / AndroidJUnitRunner
-keep class androidx.tracing.Trace { *; }

# Referenced by ActivityScenario lifecycle state transitions
-keep class androidx.lifecycle.Lifecycle$State { *; }

# Referenced by Espresso / androidx.test async ListenableFuture adapters
-keep class com.google.common.util.concurrent.ListenableFuture { *; }
-keep class androidx.concurrent.futures.CallbackToFutureAdapter { *; }
-keep class androidx.concurrent.futures.CallbackToFutureAdapter$Completer { *; }
-keep class androidx.concurrent.futures.CallbackToFutureAdapter$Resolver { *; }
-keep class androidx.concurrent.futures.SuspendToFutureAdapter { *; }

# Referenced by Kotlin-compiled androidx.test / Espresso classes deduplicated against app classpath
# Kept at package scope for test-runner upgrade resilience while keeping androidx.lifecycle,
# androidx.tracing, androidx.concurrent.futures, com.google.common, and app code granular.
-keep class kotlin.** { *; }
-keep class kotlinx.coroutines.** { *; }

# Keep only the specific R fields referenced by AppUiLanguageInstrumentedTest
# (R8 inlines and removes R$id / R$string classes in minified builds).
-keep class il.co.bensavit.beep.R$id {
    public static int toolbar;
    public static int button_history;
    public static int button_clear;
}
-keep class il.co.bensavit.beep.R$string {
    public static int app_name;
    public static int button_history;
    public static int button_clear;
    public static int action_select_ui_language;
    public static int ui_language_system_default;
}

# Keep AppCompat APIs used by AppUiLanguageInstrumentedTest
-keep class androidx.appcompat.app.AppCompatDelegate {
    public static void setApplicationLocales(androidx.core.os.LocaleListCompat);
    public static androidx.core.os.LocaleListCompat getApplicationLocales();
}
-keep class androidx.appcompat.widget.Toolbar {
    public void dismissPopupMenus();
}
-keep class androidx.core.os.LocaleListCompat {
    public static androidx.core.os.LocaleListCompat getEmptyLocaleList();
    public boolean isEmpty();
    public java.lang.String toLanguageTags();
}
