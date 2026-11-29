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

# Uncomment this to preserve the line number information for
# debugging stack traces.
#-keepattributes SourceFile,LineNumberTable

# If you keep the line number information, uncomment this to
# hide the original source file name.
#-renamesourcefileattribute SourceFile

# Preserve source lines for diagnostics
-keepattributes SourceFile,LineNumberTable,*Annotation*,Signature,InnerClasses,EnclosingMethod

# Core Android Entry Points & Accessibility Services
-keep class com.example.JarvisApplication { *; }
-keep class com.example.MainActivity { *; }
-keep public class * extends android.accessibilityservice.AccessibilityService { *; }
-keep public class * extends android.service.notification.NotificationListenerService { *; }
-keep public class * extends android.app.Service { *; }
-keep public class * extends android.content.BroadcastReceiver { *; }
-keep public class * extends androidx.work.Worker { *; }
-keep public class * extends androidx.work.CoroutineWorker { *; }

# Native JNI engines (Vosk offline STT & Llama.cpp LFM2.5)
-keep class org.vosk.** { *; }
-dontwarn org.vosk.**
-keep class dev.ffmpegkit.llama.** { *; }
-dontwarn dev.ffmpegkit.llama.**
-keep class com.sun.jna.** { *; }
-dontwarn com.sun.jna.**

# Room, Moshi, and Serialization Models
-keep class com.example.data.local.** { *; }
-keep class com.example.domain.model.** { *; }
-keepclassmembers class * {
    @com.squareup.moshi.Json *;
    @com.squareup.moshi.JsonClass *;
}

