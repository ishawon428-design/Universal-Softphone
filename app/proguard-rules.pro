# Add project specific ProGuard rules here.
# You can control the set of applied configuration files using the
# proguardFiles setting in build.gradle.
#
# For more details, see
#   http://developer.android.com/guide/developing/tools/proguard.html

# If your project uses WebView with JS, uncomment the following
# and specify the fully qualified class name to the JavaScript interface
# class:
#-keepclassmembers class fqcn.of.javascript.interface.for.webview {
#   public *;
#}

# Preserve stack trace line numbers for sanitized local CrashGuard diagnostics
-keepattributes SourceFile,LineNumberTable

# Keep BuildConfig identity constants
-keep class com.example.BuildConfig { *; }

# Keep Room database, entities, and generated implementations
-keep class * extends androidx.room.RoomDatabase
-keep @androidx.room.Entity class *
-keep class com.example.core.data.** { *; }

# Keep Android manifest components & AppWidgetProvider
-keep public class com.example.widget.SoftphoneQuickWidgetProvider
-keep public class com.example.notifications.**
-keep public class com.example.sip.SoftphoneConnectionService

# Keep OkHttp / Kotlin coroutines annotations cleanly
-dontwarn okhttp3.**
-dontwarn okio.**
