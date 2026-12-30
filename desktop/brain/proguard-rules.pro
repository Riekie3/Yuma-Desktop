# ProGuard for the one jar of the Rust rebuild (step R8.1). The build includes the rules of the old
# app's release build (desktop/app/proguard-rules.pro) after these; they list what is found by name.
# Only shrinking: no renaming and no rewriting, so error logs keep their names.
-dontobfuscate
-dontoptimize
-dontnote **

# Kotlin's own library stays whole: cut down, the logic tests miss parts of it (138 of 474 failed),
# and a part that only a rare path needs would fail on the owner's PC. It costs about 4 MB.
-keep class kotlin.** { *; }

# The entry the Rust program calls (also covered by app.yumadesktop.**, named here to be plain).
-keep class app.yumadesktop.brain.Brain { *; }

# Named in META-INF/services lists and loaded by name.
-keep class * implements javax.script.ScriptEngineFactory { *; }
-keep class * implements org.mozilla.javascript.RegExpLoader { *; }
