// The existing logic of Yuma Desktop, compiled without its window. The files are linked, not copied.
plugins { alias(libs.plugins.kotlin.jvm); alias(libs.plugins.kotlin.serialization); alias(dlibs.plugins.ksp) }
kotlin { jvmToolchain(21) }
sourceSets.main {
    kotlin.srcDir("../../app/src/main/kotlin")
    kotlin.exclude("app/yumadesktop/ui/**", "app/yumadesktop/Main.kt", "app/yumadesktop/Smoke*.kt", "app/yumadesktop/Perf*.kt",
        "app/yumadesktop/di/**", "app/yumadesktop/search/SearchScreen.kt", "app/yumadesktop/search/ResultRow.kt",
        "app/yumadesktop/account/BrowserRuntime.kt", "app/yumadesktop/account/SignInBrowser.kt", "app/yumadesktop/potoken/BotGuardEngine.kt",
        "app/yumadesktop/download/SavedCovers.kt", "app/yumadesktop/platform/QuickStart.kt", "app/yumadesktop/platform/WindowsWindowFrame.kt")
}
ksp { arg("room.schemaLocation", "$projectDir/schemas") }
dependencies {
    implementation(libs.kotlinx.serialization.json); implementation(dlibs.koin.core); implementation(dlibs.datastore.preferences.core)
    implementation(dlibs.room.runtime); implementation(dlibs.sqlite.bundled); ksp(dlibs.room.compiler)
    implementation(dlibs.jna); implementation(libs.apache.lang3); implementation(libs.ktor.client.core); implementation(libs.ktor.client.okhttp)
    implementation(libs.ktor.client.content.negotiation); implementation(libs.ktor.serialization.json); implementation(libs.kuromoji.ipadic)
    for (p in listOf(":core", ":core:innertube", ":cipher-api", ":morideobfuscator", ":spotifycore", ":lastfm", ":lyrics:betterlyrics", ":lyrics:kugou",
        ":lyrics:lrclib", ":lyrics:simpmusic", ":lyrics:unison", ":lyrics:youlyplus")) implementation(project(p))
}
// Writes the class path the example program needs.
tasks.register("cp") { val c = sourceSets["main"].runtimeClasspath; dependsOn(c); doLast { file("cp.txt").writeText(c.asPath) }; notCompatibleWithConfigurationCache("spike") }
