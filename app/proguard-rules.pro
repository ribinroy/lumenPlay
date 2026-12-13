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

# --- Google Cast ----------------------------------------------------------------
# The Cast SDK instantiates the options provider named in the manifest's meta-data by reflection.
-keep class com.ribin.lumenplay.cast.CastOptionsProvider { <init>(); }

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
-dontwarn coil3.**

# --- Kotlin coroutines ---------------------------------------------------------
# (consumer rules ship with kotlinx-coroutines-android; kept for safety)
-keepnames class kotlinx.coroutines.internal.MainDispatcherFactory {}
-keepnames class kotlinx.coroutines.CoroutineExceptionHandler {}
-keepclassmembers class kotlinx.coroutines.** { volatile <fields>; }

# --- DataStore (protobuf-lite inside datastore-preferences) ---------------------
-keepclassmembers class * extends androidx.datastore.preferences.protobuf.GeneratedMessageLite {
    <fields>;
}

# --- java.io.Serializable model classes ----------------------------------------
# The disk caches (Home, watched elsewhere) are versioned JSON now (core CacheCodec), not
# Java serialization. The :core models stay Serializable for in-process saved state
# (Bundles), so their serialization members are still kept.
-keepclassmembers class com.ribin.lumenplay.core.** implements java.io.Serializable {
    static final long serialVersionUID;
    private static final java.io.ObjectStreamField[] serialPersistentFields;
    !static !transient <fields>;
    private void writeObject(java.io.ObjectOutputStream);
    private void readObject(java.io.ObjectInputStream);
    java.lang.Object writeReplace();
    java.lang.Object readResolve();
}
