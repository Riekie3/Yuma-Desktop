/*
 * Yuma Desktop: unofficial desktop port of YumaPlayer.
 * GPL-3.0 License | Contributors: see git history
 */
package app.yumadesktop.ui.theme

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.unit.dp
import app.yumadesktop.renderToPng
import app.yumadesktop.settings.DarkMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import javax.imageio.ImageIO

class ThemeTest {
    @Test
    fun darkAndLightSchemesDiffer() {
        val dark = yumaColorScheme(dark = true)
        val light = yumaColorScheme(dark = false)
        assertTrue(dark.surface.luminance() < 0.1f)
        assertTrue(light.surface.luminance() > 0.8f)
        assertNotEquals(dark.primary, light.primary)
    }

    @Test
    fun pureBlackOnlyChangesTheDarkScheme() {
        assertEquals(Color.Black, yumaColorScheme(dark = true, pureBlack = true).surface)
        assertEquals(Color.Black, yumaColorScheme(dark = true, pureBlack = true).background)
        assertNotEquals(Color.Black, yumaColorScheme(dark = true).surface)
        assertEquals(yumaColorScheme(dark = false).surface, yumaColorScheme(dark = false, pureBlack = true).surface)
    }

    @Test
    fun aSchemeIsWorkedOutOnceAndThenLookedUp() {
        val seed = Color(0xFF2266AA)
        val first = yumaColorScheme(dark = true, seed = seed)
        assertSame(first, yumaColorScheme(dark = true, seed = seed))
        assertNotEquals(first.primary, yumaColorScheme(dark = true, seed = Color(0xFFAA6622)).primary)
    }

    /** Done check of task 1.3: renders the test screen to build/screenshots (off-screen). */
    @Test
    fun rendersTestScreenInDarkLightAndPureBlack() {
        val folder = File("build/screenshots").apply { mkdirs() }
        val variants =
            mapOf(
                "theme-dark" to ThemeSettings(DarkMode.ON),
                "theme-light" to ThemeSettings(DarkMode.OFF),
                "theme-pure-black" to ThemeSettings(DarkMode.ON, pureBlack = true),
            )
        for ((name, settings) in variants) {
            val file = File(folder, "$name.png")
            file.delete()
            renderToPng(file.path, width = 900, height = 620) { ThemeShowcase(settings) }
            val image = ImageIO.read(file)
            val corner = Color(image.getRGB(2, 2))
            val expected = yumaColorScheme(settings.darkMode == DarkMode.ON, settings.pureBlack).surface
            assertEquals("$name background", expected, corner)
        }
    }
}

@Composable
private fun ThemeShowcase(settings: ThemeSettings) {
    YumaTheme(settings) {
        val colors = MaterialTheme.colorScheme
        val type = MaterialTheme.typography
        val yuma = LocalYumaColors.current
        Surface(Modifier.fillMaxSize()) {
            Column(Modifier.padding(32.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                Text("Yuma Desktop theme: $settings", style = type.labelLarge, color = yuma.textSecondary)
                Text("Headline medium: Rolling in the Deep", style = type.headlineMedium)
                Text("Title large: Adele, 21", style = type.titleLarge)
                Text("Title medium: Someone Like You", style = type.titleMedium)
                Text("Body large: The quick brown fox jumps over the lazy dog 0123456789", style = type.bodyLarge)
                Text("Body small, secondary: 中文 / 日本語 / 한국어 fallback", style = type.bodySmall, color = yuma.textSecondary)
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Swatch(colors.primary, "primary")
                    Swatch(colors.secondary, "second.")
                    Swatch(colors.tertiary, "tertiary")
                    Swatch(colors.primaryContainer, "p.cont.")
                    Swatch(colors.surfaceContainerLow, "cont.low")
                    Swatch(colors.surfaceContainerHighest, "cont.high")
                    Swatch(colors.error, "error")
                }
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Button(onClick = {}) { Text("Play") }
                    OutlinedButton(onClick = {}) { Text("Shuffle") }
                    TextButton(onClick = {}) { Text("More") }
                    FilterChip(selected = true, onClick = {}, label = { Text("Songs") })
                    FilterChip(selected = false, onClick = {}, label = { Text("Albums") })
                    Switch(checked = true, onCheckedChange = {})
                }
                LinearProgressIndicator(progress = { 0.4f }, modifier = Modifier.fillMaxWidth())
                Surface(
                    shape = MaterialTheme.shapes.medium,
                    color = yuma.glassBackground,
                    border = BorderStroke(1.dp, yuma.glassBorder),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text("Glass card (medium shape, 16 dp)", Modifier.padding(20.dp), color = yuma.textPrimary)
                }
                Surface(shape = MaterialTheme.shapes.large, color = yuma.cardBackgroundOpaque, modifier = Modifier.fillMaxWidth()) {
                    Text("Opaque card (large shape, 24 dp)", Modifier.padding(20.dp), color = yuma.textPrimary)
                }
            }
        }
    }
}

@Composable
private fun Swatch(
    color: Color,
    label: String,
) {
    Column {
        Box(Modifier.size(72.dp, 40.dp).background(color, MaterialTheme.shapes.extraSmall))
        Text(label, style = MaterialTheme.typography.labelSmall)
    }
}
