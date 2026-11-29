/*
 * Yuma Desktop: unofficial desktop port of YumaPlayer.
 * GPL-3.0 License | Contributors: see git history
 */
package app.yumadesktop

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.use
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.application
import androidx.compose.ui.window.rememberWindowState
import app.yumadesktop.di.appModules
import app.yumadesktop.platform.AppPaths
import app.yumadesktop.platform.Log
import app.yumadesktop.platform.RotatingFileLog
import app.yumadesktop.settings.SettingsStore
import app.yumadesktop.ui.theme.ThemeSettings
import app.yumadesktop.ui.theme.YumaTheme
import app.yumadesktop.ui.theme.themeSettings
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.jetbrains.skia.EncodedImageFormat
import org.koin.core.context.startKoin
import org.koin.core.context.stopKoin
import java.io.File
import kotlin.system.exitProcess

const val APP_NAME = "Yuma Desktop"

/** `-Dyuma.smokeTest=<seconds>` closes the window automatically (used by checks). */
private val smokeTestSeconds: Long? = System.getProperty("yuma.smokeTest")?.toLongOrNull()

/**
 * `-Dyuma.smokeShot=<file.png>` renders the app content off-screen to a PNG.
 * Off-screen on purpose: a screen capture could include whatever else is on the user's screen.
 */
private val smokeShotPath: String? = System.getProperty("yuma.smokeShot")

@Composable
fun AppContent(theme: ThemeSettings = ThemeSettings()) {
    YumaTheme(theme) {
        Surface(Modifier.fillMaxSize()) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text(APP_NAME, style = MaterialTheme.typography.headlineMedium)
            }
        }
    }
}

/** Renders [content] off-screen at [width]x[height] px and saves it as a PNG. */
fun renderToPng(path: String, width: Int = 1200, height: Int = 780, content: @Composable () -> Unit) {
    ImageComposeScene(width, height, content = content).use { scene ->
        scene.render() // first frame
        val image = scene.render(100_000_000L) // after 100 ms of animations
        val data = image.encodeToData(EncodedImageFormat.PNG) ?: error("PNG encoding failed")
        File(path).writeBytes(data.bytes)
    }
}

fun main() {
    val startNanos = System.nanoTime()
    val paths = AppPaths.resolve().also { it.createDirectories() }
    Log.install(RotatingFileLog(paths.logs))
    Thread.setDefaultUncaughtExceptionHandler { thread, error ->
        Log.e("crash", "Uncaught error on thread ${thread.name}", error)
        Log.flush()
    }
    Log.i("app", "$APP_NAME starting (Java ${System.getProperty("java.version")}), data folder ${paths.root}")
    val koin = startKoin { modules(appModules(paths)) }.koin
    val settings = koin.get<SettingsStore>()
    // Read before the window opens (a tiny file), so the first frame already has the right theme.
    val initialTheme = runBlocking { settings.themeSettings.first() }

    application(exitProcessOnExit = false) {
        val state = rememberWindowState(size = DpSize(1200.dp, 780.dp))
        Window(onCloseRequest = ::exitApplication, title = APP_NAME, state = state) {
            window.minimumSize = java.awt.Dimension(900, 600)
            val theme by remember { settings.themeSettings }.collectAsState(initialTheme)
            AppContent(theme)
            LaunchedEffect(Unit) {
                withFrameNanos {} // first frame drawn
                val ms = (System.nanoTime() - startNanos) / 1_000_000
                delay(300) // the window applies its size just after the first frame
                Log.i("app", "Window '${window.title}' ready after $ms ms, size ${window.width}x${window.height}")
                smokeShotPath?.let { path ->
                    delay(500)
                    runCatching { renderToPng(path) { AppContent(theme) } }
                        .onSuccess { Log.i("app", "Screenshot saved: $path") }
                        .onFailure { Log.e("app", "Screenshot failed", it) }
                }
                smokeTestSeconds?.let {
                    delay(it * 1000)
                    exitApplication()
                }
            }
        }
    }

    Log.i("app", "$APP_NAME closed")
    stopKoin()
    Log.close()
    exitProcess(0)
}
