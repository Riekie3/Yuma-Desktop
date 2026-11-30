plugins {
    alias(libs.plugins.kotlin.jvm) apply false
    alias(libs.plugins.kotlin.serialization) apply false
    alias(libs.plugins.compose.compiler) apply false
    alias(dlibs.plugins.compose.multiplatform) apply false
    alias(dlibs.plugins.ksp) apply false
}

// The same compiler flag the upstream root build gives every module.
subprojects {
    tasks.withType<org.jetbrains.kotlin.gradle.tasks.KotlinCompile>().configureEach {
        compilerOptions.freeCompilerArgs.add("-Xconsistent-data-class-copy-visibility")
    }
}
