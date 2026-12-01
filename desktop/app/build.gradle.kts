import org.jetbrains.compose.desktop.application.dsl.TargetFormat
import java.io.ByteArrayOutputStream
import java.net.URI
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest
import java.util.concurrent.TimeUnit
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
}

// Strings, icons and fonts live in src/main/composeResources (generated class: Res).
compose.resources {
    packageOfResClass = "app.yumadesktop.resources"
}

/** The app's version, shown in About and used to name the packages. */
val yumaVersion = "0.3.0"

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
        }
    }
}

// A quicker start and less memory (task 5.16): Java can keep the classes it reads in a ready-made
// file. The part for Java's own classes is made here. The part for the app's classes is written by
// the app itself the first time it closes (`app/yuma.jsa`), because Java only accepts that file in
// the folder it was made in. After the folder is moved, Java ignores the old file and does not write
// a new one; handling that is still open (docs/desktop/PERFORMANCE.md, 5.16).
val appFolder = layout.buildDirectory.dir("compose/binaries/main/app/Yuma Desktop")

val classArchive =
    tasks.register("classArchive") {
        description = "Prepares the packaged app folder to keep a class archive."
        group = "distribution"
        val folder = appFolder
        doLast {
            val app = folder.get().asFile
            val builder = ProcessBuilder(app.resolve("Yuma Desktop.exe").absolutePath)
            builder.environment()["JAVA_TOOL_OPTIONS"] = "-Xshare:dump" // writes the file and exits
            builder.redirectOutput(ProcessBuilder.Redirect.DISCARD).redirectError(ProcessBuilder.Redirect.DISCARD)
            val dump = builder.start()
            if (!dump.waitFor(5, TimeUnit.MINUTES)) {
                dump.descendants().forEach { it.destroyForcibly() }
                dump.destroyForcibly()
                throw GradleException("Writing Java's class archive did not finish.")
            }
            val base = app.resolve("runtime/bin/server/classes.jsa")
            if (!base.isFile) throw GradleException("Java's class archive was not written: $base")
            val config = app.resolve("app/Yuma Desktop.cfg")
            val options =
                listOf("-XX:+AutoCreateSharedArchive", "-XX:SharedArchiveFile=\$APPDIR\\yuma.jsa")
                    .map { "java-options=$it" }
            val lines = config.readLines().filterNot { it in options }
            val at = lines.indexOf("[JavaOptions]") + 1
            if (at == 0) throw GradleException("No [JavaOptions] part in $config")
            config.writeText((lines.take(at) + options + lines.drop(at)).joinToString("\r\n", postfix = "\r\n"))
        }
    }
tasks.matching { it.name == "createDistributable" }.configureEach { finalizedBy(classArchive) }
classArchive.configure { dependsOn(tasks.matching { it.name == "createDistributable" }) }

// The preview download (task 2.13): the app folder, its notes and the licence in one zip.
// `./gradlew :app:previewZip` writes build/preview/. The real installer comes in Phase 8.
tasks.register<Zip>("previewZip") {
    description = "Zips the runnable app folder for a preview release."
    group = "distribution"
    dependsOn("createDistributable", classArchive)
    archiveFileName = "YumaDesktop-$yumaVersion-preview-windows-x64.zip"
    destinationDirectory = layout.buildDirectory.dir("preview")
    from(layout.buildDirectory.dir("compose/binaries/main/app"))
    exclude("**/yuma.jsa") // written by a run of the app here; useless in any other folder
    from(layout.projectDirectory.file("../packaging/README.txt")) { into("Yuma Desktop") }
    from(layout.projectDirectory.file("../../LICENSE")) { into("Yuma Desktop") }
}

