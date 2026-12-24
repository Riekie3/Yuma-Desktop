# ProGuard for the release build (task 8.2).
#
# Only shrinking: unused classes and methods of the libraries are left out. No renaming
# ("obfuscation") and no rewriting ("optimisation"), so error logs keep their names and the
# start-up class list (resources/common/yuma-classes.lst) matches the release build.
#
# Kept whole: everything that is found by name while the app runs (reflection, ServiceLoader,
# native code calling back into Java, generated serializers, the database), and our own code.

# ---- Our code and upstream's modules (Koin, Room, serialization, JNA interfaces live here) ----
-keep class app.yumadesktop.** { *; }
-keep class re.muwmix.yuma.** { *; }
# spotifycore and canvas are held back at their older version, which still has the old package names.
-keep class moe.rukamori.archivetune.** { *; }

# ---- Found by name or called from native code ----
-keep class com.sun.jna.** { *; }
-keep class * implements com.sun.jna.** { *; }
-keep class org.cef.** { *; }
-keep class dev.datlag.kcef.** { *; }
-keep class org.jetbrains.skiko.** { *; }
-keep class org.jetbrains.skia.** { *; }
-keep class androidx.sqlite.** { *; }
-keep class androidx.room.** { *; }
-keep class androidx.datastore.** { *; }
-keep class com.google.protobuf.** { *; }
-keep class io.ktor.** { *; }
-keep class okhttp3.** { *; }
-keep class okio.** { *; }
-keep class coil3.** { *; }
-keep class org.koin.** { *; }
-keep class org.mozilla.** { *; }
-keep class org.schabi.newpipe.** { *; }
-keep class com.grack.nanojson.** { *; }
-keep class org.jsoup.** { *; }
-keep class com.google.re2j.** { *; }
-keep class org.brotli.** { *; }
-keep class com.atilika.kuromoji.** { *; }
-keep class korlibs.** { *; }
-keep class com.jetbrains.** { *; }
-keep class org.apache.commons.** { *; }
-keep class org.slf4j.** { *; }
-keep class kotlinx.serialization.** { *; }
-keep class kotlinx.coroutines.** { *; }
-keep class kotlinx.datetime.** { *; }
-keep class kotlinx.io.** { *; }
-keep class org.jetbrains.compose.resources.** { *; }

# Generated serializers of @Serializable classes in libraries.
-keepclassmembers class ** {
    *** Companion;
    kotlinx.serialization.KSerializer serializer(...);
}
-keepattributes *Annotation*,Signature,InnerClasses,EnclosingMethod,Exceptions,SourceFile,LineNumberTable

# Enums read by name (settings store enum names).
-keepclassmembers enum * {
    public static **[] values();
    public static ** valueOf(java.lang.String);
}

# Libraries refer to classes that are not on the desktop (Android, optional parts).
-dontwarn **
-ignorewarnings
