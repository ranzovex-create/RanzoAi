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

# --- Jarvis: JSON models and reflection users (safe to keep even while minify is off) ---
-keep class com.example.data.** { *; }
-keep class com.example.ai.Gemini* { *; }
-keepclassmembers class com.example.** { @com.squareup.moshi.* <methods>; @com.squareup.moshi.* <fields>; }
-keep @com.squareup.moshi.JsonClass class * { *; }
-keep class kotlin.Metadata { *; }
-dontwarn org.slf4j.**

# ---- Jarvis: rules prepared for a release build with isMinifyEnabled = true (minify is still OFF in build.gradle.kts;
# ---- turn it on only after a release build has been run and tested on a phone) ----
-keepattributes Signature, *Annotation*, InnerClasses, EnclosingMethod, RuntimeVisibleAnnotations, RuntimeVisibleParameterAnnotations
-keep class kotlin.Metadata { *; }

# Moshi models (generated adapters and the reflective Kotlin adapter) and Gemini request/response classes
-keep @com.squareup.moshi.JsonClass class * { *; }
-keepclassmembers class * { @com.squareup.moshi.Json <fields>; }
-keep class com.example.ai.** { *; }
-keep class com.example.data.** { *; }
-keep class com.example.brain.NotificationClassificationJson { *; }
-keep class kotlin.reflect.** { *; }
-dontwarn kotlin.reflect.**

# Retrofit service interfaces
-keep,allowobfuscation interface com.example.ai.GeminiRestService
-keepclassmembers,allowshrinking,allowobfuscation interface * { @retrofit2.http.* <methods>; }
-dontwarn retrofit2.**
-dontwarn okhttp3.**
-dontwarn okio.**

# Room
-keep class * extends androidx.room.RoomDatabase
-keep @androidx.room.Entity class * { *; }
-keep @androidx.room.Dao interface * { *; }

# Services, receivers and activities named in the manifest are kept by the Android plugin itself.
# Tools are looked up by name inside the agent: keep their registry readable in logs.
-keep class com.example.agent.** { *; }
