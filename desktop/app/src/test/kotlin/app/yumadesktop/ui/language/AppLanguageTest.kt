/*
 * Yuma Desktop: unofficial desktop port of YumaPlayer.
 * GPL-3.0 License | Contributors: see git history
 */
package app.yumadesktop.ui.language

import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.asSkiaBitmap
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import app.yumadesktop.AppContent
import app.yumadesktop.settings.SYSTEM_DEFAULT
import app.yumadesktop.settings.SettingsStore
import app.yumadesktop.ui.shell.Navigator
import app.yumadesktop.ui.shell.Screen
import app.yumadesktop.ui.theme.ThemeSettings
import app.yumadesktop.ui.theme.themeSettings
import kotlinx.coroutines.runBlocking
import org.jetbrains.skia.EncodedImageFormat
import org.jetbrains.skia.Image
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.Locale

/** Task 5.2: the app language setting changes the text. */
@OptIn(ExperimentalTestApi::class)
class AppLanguageTest {
    @get:Rule
    val temp = TemporaryFolder()

    private val before = Locale.getDefault()
    private val settings by lazy { SettingsStore(File(temp.root, "s.preferences_pb")) }

    @After
    fun tearDown() {
        // Other tests read English strings.
        Locale.setDefault(before)
        runBlocking { settings.close() }
    }

    private fun ComposeUiTest.shot(name: String) {
        waitForIdle()
        val image = onAllNodes(isRoot()).onLast().captureToImage().asSkiaBitmap()
        val file = File("build/screenshots/$name.png").apply { parentFile.mkdirs() }
        file.writeBytes(Image.makeFromBitmap(image).encodeToData(EncodedImageFormat.PNG)!!.bytes)
    }

    private fun ComposeUiTest.waitForTitle(title: String) =
        waitUntil("title $title", 10_000) {
            onAllNodes(hasTestTag("screen-title") and hasText(title)).fetchSemanticsNodes().isNotEmpty()
        }

    /** Picks a language and waits until the app shows it: its arrival closes any open menu. */
    private fun ComposeUiTest.choose(language: String) {
        onNodeWithTag("setting-language").performScrollTo().performClick()
        waitUntil("menu", 10_000) { onAllNodes(hasTestTag("setting-language-$language")).fetchSemanticsNodes().isNotEmpty() }
        onNodeWithTag("setting-language-$language").performScrollTo().performClick()
        waitUntil("language $language", 10_000) { Locale.getDefault() == AppLanguages.localeOf(language) }
        waitForIdle()
    }

    @Test
    fun switchingTheLanguageChangesTheText() =
        runDesktopComposeUiTest(width = 1100, height = 800) {
            val navigator = Navigator().apply { navigate(Screen.Settings) }
            setContent {
                val theme by remember { settings.themeSettings }.collectAsState(ThemeSettings())
                AppContent(theme, navigator, settings = settings)
            }
            choose("en")
            waitForTitle("Settings")

            choose("zh-CN")
            waitForTitle("设置")
            assertEquals("zh", Locale.getDefault().language)
            shot("language-chinese")

            choose("ms") // Android has only a few Malay strings; the rest stays English.
            waitForTitle("Settings")
            onNodeWithTag("nav-back").assertExists()

            choose("de")
            waitForTitle("Einstellungen")

            choose("ar")
            shot("language-arabic")

            choose("en")
            waitForTitle("Settings")
            onNodeWithTag("screen-title").assertTextEquals("Settings")
        }

    @Test
    fun choicesBecomeLocales() {
        assertEquals(AppLanguages.system, AppLanguages.localeOf(SYSTEM_DEFAULT))
        assertEquals(AppLanguages.system, AppLanguages.localeOf("xx"))
        assertEquals("CN", AppLanguages.localeOf("zh-CN").country)
        assertEquals("he", AppLanguages.localeOf("he").language)
        assertTrue(AppLanguages.isRightToLeft(Locale.forLanguageTag("ar")))
        assertFalse(AppLanguages.isRightToLeft(Locale.forLanguageTag("ms")))
    }

    /** Every language offered has its text file, and every text file is offered. */
    @Test
    fun everyLanguageHasItsStrings() {
        val resources = File("src/main/composeResources")
        val folders =
            resources.listFiles { file -> file.name.startsWith("values-") }!!.map { it.name.removePrefix("values-") }.toSet()
        val expected =
            AppLanguages.choices
                .map { it.first }
                .filter { it != "en" }
                .map {
                    when (it) {
                        "pt-BR" -> "pt"
                        "zh-CN" -> "zh"
                        "zh-TW" -> "zh-rTW"
                        else -> it
                    }
                }.toSet()
        assertEquals(expected, folders)
    }
}
