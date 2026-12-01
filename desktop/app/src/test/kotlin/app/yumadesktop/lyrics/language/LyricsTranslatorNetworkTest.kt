/*
 * Yuma Desktop: unofficial desktop port of YumaPlayer.
 * GPL-3.0 License | Contributors: see git history
 */
package app.yumadesktop.lyrics.language

import app.yumadesktop.network.AppNetwork
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertTrue
import org.junit.Test

/** The real translation services (task 6.5), asked about two made-up Spanish lines. */
class LyricsTranslatorNetworkTest {
    @Test
    fun spanishLinesComeBackInEnglish() =
        runBlocking {
            val lines = listOf("El gato duerme en la casa", "", "Mañana vamos a la playa")
            val translated = LyricsTranslator(AppNetwork().calls, null).translate(lines, "ENGLISH", "network")
            translated.forEach { (index, text) -> println("${lines[index]} -> $text") }
            assertTrue("$translated", translated[0].orEmpty().contains("cat", ignoreCase = true))
            assertTrue("$translated", translated[2].orEmpty().contains("beach", ignoreCase = true))
        }
}
