// Yuma Desktop: standalone Gradle build (no Android SDK needed).
// Includes only the pure-JVM upstream modules, by path, under their upstream project names,
// so their build files work unchanged. Upstream files are read-only (see /CLAUDE.md).
@file:Suppress("UnstableApiUsage")

pluginManagement {
    repositories {
        google()
        mavenCentral()
        gradlePluginPortal()
    }
}

dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        mavenCentral()
        exclusiveContent {
            forRepository {
                maven {
                    name = "JitPack"
                    setUrl("https://jitpack.io")
                }
            }
            filter { includeGroup("com.github.TeamNewPipe") }
        }
        // JOGL, needed by KCEF (Chromium web view for login). Only org.jogamp comes from here.
        exclusiveContent {
            forRepository {
                maven {
                    name = "JogAmp"
                    setUrl("https://jogamp.org/deployment/maven")
                }
            }
            filter { includeGroupAndSubgroups("org.jogamp") }
        }
    }
    versionCatalogs {
        // Upstream catalog, read-only.
        create("libs") { from(files("../gradle/libs.versions.toml")) }
        // Desktop-only versions (task 0.5).
        create("dlibs") { from(files("gradle/desktop.versions.toml")) }
    }
}

enableFeaturePreview("TYPESAFE_PROJECT_ACCESSORS")

rootProject.name = "YumaDesktop"

fun upstream(path: String, dir: String) {
    include(path)
    project(path).projectDir = file("../$dir")
}

upstream(":core", "core")
upstream(":core:innertube", "core/innertube")
upstream(":cipher-api", "cipher-api")
upstream(":morideobfuscator", "morideobfuscator")
upstream(":moriextractor", "moriextractor")
upstream(":lyrics", "lyrics")
upstream(":lyrics:kugou", "lyrics/kugou")
upstream(":lyrics:lrclib", "lyrics/lrclib")
upstream(":lyrics:simpmusic", "lyrics/simpmusic")
upstream(":lyrics:betterlyrics", "lyrics/betterlyrics")
upstream(":lyrics:unison", "lyrics/unison")
upstream(":lyrics:youlyplus", "lyrics/youlyplus")
upstream(":lastfm", "lastfm")
upstream(":spotifycore", "spotifycore")
upstream(":canvas", "canvas")
upstream(":shazamkit", "shazamkit")
// Not included on purpose: flaccore (lossless sources are out) and every Android module.

include(":app")
// The Rust rebuild (docs/desktop/PLAN-RUST-REBUILD.md): the same logic without its Compose window.
include(":brain")

// Throwaway spikes (git-ignored, see desktop/.gitignore): included only when present on disk.
file("spikes").listFiles()?.filter { File(it, "build.gradle.kts").exists() }?.forEach { include(":spikes:${it.name}") }
