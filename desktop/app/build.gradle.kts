import org.jetbrains.compose.desktop.application.dsl.TargetFormat
import java.io.ByteArrayOutputStream
import java.net.URI
import java.nio.file.FileSystems
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest
import javax.inject.Inject

plugins {
    alias(libs.plugins.kotlin.jvm)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.compose.compiler)
    alias(dlibs.plugins.compose.multiplatform)
    alias(dlibs.plugins.ksp)
}

kotlin {
    jvmToolchain(21)
}

dependencies {
    implementation(compose.desktop.currentOs)
    implementation(dlibs.material3)
    implementation(dlibs.compose.resources)
    implementation(dlibs.material.color.utilities)
    implementation(dlibs.coroutines.swing)
    implementation(dlibs.koin.core)
    implementation(dlibs.koin.compose)
    implementation(dlibs.datastore.preferences.core)
    implementation(dlibs.coil.compose)
    implementation(dlibs.coil.network.okhttp)
    implementation(libs.kotlinx.serialization.json)
    implementation(libs.compose.reorderable) // drag to reorder the queue (task 2.5)
    implementation(dlibs.jna)
    // The sign-in browser (task 4.1): Chromium itself is downloaded on first use, only the
    // Java side ships (DECISIONS 4.1). JOGL draws off-screen browsers, which the app doesn't use.
    implementation(dlibs.kcef) {
        exclude(group = "org.jogamp.jogl")
        exclude(group = "org.jogamp.gluegen")
    }
    implementation(dlibs.commons.compress)
    // The music database (task 3.1): Room with its own SQLite build, plus the library upstream
    // uses to make playlist and artist ids.
    implementation(dlibs.room.runtime)
    implementation(dlibs.sqlite.bundled)
    ksp(dlibs.room.compiler)
    implementation(libs.apache.lang3)
    implementation(libs.ktor.client.core) // already used by innertube; the entities call it too

    // The design system (task 5.1): glass blur and colours from album art.
    implementation(dlibs.haze)
    implementation(dlibs.haze.blur)
    implementation(dlibs.kmpalette.core)

    implementation(project(":core"))
    implementation(project(":core:innertube"))
    implementation(project(":cipher-api"))
    implementation(project(":morideobfuscator"))
    implementation(project(":spotifycore")) // Spotify sign-in and library (task 4.6)
    implementation(project(":lastfm")) // Last.fm scrobbling (task 7.1)
    // Lyrics (task 6.1): the six provider modules, and what BetterLyrics' connection needs.
    implementation(project(":lyrics:betterlyrics"))
    implementation(project(":lyrics:kugou"))
    implementation(project(":lyrics:lrclib"))
    implementation(project(":lyrics:simpmusic"))
    implementation(project(":lyrics:unison"))
    implementation(project(":lyrics:youlyplus"))
    implementation(libs.ktor.client.okhttp)
    implementation(libs.ktor.client.content.negotiation)
    implementation(libs.ktor.serialization.json)
    implementation(libs.kuromoji.ipadic) // Japanese words in Latin letters (task 6.4), see DECISIONS.md

    testImplementation(libs.junit)
    testImplementation(dlibs.compose.ui.test.junit4)
    testImplementation(libs.kotlinx.coroutines.test)
    testImplementation(libs.newpipe.extractor) // for the 0.7 fallback check
    testImplementation(libs.rhino) // 0.7: direct engine check
}

// Room writes the database layout to schemas/ on every build (task 3.1). It must match
// upstream's database/schemas/.../39.json, so Android backups open directly.
ksp {
    arg("room.schemaLocation", "$projectDir/schemas")
}

// ---- libmpv (player engine, task 0.6/2.1) ----
// libmpv-2.dll is 116 MB, over GitHub's 100 MB file limit, so it is not in git. This task
// downloads the pinned build once (checked against its SHA-256, kept in the Gradle cache folder)
// and unpacks the DLL to app/resources/windows-x64/, which the app installer bundles.
// The archive uses 7-Zip's BCJ2 filter, which Java libraries can't unpack, so 7-Zip is needed.
abstract class FetchLibmpv : DefaultTask() {
    @get:Input abstract val url: Property<String>

    @get:Input abstract val sha256: Property<String>

    @get:Internal abstract val cacheDir: DirectoryProperty

    @get:OutputFile abstract val dll: RegularFileProperty

    @get:Inject abstract val exec: ExecOperations

    @TaskAction
    fun fetch() {
        val archive = cacheDir.get().file(url.get().substringAfterLast('/')).asFile
        if (!archive.isFile || sha256Of(archive) != sha256.get()) {
            archive.parentFile.mkdirs()
            logger.lifecycle("Downloading libmpv (about 31 MB) from ${url.get()}")
            val part = File(archive.path + ".part")
            URI(url.get()).toURL().openStream().use { input -> part.outputStream().use { input.copyTo(it) } }
            val actual = sha256Of(part)
            if (actual != sha256.get()) {
                part.delete()
                throw GradleException("libmpv download has the wrong checksum ($actual); refusing to use it")
            }
            Files.move(part.toPath(), archive.toPath(), StandardCopyOption.REPLACE_EXISTING)
        }
        val sevenZip =
            listOfNotNull(System.getenv("ProgramFiles"), "C:/Program Files")
                .map { File(it, "7-Zip/7z.exe") }
                .firstOrNull { it.isFile }
                ?.path ?: "7z"
        val out = temporaryDir.apply { listFiles()?.forEach { it.delete() } }
        val result =
            exec.exec {
                commandLine(sevenZip, "e", archive.absolutePath, "-o${out.absolutePath}", "libmpv-2.dll", "-y")
                standardOutput = ByteArrayOutputStream()
                isIgnoreExitValue = true
            }
        val unpacked = File(out, "libmpv-2.dll")
        if (result.exitValue != 0 || !unpacked.isFile) {
            throw GradleException("Could not unpack libmpv. Install 7-Zip (https://www.7-zip.org) and build again.")
        }
        val target = dll.get().asFile
        target.parentFile.mkdirs()
        Files.move(unpacked.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING)
    }

    private fun sha256Of(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buffer = ByteArray(1 shl 16)
            while (true) {
                val read = input.read(buffer)
                if (read < 0) break
                digest.update(buffer, 0, read)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }
}

val nativeResources = layout.projectDirectory.dir("resources")
val libmpvDir = nativeResources.dir("windows-x64")
val fetchLibmpv =
    tasks.register<FetchLibmpv>("fetchLibmpv") {
        description = "Downloads and unpacks libmpv-2.dll for the player."
        // shinchiro's mpv-winbuild-cmake, build 2026-11-11 (the one checked in task 0.6).
        url = "https://github.com/shinchiro/mpv-winbuild-cmake/releases/download/20261111/mpv-dev-x86_64-20261111-git-bcde6b93cc.7z"
        sha256 = "273c079b11ea5575822f972756f4c9a71149a5c10130353abeb8586738938452"
        cacheDir = File(gradle.gradleUserHomeDir, "caches/yuma-desktop/libmpv")
        dll = libmpvDir.file("libmpv-2.dll")
    }

// A clean machine (the release workflow, task 8.4) has no libmpv yet: packaging fetches it first.
tasks.matching { it.name == "prepareAppResources" }.configureEach { dependsOn(fetchLibmpv) }

tasks.withType<Test>().configureEach {
    dependsOn(fetchLibmpv)
    systemProperty("yuma.libmpvDir", libmpvDir.asFile.absolutePath)
    // The whole error of a failed test goes into the build log, so a failure that only
    // happens on the build server can be understood from there.
    testLogging.exceptionFormat = org.gradle.api.tasks.testing.logging.TestExceptionFormat.FULL
    // Each test is named as it starts: a crash that ends the whole process names no test.
    testLogging.events("started", "failed")
}
tasks.matching { it.name == "prepareAppResources" }.configureEach { dependsOn(fetchLibmpv) }

// Tests that need the internet are named *NetworkTest and run only with `networkTest`,
// so a normal `build` works offline.
tasks.test {
    useJUnit()
    exclude("**/*NetworkTest*")
}
tasks.register<Test>("networkTest") {
    description = "Runs tests that talk to real services (YouTube etc.)."
    group = "verification"
    testClassesDirs = sourceSets["test"].output.classesDirs
    classpath = sourceSets["test"].runtimeClasspath
    useJUnit()
    include("**/*NetworkTest*")
    testLogging { events("passed", "failed"); showStandardStreams = true }
}

// The licence and upstream's contributor list are shown in About (task 5.14). They are taken
// from the repository at build time, so they stay current after an upstream merge.
tasks.processResources {
    from(layout.projectDirectory.file("../../LICENSE")) {
        into("about")
        rename { "LICENSE.txt" }
    }
    from(layout.projectDirectory.file("../../.github/contributors.json")) { into("about") }
    // The languages lyrics can be translated into (task 6.5).
    from(layout.projectDirectory.file("../../app/src/main/assets/translator_languages.json")) { into("lyrics") }
}

// Strings, icons and fonts live in src/main/composeResources (generated class: Res).
compose.resources {
    packageOfResClass = "app.yumadesktop.resources"
}

/** The app's version, shown in About and used to name the packages. */
val yumaVersion = "1.1.0"

compose.desktop {
    application {
        mainClass = "app.yumadesktop.MainKt"
        jvmArgs += "-Dyuma.version=$yumaVersion"
        // The sign-in browser (KCEF) reaches into Java's window code (task 0.8).
        jvmArgs(
            "--add-opens", "java.desktop/sun.awt=ALL-UNNAMED",
            "--add-opens", "java.desktop/java.awt.peer=ALL-UNNAMED",
            "--add-opens", "java.desktop/sun.awt.windows=ALL-UNNAMED",
        )
        // Lighter Java (task 5.16, numbers in docs/desktop/PERFORMANCE.md): object memory capped
        // well above what the app uses (about 50 MB), fewer memory-housekeeping threads, and only
        // the quick compiler, which starts the app sooner and takes less memory. Raise the cap, or
        // drop the last option, if the app ever runs short of memory or turns sluggish.
        jvmArgs(
            "-Xmx384m",
            "-XX:ParallelGCThreads=4",
            "-XX:ConcGCThreads=1",
            "-XX:TieredStopAtLevel=1",
        )
        // The quick-start file (task 8.2): the app builds it once in its resources folder, from the class
        // list in resources/common (see QuickStart.kt). Until then, and in `:app:run`, where
        // $APPDIR means nothing, Java just starts without it.
        jvmArgs("-XX:SharedArchiveFile=\$APPDIR/resources/yuma.jsa", "-Xlog:cds=off")
        // `./gradlew :app:run -PsmokeTest=8` opens the window and closes it after 8 s.
        providers.gradleProperty("smokeTest").orNull?.let { jvmArgs += "-Dyuma.smokeTest=$it" }
        providers.gradleProperty("smokeShot").orNull?.let { jvmArgs += "-Dyuma.smokeShot=$it" }
        // `-PsmokePlay="Adele Hello"` plays the first song found, silently, then minimises (task 2.6 check).
        providers.gradleProperty("smokePlay").orNull?.let { jvmArgs += "-Dyuma.smokePlay=$it" }
        // `-PsmokeKeys=true` (with smokePlay) presses every shortcut in the window (task 2.7 check).
        providers.gradleProperty("smokeKeys").orNull?.let { jvmArgs += "-Dyuma.smokeKeys=$it" }
        providers.gradleProperty("smokeQuiet").orNull?.let { jvmArgs += "-Dyuma.smokeQuiet=$it" }
        // `-PsmokeSignIn=20` opens the sign-in window off-screen for 20 s (task 4.1 check).
        providers.gradleProperty("smokeSignIn").orNull?.let { jvmArgs += "-Dyuma.smokeSignIn=$it" }
        // `-PsmokePoToken="<search>"` makes tokens, tries the web client and plays 5 songs (task 4.2 check).
        providers.gradleProperty("smokePoToken").orNull?.let { jvmArgs += "-Dyuma.smokePoToken=$it" }
        // `-PsmokeData="wait:30;shot:stats:<file.png>"` runs scripted steps, then closes (SmokeData.kt).
        providers.gradleProperty("smokeData").orNull?.let { jvmArgs += "-Dyuma.smokeData=$it" }
        // `-PdataDir=<folder>` keeps a check run's settings and logs away from the real ones.
        providers.gradleProperty("dataDir").orNull?.let { jvmArgs += "-Dyuma.dataDir=$it" }
        // The release build (`createReleaseDistributable`, `packageReleaseMsi`) leaves out the
        // unused parts of the libraries; see proguard-rules.pro (task 8.2).
        buildTypes.release.proguard {
            isEnabled.set(true)
            obfuscate.set(false)
            optimize.set(false)
            joinOutputJars.set(true)
            configurationFiles.from(project.file("proguard-rules.pro"))
        }
        nativeDistributions {
            // The Java parts the app needs: from `gradlew :app:suggestRuntimeModules`, plus
            // jdk.httpserver (stream relay) and jdk.crypto.ec (secure connections), which
            // that check cannot see.
            modules(
                "java.instrument", "java.management", "java.net.http", "jdk.crypto.ec",
                "jdk.dynalink", "jdk.httpserver", "jdk.unsupported",
            )
            // Files in resources/windows-x64 (libmpv) ship next to the app.
            appResourcesRootDir = nativeResources
            targetFormats(TargetFormat.Msi, TargetFormat.Exe)
            packageName = "Yuma Desktop"
            packageVersion = yumaVersion
            vendor = "Yuma Desktop contributors"
            description = "Unofficial desktop port of YumaPlayer"
            // The app's own icon (task 8.1); app/icons/yuma.png is the 1024 px original.
            // tools/make_icon.py redraws both files.
            windows {
                iconFile.set(project.file("icons/yuma.ico"))
                // The installer (task 8.3): per user, so no administrator is needed and the app
                // can write its quick-start file into its own folder; a Start-menu entry and a
                // desktop shortcut; the GPL text is shown first; the folder can be chosen.
                // This id must never change: it is how Windows knows a newer version is an
                // update of this app and not a second program.
                perUserInstall = true
                menu = true
                menuGroup = ""
                shortcut = true
                dirChooser = true
                upgradeUuid = "faad6dc3-11c0-4ab1-a281-48638413d240"
                licenseFile.set(project.file("../../LICENSE"))
            }
        }
    }
}

// Running the installer of the version that is already installed (a second build of it, or
// the release over a test build) made Windows refuse with a message box that opened behind
// the other windows, so the installer seemed to hang. The installer's own recipe, taken from
// the JDK at build time and changed in two places, now replaces the same version too:
// every build gets its own product id, and the upgrade rule includes the same version.
val installerResources = layout.buildDirectory.dir("installer-resources")
val installerRecipe =
    tasks.register("installerRecipe") {
        description = "Writes the Windows installer recipe that also replaces the same version."
        val out = installerResources.map { it.file("main.wxs") }
        inputs.property("javaVersion", System.getProperty("java.version"))
        outputs.file(out)
        doLast {
            val jrt = FileSystems.getFileSystem(URI.create("jrt:/"))
            var text = Files.readString(jrt.getPath("/modules/jdk.jpackage/jdk/jpackage/internal/resources/main.wxs"))
            fun swap(old: String, new: String) {
                check(text.contains(old)) { "The JDK's installer recipe changed; look again at installerRecipe ($old)" }
                text = text.replace(old, new)
            }
            swap("Id=\"\$(var.JpProductCode)\"", "Id=\"*\"")
            swap("IncludeMaximum=\"\$(var.JpUpgradeVersionOnlyDetectUpgrade)\"", "IncludeMaximum=\"yes\"")
            out.get().asFile.apply { parentFile.mkdirs() }.writeText(text)
        }
    }

// Compose empties its own jpackage resource folder just before it runs jpackage and puts that
// folder last, so the recipe cannot be slipped in there. The two release installers are made
// here instead, from the finished app folder (the same one createReleaseDistributable makes,
// with the same settings as above); Compose's packageReleaseExe/Msi only run these, so the
// release workflow and the output folders stay as they were.
for ((type, composeTask) in listOf("exe" to "packageReleaseExe", "msi" to "packageReleaseMsi")) {
    val dest = layout.buildDirectory.dir("compose/binaries/main-release/$type").get().asFile
    val appImage = layout.buildDirectory.dir("compose/binaries/main-release/app/Yuma Desktop").get().asFile
    val ours =
        tasks.register<Exec>("yumaInstaller${type.replaceFirstChar { it.uppercase() }}") {
            description = "Makes the $type installer with the installer recipe that also replaces the same version."
            group = "distribution"
            // WiX: Compose fetches it into the root build folder; jpackage finds it on the PATH.
            dependsOn("createReleaseDistributable", installerRecipe, ":unzipWix")
            val wix = rootProject.layout.buildDirectory.dir("wix311").get().asFile.absolutePath
            environment("PATH", wix + File.pathSeparator + System.getenv("PATH").orEmpty())
            inputs.dir(appImage)
            inputs.dir(installerResources)
            outputs.dir(dest)
            doFirst { dest.deleteRecursively() }
            commandLine(
                File(System.getProperty("java.home"), "bin/jpackage.exe").absolutePath,
                "--type", type,
                "--app-image", appImage.absolutePath,
                "--dest", dest.absolutePath,
                "--name", "Yuma Desktop",
                "--app-version", yumaVersion,
                "--vendor", "Yuma Desktop contributors",
                "--description", "Unofficial desktop port of YumaPlayer",
                "--icon", project.file("icons/yuma.ico").absolutePath,
                "--license-file", project.file("../../LICENSE").absolutePath,
                "--resource-dir", installerResources.get().asFile.absolutePath,
                "--win-dir-chooser", "--win-per-user-install", "--win-shortcut", "--win-menu",
                "--win-menu-group", "",
                "--win-upgrade-uuid", "faad6dc3-11c0-4ab1-a281-48638413d240",
            )
        }
    tasks.matching { it.name == composeTask }.configureEach {
        dependsOn(ours)
        // Not `enabled = false`: Compose sets that itself (by system) after this runs.
        onlyIf("the installer is made by ${ours.name}") { false }
    }
}

// The class list for the quick-start file (task 8.2): `./gradlew :app:cdsClassList` runs the
// packaged release app once (its own data folder, window shown for 8 s) and writes the classes it loaded
// to resources/common/yuma-classes.lst, which ships with the app. Run it again before a release.
tasks.register<Exec>("cdsClassList") {
    description = "Records the classes the packaged app loads at start (for the quick-start file)."
    group = "distribution"
    dependsOn("createReleaseDistributable")
    val script = layout.projectDirectory.file("../tools/cds-classlist.ps1").asFile
    val appDir = layout.buildDirectory.dir("compose/binaries/main-release/app/Yuma Desktop").get().asFile
    val list = nativeResources.file("common/yuma-classes.lst").asFile
    val work = layout.buildDirectory.dir("cds-training").get().asFile
    commandLine(
        "powershell", "-NoProfile", "-ExecutionPolicy", "Bypass", "-File", script.absolutePath,
        "-AppDir", appDir.absolutePath, "-List", list.absolutePath, "-Work", work.absolutePath,
    )
}

// The preview download (task 2.13): the app folder, its notes and the licence in one zip.
// `./gradlew :app:previewZip` writes build/preview/. The real installer comes in Phase 8.
tasks.register<Zip>("previewZip") {
    description = "Zips the runnable app folder for a preview release."
    group = "distribution"
    dependsOn("createReleaseDistributable")
    archiveFileName = "YumaDesktop-$yumaVersion-preview-windows-x64.zip"
    destinationDirectory = layout.buildDirectory.dir("preview")
    from(layout.buildDirectory.dir("compose/binaries/main-release/app"))
    from(layout.projectDirectory.file("../packaging/README.txt")) { into("Yuma Desktop") }
    from(layout.projectDirectory.file("../../LICENSE")) { into("Yuma Desktop") }
}

