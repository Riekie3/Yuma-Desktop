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
    implementation(dlibs.coroutines.swing)

    implementation(project(":core"))
    implementation(project(":core:innertube"))

    testImplementation(libs.junit)
    testImplementation(libs.kotlinx.coroutines.test)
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
