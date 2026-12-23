# Keep readable stack traces for debugging shrunk release builds
-keepattributes SourceFile,LineNumberTable
-renamesourcefileattribute SourceFile

# AccessibilityService & Foreground Service entry points referenced in AndroidManifest.xml
-keep class com.skypilot.agent.accessibility.SkyPilotAccessibilityService { *; }
-keep class com.skypilot.agent.overlay.OverlayService { *; }
-keep class com.skypilot.agent.ui.MainActivity { *; }

# OkHttp / Okio optional platform warnings
-dontwarn okhttp3.**
-dontwarn okio.**
-dontwarn javax.annotation.**
-dontwarn org.conscrypt.**
-dontwarn org.openjsse.**
-dontwarn org.bouncycastle.**

# AndroidX / Kotlin coroutines
-keepnames class kotlinx.coroutines.internal.MainDispatcherFactory {}
-keepnames class kotlinx.coroutines.CoroutineExceptionHandler {}
-dontwarn kotlinx.coroutines.debug.**
