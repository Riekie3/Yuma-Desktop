/*
 * Yuma Desktop: unofficial desktop port of YumaPlayer.
 * GPL-3.0 License | Contributors: see git history
 */
package app.yumadesktop.brain

import androidx.compose.ui.graphics.Color
import app.yumadesktop.brain.topics.colorsOf
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * `theme/colors-1.5.0.json` was written by the old app itself (its `yumaColorScheme` with Compose),
 * once, for 6 cover colours × dark, light and pure black.
 */
class ThemeColorsTest {
    @Test
    fun everyColourIsTheOldAppsColour() {
        val text = javaClass.getResourceAsStream("/theme/colors-1.5.0.json")!!.use { it.readBytes().decodeToString() }
        val looks = Json.parseToJsonElement(text).jsonObject
        assertEquals(18, looks.size)
        for ((name, expected) in looks) {
            val (seed, look) = name.split(" ")
            val made = colorsOf(dark = look != "light", pureBlack = look == "black", seed = Color(0xFF000000 or seed.toLong(16)))
            assertEquals(name, expected.jsonObject.mapValues { it.value.jsonPrimitive.content }, made)
        }
    }
}
