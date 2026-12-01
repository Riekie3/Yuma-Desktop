/*
 * Yuma Desktop: unofficial desktop port of YumaPlayer.
 * GPL-3.0 License | Contributors: see git history
 */
package app.yumadesktop.ui.settings

import androidx.compose.ui.graphics.asSkiaBitmap
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import app.yumadesktop.AppContent
import app.yumadesktop.account.AccountStore
import app.yumadesktop.account.BrowserRuntime
import app.yumadesktop.account.SignInController
import app.yumadesktop.data.db.MusicDatabase
import app.yumadesktop.potoken.PoTokenSettings
import app.yumadesktop.potoken.poTokenSettings
import app.yumadesktop.settings.SettingsStore
import app.yumadesktop.sync.FakeYtmApi
import app.yumadesktop.sync.SyncController
import app.yumadesktop.sync.SyncRecordStore
import app.yumadesktop.sync.YtmSync
import app.yumadesktop.sync.playlistItem
import app.yumadesktop.sync.songItem
import app.yumadesktop.ui.shell.Navigator
import app.yumadesktop.ui.shell.Screen
import app.yumadesktop.ui.theme.ThemeSettings
import app.yumadesktop.youtube.AccountApi
import app.yumadesktop.youtube.YouTubeSession
import kotlinx.coroutines.runBlocking
import moe.rukamori.archivetune.innertube.YouTube
import moe.rukamori.archivetune.innertube.models.AccountInfo
import moe.rukamori.archivetune.innertube.network.PlaybackAuthState
import okhttp3.OkHttpClient
import org.jetbrains.skia.EncodedImageFormat
import org.jetbrains.skia.Image
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.Locale

@OptIn(ExperimentalTestApi::class)
class AccountSettingsUiTest {
    @get:Rule
    val temp = TemporaryFolder()

    private val settings by lazy { SettingsStore(File(temp.root, "s.preferences_pb")) }
    private val accounts by lazy { File(temp.root, "accounts") }
    private val session by lazy {
        // The cookie decides which made-up account answers.
        val api =
            object : AccountApi {
                private fun second() = YouTube.authState.cookie.orEmpty().contains("second")

                override suspend fun dataSyncId() = Result.success(if (second()) "fake-second" else "fake-channel")

                override suspend fun accountInfo() =
                    Result.success(
                        if (second()) {
                            AccountInfo("Second Listener", "second@example.com", "@second", null)
                        } else {
                            AccountInfo("Test Listener", "listener@example.com", "@listener", null)
                        },
                    )
            }
        YouTubeSession(settings, Locale.US, AccountStore(accounts), api) { Result.success("visitor") }
    }
    private val signIn by lazy {
        SignInController(session, BrowserRuntime(File(temp.root, "kcef"), File(temp.root, "profile"), { OkHttpClient() })) {
            error("no browser in this test")
        }
    }

    @After
    fun tearDown() {
        signIn.close()
        runBlocking { settings.close() }
        YouTube.authState = PlaybackAuthState()
    }

    private fun ComposeUiTest.openPage(page: String) {
        waitUntil(page, 10_000) { onAllNodes(hasTestTag("settings-page-$page")).fetchSemanticsNodes().isNotEmpty() }
        onNodeWithTag("settings-page-$page").performClick()
        waitForIdle()
    }

    private fun ComposeUiTest.shot(name: String) {
        waitForIdle()
        // With a dialog open it is its own (last) root, and that is what is pictured.
        val image = onAllNodes(isRoot()).onLast().captureToImage().asSkiaBitmap()
        val file = File("build/screenshots/$name.png").apply { parentFile.mkdirs() }
        file.writeBytes(Image.makeFromBitmap(image).encodeToData(EncodedImageFormat.PNG)!!.bytes)
    }

    private fun ComposeUiTest.waitForTag(tag: String) =
        waitUntil(tag, 10_000) { onAllNodes(androidx.compose.ui.test.hasTestTag(tag)).fetchSemanticsNodes().isNotEmpty() }

    @Test
    fun pasteACookieSeeTheAccountAndSignOut() =
        runDesktopComposeUiTest(width = 1000, height = 700) {
            val navigator = Navigator().apply { navigate(Screen.Settings) }
            setContent { AppContent(ThemeSettings(), navigator, settings = settings, youTube = session, signIn = signIn) }
            openPage("accounts")
            waitForTag("account-sign-in")
            shot("account-signed-out")

            // Asks before the download, with its size.
            onNodeWithTag("account-sign-in").performClick()
            waitForTag("dialog-confirm")
            onNodeWithTag("dialog-confirm").assertTextEquals("Download")
            waitUntil("size", 10_000) { onAllNodes(hasText("268 MB to download", substring = true)).fetchSemanticsNodes().isNotEmpty() }
            shot("account-download-question")
            onNodeWithTag("dialog-cancel").performClick()
            waitUntil("closed", 10_000) { signIn.state.value == SignInController.State.Idle }

            // Something that isn't a sign-in cookie is refused.
            onNodeWithTag("account-paste-cookie").performClick()
            waitForTag("account-cookie-field")
            onNodeWithTag("account-cookie-field").performTextInput("SID=only; YSC=x")
            onNodeWithTag("dialog-confirm").performClick()
            waitForTag("account-problem")
            onNodeWithTag("account-problem").assertTextContains("not a YouTube sign-in cookie", substring = true)
            onNodeWithTag("dialog-confirm").performClick()

            // A sign-in cookie works; what was typed stays hidden.
            onNodeWithTag("account-paste-cookie").performClick()
            waitForTag("account-cookie-field")
            onNodeWithTag("account-cookie-field").performTextInput("SAPISID=fake; SID=fake")
            val onScreen = onNodeWithTag("account-cookie-field").fetchSemanticsNode().config[SemanticsProperties.EditableText]
            assertFalse(onScreen.text.contains("SAPISID"))
            onNodeWithTag("dialog-confirm").performClick()
            waitForTag("account-name")
            onNodeWithTag("account-name").assertTextEquals("Test Listener")
            waitUntil("details", 10_000) { onAllNodes(hasText("listener@example.com", substring = true)).fetchSemanticsNodes().isNotEmpty() }
            onAllNodes(hasText("Signed in with a pasted cookie")).fetchSemanticsNodes().let { assertEquals(1, it.size) }
            shot("account-signed-in")

            onNodeWithTag("account-sign-out").performClick()
            onNodeWithTag("dialog-confirm").performClick()
            waitForTag("account-sign-in")
            assertFalse(File(accounts, AccountStore.FILE_NAME).exists())
            assertNull(YouTube.authState.cookie)
        }

    @Test
    fun addASecondAccountSwitchAndRemove() =
        runDesktopComposeUiTest(width = 1000, height = 900) {
            val navigator = Navigator().apply { navigate(Screen.Settings) }
            setContent { AppContent(ThemeSettings(), navigator, settings = settings, youTube = session, signIn = signIn) }
            openPage("accounts")
            waitForTag("account-paste-cookie")

            fun paste(cookie: String) {
                onNodeWithTag("account-paste-cookie").performScrollTo().performClick()
                waitForTag("account-cookie-field")
                onNodeWithTag("account-cookie-field").performTextInput(cookie)
                onNodeWithTag("dialog-confirm").performClick()
            }

            fun waitForName(name: String) =
                waitUntil(name, 10_000) {
                    onAllNodes(androidx.compose.ui.test.hasTestTag("account-name") and hasText(name)).fetchSemanticsNodes().isNotEmpty()
                }

            paste("SAPISID=fake; SID=fake")
            waitForName("Test Listener")
            waitForTag("account-add")
            paste("SAPISID=second; SID=second")
            waitForName("Second Listener")
            waitForTag("saved-account")
            shot("account-two")

            onNodeWithTag("account-switch").performScrollTo().performClick()
            waitForName("Test Listener")
            assertEquals("SAPISID=fake; SID=fake", YouTube.authState.cookie)

            onNodeWithTag("account-remove").performScrollTo().performClick()
            waitForTag("dialog-confirm")
            onNodeWithTag("dialog-confirm").performClick()
            waitUntil("removed", 10_000) { session.savedAccounts.value.size == 1 }
            waitUntil("row gone", 10_000) {
                onAllNodes(androidx.compose.ui.test.hasTestTag("saved-account")).fetchSemanticsNodes().isEmpty()
            }
            assertEquals("SAPISID=fake; SID=fake", YouTube.authState.cookie)
        }

    @Test
    fun syncNowShowsWhatCameAndPlaylistsCanBeChosen() {
        val database = MusicDatabase.open(File(temp.root, "db"))
        val api =
            FakeYtmApi().apply {
                liked = listOf(songItem("a"), songItem("b"))
                playlists = listOf(playlistItem("PLroad"))
            }
        val sync = SyncController(session, YtmSync(database, api, SyncRecordStore(File(temp.root, "sync.json"))), database)
        try {
            runDesktopComposeUiTest(width = 1000, height = 900) {
                val navigator = Navigator().apply { navigate(Screen.Settings) }
                setContent {
                    AppContent(ThemeSettings(), navigator, settings = settings, youTube = session, signIn = signIn, sync = sync)
                }
                openPage("accounts")
                waitForTag("account-paste-cookie")
                onNodeWithTag("account-paste-cookie").performClick()
                waitForTag("account-cookie-field")
                onNodeWithTag("account-cookie-field").performTextInput("SAPISID=fake; SID=fake")
                onNodeWithTag("dialog-confirm").performClick()
                waitForTag("account-sync-now")
                onNodeWithTag("account-sync-switch").assertIsOn()

                onNodeWithTag("account-sync-now").performScrollTo().performClick()
                waitForTag("sync-status")
                onNodeWithTag("sync-status").assertTextContains("Liked songs: 2", substring = true)
                onNodeWithTag("sync-status").assertTextContains("playlists: 1", substring = true)
                shot("account-synced")

                onNodeWithTag("account-choose-playlists").performScrollTo().performClick()
                waitForTag("sync-playlist")
                onNodeWithTag("sync-playlist").assertIsOff().performClick()
                onNodeWithTag("sync-playlist").assertIsOn()
                shot("account-choose-playlists")
                onNodeWithTag("dialog-confirm").performClick()
                waitUntil("saved", 10_000) { session.savedAccounts.value.single().selectedPlaylists == setOf("PLroad") }

                onNodeWithTag("account-sync-switch").performScrollTo().performClick()
                waitUntil("off", 10_000) { !session.savedAccounts.value.single().ytmSync }
                onNodeWithTag("account-sync-now").assertIsNotEnabled()
            }
        } finally {
            sync.close()
            database.close()
        }
    }

    @Test
    fun tokenSwitchesAreOffAndSaved() =
        runDesktopComposeUiTest(width = 1000, height = 900) {
            val navigator = Navigator().apply { navigate(Screen.Settings) }
            setContent { AppContent(ThemeSettings(), navigator, settings = settings, youTube = session, signIn = signIn) }
            openPage("accounts")
            waitForTag("setting-web-po-token")
            // No browser in this test: the section says when tokens start working.
            waitUntil("hint", 10_000) { onAllNodes(hasText("after the first sign-in", substring = true)).fetchSemanticsNodes().isNotEmpty() }
            waitForIdle()
            onNodeWithTag("setting-web-po-token").performScrollTo().assertIsOff().performClick()
            waitUntil("first saved", 10_000) { runBlocking { settings.poTokenSettings() }.webClientPoTokenEnabled }
            onNodeWithTag("setting-use-visitor-data").performScrollTo().assertIsOff().performClick()
            waitUntil("both saved", 10_000) { runBlocking { settings.poTokenSettings() } == PoTokenSettings(true, true) }
            onNodeWithTag("setting-web-po-token").assertIsOn()
            shot("settings-po-token")
        }
}
