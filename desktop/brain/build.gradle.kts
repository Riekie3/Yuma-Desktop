// The brain of the Rust rebuild: the existing logic of Yuma Desktop, compiled without its window.
// The Kotlin files of :app are linked, never copied; stand-ins for the few names that live in
// window files are in src/main/kotlin/standin/. See docs/desktop/PLAN-RUST-REBUILD.md.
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
    kotlin.exclude(
        "app/yumadesktop/ui/**",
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

// The same files :app puts into its resources, because the logic reads them from there.
tasks.processResources {
    from(layout.projectDirectory.file("../../LICENSE")) {
        into("about")
        rename { "LICENSE.txt" }
    }
    from(layout.projectDirectory.file("../../.github/contributors.json")) { into("about") }
    from(layout.projectDirectory.file("../../app/src/main/assets/translator_languages.json")) { into("lyrics") }
}

dependencies {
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
}

// The database layout goes to build/, and SchemaTest compares it with the one :app keeps in git.
val schemas = layout.buildDirectory.dir("schemas")
ksp {
    arg("room.schemaLocation", schemas.get().asFile.absolutePath)
}
// Declared as an output, so that a build taken from Gradle's cache brings the layout back too.
tasks.matching { it.name == "kspKotlin" }.configureEach { outputs.dir(schemas) }

tasks.test {
    useJUnit()
    systemProperty("yuma.schemas.brain", schemas.get().asFile.absolutePath)
    systemProperty("yuma.schemas.app", layout.projectDirectory.dir("../app/schemas").asFile.absolutePath)
    inputs.dir(layout.projectDirectory.dir("../app/schemas"))
    testLogging.exceptionFormat = org.gradle.api.tasks.testing.logging.TestExceptionFormat.FULL
    testLogging.events("failed")
}

/** Makes a small Java with only the parts the brain needs (no window parts), with `jlink`. */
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
        modules =
            listOf(
                "java.base", "java.logging", "java.management", "java.naming", "java.net.http",
                "java.sql", "java.xml", "jdk.crypto.ec", "jdk.unsupported", "jdk.httpserver",
            )
        output = layout.buildDirectory.dir("java")
    }

tasks.register<Sync>("stage") {
    description = "Puts the jars and the small Java into desktop/rust/target/brain/."
    into(layout.projectDirectory.dir("../rust/target/brain"))
    into("lib") {
        from(tasks.jar)
        from(configurations.runtimeClasspath)
    }
    into("java") { from(runtime) }
    duplicatesStrategy = DuplicatesStrategy.FAIL // two jars with one name would lose one of them
}
