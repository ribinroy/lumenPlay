# LumenPlay only: LumenMusic (-PMUSIC_APP=true) has no Cast SDK (app/build.gradle.kts).
# --- Google Cast ----------------------------------------------------------------
# The Cast SDK instantiates the options provider named in the manifest's meta-data by reflection.
-keep class com.ribin.lumenplay.cast.CastOptionsProvider { <init>(); }
