// The brain of the Rust rebuild: the existing logic of Yuma Desktop, compiled without its window.
// The Kotlin files of :app are linked, never copied; stand-ins for the few names that live in
// window files are in src/main/kotlin/standin/. See docs/desktop/PLAN-RUST-REBUILD.md.
import java.security.MessageDigest
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream
import javax.inject.Inject

plugins {
    alias(libs.plugins.kotlin.jvm)
    alias(libs.plugins.kotlin.serialization)
    alias(dlibs.plugins.ksp)
}

kotlin {
    jvmToolchain(21)
}

sourceSets.main {
    kotlin.srcDir("../app/src/main/kotlin")
    // Of the window's files only the theme: it is plain reckoning with colours.
    val linkedFromUi = listOf("ColorScheme", "YumaColors", "ThemeSettings").map { "app/yumadesktop/ui/theme/$it.kt" }
    kotlin.exclude {
        !it.isDirectory && it.relativePath.pathString.startsWith("app/yumadesktop/ui/") && it.relativePath.pathString !in linkedFromUi
    }
    kotlin.exclude(
        "app/yumadesktop/Main.kt",
        "app/yumadesktop/Smoke*.kt",
        "app/yumadesktop/Perf*.kt",
        "app/yumadesktop/di/**",
        "app/yumadesktop/search/SearchScreen.kt",
        "app/yumadesktop/search/ResultRow.kt",
        "app/yumadesktop/account/BrowserRuntime.kt",
        "app/yumadesktop/account/SignInBrowser.kt",
        "app/yumadesktop/potoken/BotGuardEngine.kt",
        "app/yumadesktop/download/SavedCovers.kt",
        "app/yumadesktop/platform/QuickStart.kt",
        "app/yumadesktop/platform/WindowsWindowFrame.kt",
    )
    resources.srcDir("../app/src/main/resources")
}

// The logic tests of :app, linked too. Left out: tests of the window, which the brain does not have.
sourceSets.test {
    kotlin.srcDir("../app/src/test/kotlin")
    kotlin.exclude(
        "app/yumadesktop/ui/**",
        "app/yumadesktop/MainWindowWiringTest.kt",
        "app/yumadesktop/account/SignInTest.kt",
        "app/yumadesktop/download/DownloadExtrasTest.kt", // one of its tests needs Coil
        "app/yumadesktop/network/LiveProxyNetworkTest.kt", // uses the settings window's form
        "app/yumadesktop/platform/QuickStartTest.kt",
        "app/yumadesktop/player/PlaybackUiNetworkTest.kt",
        "app/yumadesktop/search/BlockingUiTest.kt",
        "app/yumadesktop/search/SearchScreenTest.kt",
        "app/yumadesktop/search/SearchFormattingTest.kt",
        "app/yumadesktop/search/SearchUiNetworkTest.kt",
    )
    resources.srcDir("../app/src/test/resources")
}

// The same files :app puts into its resources, because the logic reads them from there.
tasks.processResources {
    from(layout.projectDirectory.file("../../LICENSE")) {
        into("about")
        rename { "LICENSE.txt" }
    }
    from(layout.projectDirectory.file("../../.github/contributors.json")) { into("about") }
    from(layout.projectDirectory.file("../../app/src/main/assets/translator_languages.json")) { into("lyrics") }
}

/** ProGuard, only for building (R8.1). */
val proguardTool: Configuration by configurations.creating

dependencies {
    proguardTool("com.guardsquare:proguard-base:7.8.0")

    implementation(libs.kotlinx.serialization.json)
    implementation(dlibs.material.color.utilities)
    implementation(dlibs.koin.core)
    implementation(dlibs.datastore.preferences.core)
    implementation(dlibs.room.runtime)
    implementation(dlibs.sqlite.bundled)
    ksp(dlibs.room.compiler)
    implementation(dlibs.jna)
    implementation(libs.apache.lang3)
    implementation(libs.ktor.client.core)
    implementation(libs.ktor.client.okhttp)
    implementation(libs.ktor.client.content.negotiation)
    implementation(libs.ktor.serialization.json)
    implementation(libs.kuromoji.ipadic)
    for (module in listOf(
        ":core", ":core:innertube", ":cipher-api", ":morideobfuscator", ":spotifycore", ":lastfm",
        ":lyrics:betterlyrics", ":lyrics:kugou", ":lyrics:lrclib", ":lyrics:simpmusic", ":lyrics:unison",
        ":lyrics:youlyplus",
    )) {
        implementation(project(module))
    }

    testImplementation(libs.junit)
    testImplementation(libs.kotlinx.coroutines.test)
    testImplementation(libs.newpipe.extractor) // used by one network test
    testImplementation(libs.rhino) // used by one network test
}

// The database layout goes to build/, and SchemaTest compares it with the one :app keeps in git.
val schemas = layout.buildDirectory.dir("schemas")
ksp {
    arg("room.schemaLocation", schemas.get().asFile.absolutePath)
}
// Declared as an output, so that a build taken from Gradle's cache brings the layout back too.
tasks.matching { it.name == "kspKotlin" }.configureEach { outputs.dir(schemas) }

// ---- The sound-only libmpv (step R8.4) -----------------------------------------------------
// Built by .github/workflows/libmpv-audio.yml and not kept in git. `gradlew :brain:fetchSmallLibmpv`
// gets it once (it needs `gh`, signed in) and puts it, with its sources list and licences, into
// desktop/rust/target/libmpv/. The program and these tests use it when it is there, else the old
// app's full one. GitHub keeps the artifact 90 days; the copy in Gradle's cache stays.
val smallLibmpvRun = "52690462226"
val smallLibmpvSha256 = "67881d5282de32322466552b91d4b0bea242794cc05ff5c3638ec767c9c66d36"
val smallLibmpvDir = layout.projectDirectory.dir("../rust/target/libmpv")

/** Gets the DLL from the workflow run, refuses it unless the checksum is the expected one. */
abstract class FetchSmallLibmpv : DefaultTask() {
    @get:Input abstract val run: Property<String>

    @get:Input abstract val sha256: Property<String>

    @get:Internal abstract val cache: DirectoryProperty

    @get:OutputDirectory abstract val output: DirectoryProperty

    @get:Inject abstract val exec: ExecOperations

    @get:Inject abstract val files: FileSystemOperations

    @TaskAction
    fun fetch() {
        val kept = cache.get().dir(sha256.get()).asFile
        if (!File(kept, "libmpv-2.dll").isFile) {
            val download = File(temporaryDir, "artifact")
            files.delete { delete(download) }
            exec.exec {
                commandLine(
                    "gh", "run", "download", run.get(), "-R", "Riekie3/Yuma-Desktop",
                    "-n", "libmpv-audio", "-D", download.absolutePath,
                )
            }
            check(File(download, "libmpv-2.dll"))
            files.copy {
                from(download)
                into(kept)
            }
        }
        check(File(kept, "libmpv-2.dll"))
        files.sync {
            from(kept)
            into(output)
        }
    }

    private fun check(dll: File) {
        val digest = MessageDigest.getInstance("SHA-256")
        dll.inputStream().use { input ->
            val buffer = ByteArray(1 shl 16)
            while (true) {
                val read = input.read(buffer)
                if (read < 0) break
                digest.update(buffer, 0, read)
            }
        }
        val actual = digest.digest().joinToString("") { "%02x".format(it) }
        if (actual != sha256.get()) {
            throw GradleException("$dll has the wrong checksum ($actual); refusing to use it")
        }
    }
}

tasks.register<FetchSmallLibmpv>("fetchSmallLibmpv") {
    description = "Gets the sound-only libmpv-2.dll into desktop/rust/target/libmpv/."
    run = smallLibmpvRun
    sha256 = smallLibmpvSha256
    cache = File(gradle.gradleUserHomeDir, "caches/yuma-desktop/libmpv-audio")
    output = smallLibmpvDir
}

/** Where the tests take libmpv from. */
val testLibmpvDir =
    smallLibmpvDir.takeIf { it.file("libmpv-2.dll").asFile.isFile }
        ?: layout.projectDirectory.dir("../app/resources/windows-x64")

// As in :app: tests named *NetworkTest need the internet and run only with `networkTest`.
tasks.withType<Test>().configureEach {
    useJUnit()
    dependsOn(":app:fetchLibmpv") // the player tests play silently through the real libmpv
    mustRunAfter("fetchSmallLibmpv")
    systemProperty("yuma.libmpvDir", testLibmpvDir.asFile.absolutePath)
    inputs.files(testLibmpvDir.file("libmpv-2.dll")) // another library, so the tests run again
    val libmpvUsed = testLibmpvDir.asFile.absolutePath
    doFirst { logger.lifecycle("libmpv for these tests: $libmpvUsed") }
    systemProperty("java.awt.headless", "true") // no test can open a window on the owner's screen
    systemProperty("yuma.schemas.brain", schemas.get().asFile.absolutePath)
    systemProperty("yuma.schemas.app", layout.projectDirectory.dir("../app/schemas").asFile.absolutePath)
    inputs.dir(layout.projectDirectory.dir("../app/schemas"))
    testLogging.exceptionFormat = org.gradle.api.tasks.testing.logging.TestExceptionFormat.FULL
    testLogging.events("failed")
}

// One example of every message of the bridge, written by WireFixturesTest and read by Rust.
tasks.named<Test>("test") {
    val wire = layout.projectDirectory.dir("../rust/fixtures/wire")
    systemProperty("yuma.wireFixtures", wire.asFile.absolutePath)
    outputs.dir(wire)
    // SettingsDefaultsTest reads the app's source files.
    val appSources = layout.projectDirectory.dir("../app/src/main")
    systemProperty("yuma.appSources", appSources.asFile.absolutePath)
    inputs.dir(appSources)
}
tasks.test {
    exclude("**/*NetworkTest*")
}
tasks.register<Test>("networkTest") {
    description = "Runs the tests that talk to real services (YouTube etc.)."
    group = "verification"
    testClassesDirs = sourceSets["test"].output.classesDirs
    classpath = sourceSets["test"].runtimeClasspath
    include("**/*NetworkTest*")
    testLogging { events("passed", "failed"); showStandardStreams = true }
}

/** The parts of Java the brain needs: no window parts. */
val javaModules =
    listOf(
        "java.base", "java.logging", "java.management", "java.naming", "java.net.http",
        "java.sql", "java.xml", "jdk.crypto.ec", "jdk.unsupported", "jdk.httpserver",
    )

/** Makes a small Java with only the parts the brain needs, with `jlink`. */
abstract class JavaRuntime : DefaultTask() {
    @get:Input abstract val javaHome: Property<String>

    @get:Input abstract val modules: ListProperty<String>

    @get:OutputDirectory abstract val output: DirectoryProperty

    @get:Inject abstract val exec: ExecOperations

    @get:Inject abstract val files: FileSystemOperations

    @TaskAction
    fun link() {
        files.delete { delete(output) } // jlink refuses a folder that exists
        exec.exec {
            commandLine(
                File(javaHome.get(), "bin/jlink.exe").absolutePath,
                "--add-modules", modules.get().joinToString(","),
                "--strip-debug", "--no-man-pages", "--no-header-files", "--compress", "zip-9",
                "--output", output.get().asFile.absolutePath,
            )
        }
    }
}

val runtime =
    tasks.register<JavaRuntime>("runtime") {
        description = "Makes the small Java in build/java."
        javaHome =
            javaToolchains
                .launcherFor { languageVersion = JavaLanguageVersion.of(21) }
                .map { it.metadata.installationPath.asFile.absolutePath }
        modules = javaModules
        output = layout.buildDirectory.dir("java")
    }

// ---- One small jar (step R8.1) -------------------------------------------------------------
// All jars are joined into one (by hand, because ProGuard would keep only one of two service
// lists of the same name), then ProGuard leaves out what nothing uses: no renaming, no rewriting.

/** Joins jars: service lists are added up, parts for other computers are left out. */
abstract class JoinJars : DefaultTask() {
    @get:InputFiles abstract val jars: ConfigurableFileCollection

    @get:OutputFile abstract val output: RegularFileProperty

    @TaskAction
    fun join() {
        val entries = sortedMapOf<String, ByteArray>()
        val services = sortedMapOf<String, LinkedHashSet<String>>()
        for (jar in jars.files.sortedBy { it.name }) {
            ZipFile(jar).use { zip ->
                for (entry in zip.entries()) {
                    val name = entry.name
                    if (entry.isDirectory || isLeftOut(name)) continue
                    val bytes = zip.getInputStream(entry).use { it.readBytes() }
                    if (name.startsWith("META-INF/services/")) {
                        val lines = bytes.decodeToString().lines().filter { it.isNotBlank() }
                        services.getOrPut(name) { LinkedHashSet() }.addAll(lines)
                    } else {
                        entries.putIfAbsent(name, bytes) // as on a class path: the first one counts
                    }
                }
            }
        }
        for ((name, lines) in services) entries[name] = lines.joinToString("\n", postfix = "\n").encodeToByteArray()
        ZipOutputStream(output.get().asFile.outputStream().buffered()).use { zip ->
            for ((name, bytes) in entries) {
                zip.putNextEntry(ZipEntry(name).apply { time = 0 })
                zip.write(bytes)
                zip.closeEntry()
            }
        }
    }

    private fun isLeftOut(name: String): Boolean =
        // Extra classes for newer Java releases: the plain ones beside them do the same.
        name.startsWith("META-INF/versions/") || name == "module-info.class" || name == "META-INF/MANIFEST.MF" ||
            name.startsWith("META-INF/maven/") || name.startsWith("META-INF/proguard/") ||
            name.startsWith("META-INF/com.android.tools/") || name.endsWith(".SF") || name.endsWith(".RSA") ||
            // SQLite and JNA carry a file for every kind of computer; only 64-bit Windows is ours.
            (name.startsWith("natives/") && !name.startsWith("natives/windows_x64/")) ||
            (name.startsWith("com/sun/jna/") && !name.startsWith("com/sun/jna/win32-x86-64/") &&
                name.substringAfterLast('.') in setOf("dll", "so", "a", "jnilib"))
}

val joinJars =
    tasks.register<JoinJars>("joinJars") {
        jars.from(tasks.jar, configurations.runtimeClasspath)
        output = layout.buildDirectory.file("onejar/joined.jar")
    }

val smallJar =
    tasks.register<JavaExec>("smallJar") {
        description = "Makes build/onejar/brain.jar, the one jar that ships."
        val input = joinJars.flatMap { it.output }
        val rules = listOf(file("proguard-rules.pro"), file("../app/proguard-rules.pro"))
        val jar = layout.buildDirectory.file("onejar/brain.jar")
        val jdk =
            javaToolchains
                .launcherFor { languageVersion = JavaLanguageVersion.of(21) }
                .map { it.metadata.installationPath.asFile.absolutePath }
        val modules = javaModules
        inputs.file(input)
        inputs.files(rules)
        outputs.file(jar)
        classpath = proguardTool
        mainClass = "proguard.ProGuard"
        maxHeapSize = "1g"
        argumentProviders.add {
            val library =
                modules.flatMap {
                    listOf("-libraryjars", "'${jdk.get()}/jmods/$it.jmod'(!**.jar;!module-info.class)")
                }
            listOf("-injars", "'${input.get().asFile}'", "-outjars", "'${jar.get().asFile}'") + library +
                rules.flatMap { listOf("-include", "'$it'") }
        }
    }

tasks.register<Sync>("stage") {
    description = "Puts the one jar and the small Java into desktop/rust/target/brain/."
    into(layout.projectDirectory.dir("../rust/target/brain"))
    into("lib") { from(smallJar) }
    into("java") {
        from(runtime)
        exclude("**/*.lib") // for building C programs against Java, never read at run time
    }
}

// The logic tests once more, this time against the shrunk jar: what was cut away must not be missed.
val testOnly = sourceSets.test.get().runtimeClasspath - sourceSets.main.get().output -
    configurations.runtimeClasspath.get()
tasks.register<Test>("shrunkTest") {
    description = "Runs the logic tests against the one small jar."
    group = "verification"
    testClassesDirs = sourceSets.test.get().output.classesDirs
    classpath = files(smallJar) + testOnly
    exclude("**/*NetworkTest*")
    systemProperty("yuma.wireFixtures", layout.buildDirectory.dir("shrunk-wire").get().asFile.absolutePath)
    systemProperty("yuma.appSources", layout.projectDirectory.dir("../app/src/main").asFile.absolutePath)
}
tasks.register<Test>("shrunkNetworkTest") {
    description = "Network tests against the small jar; name them with --tests."
    group = "verification"
    testClassesDirs = sourceSets.test.get().output.classesDirs
    classpath = files(smallJar) + testOnly
    include("**/*NetworkTest*")
    testLogging { events("passed", "failed", "skipped"); showStandardStreams = true }
}
