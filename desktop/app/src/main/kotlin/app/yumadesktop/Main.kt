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
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.use
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.application
import androidx.compose.ui.window.rememberWindowState
import kotlinx.coroutines.delay
import org.jetbrains.skia.EncodedImageFormat
import java.io.File

const val APP_NAME = "Yuma Desktop"

/** `-Dyuma.smokeTest=<seconds>` closes the window automatically (used by checks). */
private val smokeTestSeconds: Long? = System.getProperty("yuma.smokeTest")?.toLongOrNull()

/**
 * `-Dyuma.smokeShot=<file.png>` renders the app content off-screen to a PNG.
 * Off-screen on purpose: a screen capture could include whatever else is on the user's screen.
 */
private val smokeShotPath: String? = System.getProperty("yuma.smokeShot")

@Composable
fun AppContent() {
    MaterialTheme(colorScheme = darkColorScheme()) {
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

fun main() = application {
    val state = rememberWindowState(size = DpSize(1200.dp, 780.dp))
    Window(onCloseRequest = ::exitApplication, title = APP_NAME, state = state) {
        window.minimumSize = java.awt.Dimension(900, 600)
        AppContent()
        LaunchedEffect(Unit) {
            delay(1500) // let the first frames render
            println("YUMA: window shown: '${window.title}' ${window.width}x${window.height}")
            smokeShotPath?.let { path ->
                runCatching { renderToPng(path) { AppContent() } }
                    .onSuccess { println("YUMA: screenshot saved: $path") }
                    .onFailure { println("YUMA: screenshot failed: $it") }
            }
            smokeTestSeconds?.let {
                delay(it * 1000)
                exitApplication()
            }
        }
    }
}
