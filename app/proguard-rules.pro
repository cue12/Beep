# Add project specific ProGuard rules here.
# You can control the set of files used in this configuration using the
# proguardFiles setting in build.gradle.
#
# For more details, see
#   http://developer.android.com/guide/developing/tools/proguard.html

# Keep the entire package used for Whisper JNI interactions
-keep class com.whispercpp.java.whisper.** { *; }

# WhisperToken is instantiated from native code (jni.c: FindClass + GetMethodID "<init>"), so R8 must keep its name and constructor
-keep class il.co.bensavit.beep.bean.WhisperToken { <init>(...); }

# General rule to keep names of any native methods and the classes containing them
-keepclasseswithmembernames,includedescriptorclasses class * {
    native <methods>;
}

# Add any project specific keep rules here:

# If your project uses WebView with JS, uncomment the following
# and specify the fully qualified class name to the JavaScript interface
# class:
#-keepclassmembers class fqcn.of.javascript.interface.for.webview {
#   public *;
#}

# Preserve line number information and source file attributes for crash reporting stack traces
-keepattributes SourceFile,LineNumberTable
-renamesourcefileattribute SourceFile

# Preserve timeout and HTTP/2 transport exception class names matched via Class.getName() / logged by simple name
-keepnames class io.ktor.client.plugins.HttpRequestTimeoutException
-keepnames class io.ktor.client.network.sockets.ConnectTimeoutException
-keepnames class kotlinx.coroutines.TimeoutCancellationException
-keepnames class com.google.ai.client.generativeai.common.RequestTimeoutException
-keepnames class okhttp3.internal.connection.RouteException
-keepnames class okhttp3.internal.http2.StreamResetException
-keepnames class okhttp3.internal.http2.ConnectionShutdownException