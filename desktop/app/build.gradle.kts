import org.jetbrains.compose.desktop.application.dsl.TargetFormat

plugins {
    alias(libs.plugins.kotlin.jvm)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.compose.compiler)
    alias(dlibs.plugins.compose.multiplatform)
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

    implementation(project(":core"))
    implementation(project(":core:innertube"))
    implementation(project(":cipher-api"))
    implementation(project(":morideobfuscator"))

    testImplementation(libs.junit)
    testImplementation(dlibs.compose.ui.test.junit4)
    testImplementation(libs.kotlinx.coroutines.test)
    testImplementation(libs.newpipe.extractor) // for the 0.7 fallback check
    testImplementation(libs.rhino) // 0.7: direct engine check
}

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

// Strings, icons and fonts live in src/main/composeResources (generated class: Res).
compose.resources {
    packageOfResClass = "app.yumadesktop.resources"
}

compose.desktop {
    application {
        mainClass = "app.yumadesktop.MainKt"
        // `./gradlew :app:run -PsmokeTest=8` opens the window and closes it after 8 s.
        providers.gradleProperty("smokeTest").orNull?.let { jvmArgs += "-Dyuma.smokeTest=$it" }
        providers.gradleProperty("smokeShot").orNull?.let { jvmArgs += "-Dyuma.smokeShot=$it" }
        nativeDistributions {
            targetFormats(TargetFormat.Msi, TargetFormat.Exe)
            packageName = "Yuma Desktop"
            packageVersion = "0.0.1"
            vendor = "Yuma Desktop contributors"
            description = "Unofficial desktop port of YumaPlayer"
        }
    }
}
