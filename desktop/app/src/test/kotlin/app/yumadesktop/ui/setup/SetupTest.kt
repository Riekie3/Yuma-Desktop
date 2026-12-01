/*
 * Yuma Desktop: unofficial desktop port of YumaPlayer.
 * GPL-3.0 License | Contributors: see git history
 */
package app.yumadesktop.ui.setup

import androidx.compose.material3.Text
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asSkiaBitmap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import app.yumadesktop.account.AccountStore
import app.yumadesktop.account.BrowserRuntime
import app.yumadesktop.account.SignInController
import app.yumadesktop.settings.AppLanguageKey
import app.yumadesktop.settings.DarkMode
import app.yumadesktop.settings.DarkModeKey
import app.yumadesktop.settings.OnboardingCompletedKey
import app.yumadesktop.settings.SettingsStore
import app.yumadesktop.ui.theme.ThemeSettings
import app.yumadesktop.ui.theme.themeSettings
import app.yumadesktop.youtube.YouTubeSession
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import org.jetbrains.skia.EncodedImageFormat
import org.jetbrains.skia.Image
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.Locale

/** Task 5.13's done check: a fresh data folder shows setup once. */
@OptIn(ExperimentalTestApi::class)
class SetupTest {
    @get:Rule
    val temp = TemporaryFolder()

    private val file by lazy { File(temp.root, "s.preferences_pb") }
    private val systemLocale = Locale.getDefault()

    @org.junit.After
    fun restoreLanguage() = Locale.setDefault(systemLocale)

    private fun ComposeUiTest.waitForTag(tag: String) =
        waitUntil(tag, 10_000) { onAllNodes(hasTestTag(tag)).fetchSemanticsNodes().isNotEmpty() }

    private fun ComposeUiTest.tap(tag: String) {
        waitForTag(tag)
        onNodeWithTag(tag).performClick()
        waitForIdle()
    }

    private fun ComposeUiTest.shot(name: String) {
        waitForIdle()
        val image = onAllNodes(isRoot()).onLast().captureToImage().asSkiaBitmap()
        val target = File("build/screenshots/$name.png").apply { parentFile.mkdirs() }
        target.writeBytes(Image.makeFromBitmap(image).encodeToData(EncodedImageFormat.PNG)!!.bytes)
    }

    /** One start of the app: reads whether setup is needed, as `main` does. */
    private fun start(
        settings: SettingsStore,
        block: ComposeUiTest.() -> Unit,
    ) = runDesktopComposeUiTest(width = 1100, height = 780) {
        val needed = runBlocking { settings.get(OnboardingCompletedKey) != true }
        val session = YouTubeSession(settings, Locale.US, AccountStore(File(temp.root, "accounts"))) { Result.success("visitor") }
        val runtime = BrowserRuntime(File(temp.root, "kcef"), File(temp.root, "profile"), { OkHttpClient() })
        val signIn = SignInController(session, runtime) { error("no browser in this test") }
        try {
            setContent {
                val theme by remember { settings.themeSettings }.collectAsState(ThemeSettings())
                FirstRun(settings, needed, setup = { SetupScreen(theme, settings, session, signIn) }) {
                    Text("the app", Modifier.testTag("the-app"))
                }
            }
            block()
        } finally {
            signIn.close()
        }
    }

    private fun ComposeUiTest.appShown() = onAllNodesWithTag("the-app").fetchSemanticsNodes().isNotEmpty()

    @Test
    fun aFreshFolderShowsSetupOnceAndKeepsTheChoices() {
        val first = SettingsStore(file)
        start(first) {
            waitForTag("setup-step-0")
            shot("setup-welcome")
            // A new language redraws the step in that language and stays on it.
            tap("setting-language")
            onNodeWithTag("setting-language-ja").performScrollTo().performClick()
            waitUntil("saved", 10_000) { runBlocking { first.get(AppLanguageKey) } == "ja" }
            waitUntil("shown", 10_000) { Locale.getDefault().language == "ja" }
            waitForIdle()
            tap("setup-next")
            waitForTag("setup-step-1")
            tap("setting-dark-mode-OFF")
            waitUntil("light", 10_000) { runBlocking { first.get(DarkModeKey) } == DarkMode.OFF.name }
            shot("setup-theme")
            tap("setup-back")
            waitForTag("setup-step-0")
            tap("setup-next")
            tap("setup-next")
            waitForTag("account-sign-in")
            shot("setup-sign-in")
            assertNull("not finished yet", runBlocking { first.get(OnboardingCompletedKey) })
            tap("setup-next") // without signing in
            waitUntil("the app", 10_000) { appShown() }
        }
        runBlocking { first.close() }

        val second = SettingsStore(file)
        start(second) {
            waitForIdle()
            waitUntil("straight to the app", 10_000) { appShown() }
            assertEquals(0, onAllNodesWithTag("setup").fetchSemanticsNodes().size)
        }
        runBlocking { second.close() }
    }

    @Test
    fun closingHalfWayShowsItAgainAndSkippingEndsIt() {
        val first = SettingsStore(file)
        start(first) {
            tap("setup-next")
            waitForTag("setup-step-1")
        }
        runBlocking { first.close() }

        val second = SettingsStore(file)
        start(second) {
            waitForTag("setup-step-0")
            waitUntil("the English text", 10_000) {
                onAllNodes(hasText("Welcome to Yuma")).fetchSemanticsNodes().isNotEmpty()
            }
            tap("setup-skip")
            waitUntil("the app", 10_000) { appShown() }
            assertEquals(true, runBlocking { second.get(OnboardingCompletedKey) })
        }
        runBlocking { second.close() }
    }
}
