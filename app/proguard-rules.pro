# ProGuard / R8 rules for LumenPlay (release buildType: minify + shrinkResources).
# Adapted from LumenTV.
#
# Most libraries we use ship their own consumer rules inside the AAR/JAR
# (Compose, AndroidX, DataStore, Coil, OkHttp, kotlinx.coroutines,
# kotlinx.serialization, Media3, profileinstaller), so this file only needs a few
# defensive extras.

# Readable stack traces from release crashes.
-keepattributes SourceFile,LineNumberTable,*Annotation*,Signature,InnerClasses,EnclosingMethod
-renamesourcefileattribute SourceFile

# --- LumenPlay / :core ----------------------------------------------------------
# No reflection on our own classes: JSON is read via the kotlinx.serialization tree
# API (JsonObject), DataStore keys are plain strings, activities are kept via the
# manifest. Nothing to keep here.

# --- kotlinx.serialization (keep generated serializers if any are added later) --
-keepclassmembers class **$$serializer { *; }
-keepclasseswithmembers class * {
    kotlinx.serialization.KSerializer serializer(...);
}
-dontnote kotlinx.serialization.**

# --- OkHttp / Okio -----------------------------------------------------------
# OkHttp optionally probes these TLS providers via reflection; they are absent.
-dontwarn okhttp3.internal.platform.**
-dontwarn org.conscrypt.**
-dontwarn org.bouncycastle.**
-dontwarn org.openjsse.**
-keepnames class okhttp3.internal.publicsuffix.PublicSuffixDatabase

# --- Coil ---------------------------------------------------------------------
-dontwarn coil.**

# --- Kotlin coroutines ---------------------------------------------------------
# (consumer rules ship with kotlinx-coroutines-android; kept for safety)
-keepnames class kotlinx.coroutines.internal.MainDispatcherFactory {}
-keepnames class kotlinx.coroutines.CoroutineExceptionHandler {}
-keepclassmembers class kotlinx.coroutines.** { volatile <fields>; }

# --- DataStore (protobuf-lite inside datastore-preferences) ---------------------
-keepclassmembers class * extends androidx.datastore.preferences.protobuf.GeneratedMessageLite {
    <fields>;
}
