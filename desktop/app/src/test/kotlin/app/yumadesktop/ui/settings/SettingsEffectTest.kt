/*
 * Yuma Desktop: unofficial desktop port of YumaPlayer.
 * GPL-3.0 License | Contributors: see git history
 */
package app.yumadesktop.ui.settings

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asSkiaBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import androidx.datastore.preferences.core.Preferences
import app.yumadesktop.AppContent
import app.yumadesktop.account.AccountStore
import app.yumadesktop.di.appModules
import app.yumadesktop.history.historySettings
import app.yumadesktop.library.TestLibrary
import app.yumadesktop.online.FakeOnlineApi
import app.yumadesktop.online.HomeController
import app.yumadesktop.online.OnlinePages
import app.yumadesktop.platform.AppPaths
import app.yumadesktop.potoken.poTokenSettings
import app.yumadesktop.search.SearchHistory
import app.yumadesktop.settings.BlurRadiusKey
import app.yumadesktop.settings.ContentCountryKey
import app.yumadesktop.settings.ContentLanguageKey
import app.yumadesktop.settings.DisableBlurKey
import app.yumadesktop.settings.HideVideoKey
import app.yumadesktop.settings.HistoryDurationKey
import app.yumadesktop.settings.MaxImageCacheSizeKey
import app.yumadesktop.settings.PauseListenHistoryKey
import app.yumadesktop.settings.SettingsStore
import app.yumadesktop.settings.SponsorBlockApiUrlKey
import app.yumadesktop.settings.UseVisitorDataKey
import app.yumadesktop.settings.WebClientPoTokenEnabledKey
import app.yumadesktop.sponsorblock.DEFAULT_SPONSOR_BLOCK_API_URL
import app.yumadesktop.sponsorblock.SponsorBlockCategory
import app.yumadesktop.sponsorblock.sponsorBlockSettings
import app.yumadesktop.ui.images.createImageLoader
import app.yumadesktop.ui.shell.Navigator
import app.yumadesktop.ui.shell.Screen
import app.yumadesktop.ui.shell.ShellState
import app.yumadesktop.ui.theme.ThemeSettings
import app.yumadesktop.ui.theme.YumaTheme
import app.yumadesktop.ui.theme.themeSettings
import app.yumadesktop.ui.yds.glassPanel
import app.yumadesktop.ui.yds.stripes
import app.yumadesktop.youtube.YouTubeSession
import app.yumadesktop.youtube.contentChoices
import coil3.ImageLoader
import dev.chrisbanes.haze.hazeSource
import dev.chrisbanes.haze.rememberHazeState
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import moe.rukamori.archivetune.innertube.YouTube
import org.jetbrains.skia.EncodedImageFormat
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.koin.dsl.koinApplication
import java.io.File
import java.util.Locale
import java.util.concurrent.CopyOnWriteArrayList
import org.jetbrains.skia.Image as SkiaImage

/** Task 5.12's done check: every setting changes what the app does. */
@OptIn(ExperimentalTestApi::class)
class SettingsEffectTest {
    @get:Rule
    val temp = TemporaryFolder()

    private val settings by lazy { SettingsStore(File(temp.root, "s.preferences_pb")) }
    private val navigator = Navigator().apply { navigate(Screen.Settings) }
    private val opened = CopyOnWriteArrayList<File>()
    private val images by lazy { createImageLoader(File(temp.root, "cache")) }
    private val storage by lazy { AppStorage({ images }, temp.root, open = { opened += it }) }

    @After
    fun tearDown() = runBlocking { settings.close() }

    private fun <T> saved(read: suspend (SettingsStore) -> T): T = runBlocking { read(settings) }

    private fun saved(): Preferences = saved { it.data.first() }

    private fun ComposeUiTest.waitForTag(tag: String) =
        waitUntil(tag, 10_000) { onAllNodes(hasTestTag(tag)).fetchSemanticsNodes().isNotEmpty() }

    private fun ComposeUiTest.openPage(page: String) {
        waitForTag("settings-page-$page")
        onNodeWithTag("settings-page-$page").performClick()
        waitForIdle()
    }

    private fun ComposeUiTest.tap(tag: String) {
        waitForTag(tag)
        onNodeWithTag(tag).performScrollTo().performClick()
        waitForIdle()
    }

    private fun ComposeUiTest.shot(name: String) {
        waitForIdle()
        val image = onAllNodes(isRoot()).onLast().captureToImage().asSkiaBitmap()
        val file = File("build/screenshots/$name.png").apply { parentFile.mkdirs() }
        file.writeBytes(SkiaImage.makeFromBitmap(image).encodeToData(EncodedImageFormat.PNG)!!.bytes)
    }

    @Test
    fun theBlurSliderSetsTheStrengthAndRestsWhileBlurIsOff() =
        runDesktopComposeUiTest(width = 1100, height = 780) {
            setContent { AppContent(ThemeSettings(), navigator, settings = settings) }
            waitForTag("setting-blur-radius")
            // It rests until the saved settings have been read.
            waitUntil("read", 10_000) {
                SemanticsProperties.Disabled !in onNodeWithTag("setting-blur-radius").fetchSemanticsNode().config
            }
            onNodeWithTag("setting-blur-radius").performScrollTo().assertIsEnabled()
            onNodeWithTag("setting-blur-radius").performSemanticsAction(SemanticsActions.SetProgress) { it(40f) }
            waitUntil("saved", 10_000) { saved()[BlurRadiusKey] == 40f }
            assertEquals(40f, saved { it.themeSettings.first() }.blurRadius)
            shot("settings-appearance")
            tap("setting-disable-blur")
            waitUntil("off", 10_000) { saved()[DisableBlurKey] == true }
            waitForIdle()
            onNodeWithTag("setting-blur-radius").performScrollTo().assertIsNotEnabled()
        }

    @Test
    fun theBlurStrengthChangesWhatGlassLooksLike() {
        fun pixels(radius: Float): ByteArray {
            var result = ByteArray(0)
            runDesktopComposeUiTest(width = 200, height = 200) {
                setContent {
                    YumaTheme(ThemeSettings(blurRadius = radius)) {
                        val haze = rememberHazeState()
                        Box(Modifier.fillMaxSize()) {
                            Image(
                                stripes(listOf(Color.Red, Color.White, Color.Blue, Color.Black)),
                                contentDescription = null,
                                contentScale = ContentScale.FillBounds,
                                modifier = Modifier.fillMaxSize().hazeSource(haze),
                            )
                            Box(Modifier.fillMaxSize().glassPanel(haze))
                        }
                    }
                }
                waitForIdle()
                val bitmap = onAllNodes(isRoot()).onLast().captureToImage().asSkiaBitmap()
                result = bitmap.readPixels()!!
            }
            return result
        }
        val weak = pixels(4f)
        assertArrayEquals("the same strength draws the same", weak, pixels(4f))
        assertFalse("a stronger blur draws something else", weak.contentEquals(pixels(40f)))
    }

    @Test
    fun theContentLanguageAndCountryChangeWhatIsAsked() =
        runDesktopComposeUiTest(width = 1100, height = 780) {
            setContent { AppContent(ThemeSettings(), navigator, settings = settings) }
            openPage("content")
            tap("setting-content-language")
            tap("setting-content-language-ja")
            tap("setting-content-country")
            tap("setting-content-country-MY")
            waitUntil("saved", 10_000) { saved()[ContentLanguageKey] == "ja" && saved()[ContentCountryKey] == "MY" }
            val session =
                YouTubeSession(settings, Locale.US, AccountStore(File(temp.root, "accounts"))) { Result.success("visitor") }
            runBlocking { session.prepare() }
            assertEquals("ja", YouTube.locale.hl)
            assertEquals("MY", YouTube.locale.gl)
            shot("settings-content")
        }

    @Test
    fun homeIsReadAgainInANewLanguage() {
        val library = TestLibrary(temp.newFolder("library"))
        val api = FakeOnlineApi()
        val home = HomeController(api, library.library, reloadOn = settings.contentChoices)
        try {
            fun asked() = api.calls.count { it.startsWith("home") }
            home.show()
            runBlocking { withTimeout(5_000) { home.feed.first { !it.loading } } }
            Thread.sleep(300) // the first value of the setting is not a change
            assertEquals(1, asked())
            runBlocking { settings.set(ContentLanguageKey, "ms") }
            val until = System.currentTimeMillis() + 5_000
            while (asked() < 2 && System.currentTimeMillis() < until) Thread.sleep(20)
            assertEquals(2, asked())
        } finally {
            home.close()
            library.close()
        }
    }

    @Test
    fun theAppIsWiredToTheContentAndCacheSettings() {
        val app = koinApplication { modules(appModules(AppPaths(temp.newFolder("data")))) }
        try {
            val appSettings = app.koin.get<SettingsStore>()
            runBlocking { appSettings.set(MaxImageCacheSizeKey, 512) }
            assertEquals(512L * 1024 * 1024, app.koin.get<ImageLoader>().diskCache!!.maxSize)

            val pages = app.koin.get<OnlinePages>()
            val first = pages.page("check:1") { "a" }
            Thread.sleep(500)
            assertSame("kept while nothing changes", first, pages.page("check:1") { "b" })
            runBlocking { appSettings.set(ContentCountryKey, "JP") }
            val until = System.currentTimeMillis() + 5_000
            while (pages.page("check:1") { "c" } === first && System.currentTimeMillis() < until) Thread.sleep(20)
            assertNotSame("read again for another country", first, pages.page("check:1") { "d" })
        } finally {
            app.close()
        }
    }

    @Test
    fun sponsorBlockCategoriesAndServerReachTheSkipper() =
        runDesktopComposeUiTest(width = 1100, height = 780) {
            fun chosen() = saved { it.sponsorBlockSettings().first() }
            setContent { AppContent(ThemeSettings(), navigator, settings = settings) }
            openPage("player")
            tap("category-sponsor")
            waitUntil("added", 10_000) { SponsorBlockCategory.SPONSOR in chosen().categories }
            assertEquals(setOf(SponsorBlockCategory.MUSIC_OFF_TOPIC, SponsorBlockCategory.SPONSOR), chosen().categories)
            tap("category-music_offtopic")
            tap("category-sponsor")
            waitUntil("none", 10_000) { chosen().categories.isEmpty() }
            waitUntil("said so", 10_000) { onAllNodesWithTag("setting-categories").fetchSemanticsNodes().isNotEmpty() }
            tap("category-intro")
            waitUntil("intro", 10_000) { chosen().categories == setOf(SponsorBlockCategory.INTRO) }

            val url = onNodeWithTag("setting-sponsorblock-url")
            url.performScrollTo().assertTextContains(DEFAULT_SPONSOR_BLOCK_API_URL)
            url.performTextReplacement("http://not-secure.example")
            waitForIdle()
            assertEquals("an unusable address is not used", DEFAULT_SPONSOR_BLOCK_API_URL, chosen().apiUrl)
            url.performTextReplacement("https://skip.example/")
            waitUntil("used", 10_000) { chosen().apiUrl == "https://skip.example" }
            url.performTextReplacement(DEFAULT_SPONSOR_BLOCK_API_URL)
            waitUntil("usual again", 10_000) { saved()[SponsorBlockApiUrlKey] == null }
            shot("settings-player")

            // Switched off, there is nothing to choose.
            tap("setting-sponsorblock")
            waitUntil("off", 10_000) { !chosen().enabled }
            waitForIdle()
            onNodeWithTag("category-intro").assertIsNotEnabled()
            assertEquals(0, onAllNodesWithTag("setting-sponsorblock-url").fetchSemanticsNodes().size)
        }

    @Test
    fun historyChoicesChangeWhatIsRemembered() =
        runDesktopComposeUiTest(width = 1100, height = 780) {
            val history = SearchHistory(settings)
            runBlocking { history.add("first") }
            setContent { AppContent(ThemeSettings(), navigator, settings = settings) }
            openPage("player")
            assertEquals(30_000L, saved { it.historySettings.first() }.afterMs)
            tap("setting-history-duration-5")
            tap("setting-pause-history")
            waitUntil("saved", 10_000) { saved()[HistoryDurationKey] == 5 && saved()[PauseListenHistoryKey] == true }
            val now = saved { it.historySettings.first() }
            assertEquals(5_000L, now.afterMs)
            assertTrue(now.paused)

            tap("setting-pause-search")
            waitUntil("paused", 10_000) { runBlocking { history.add("second"); history.entries.first() } == listOf("first") }
            tap("clear-search-history")
            onNodeWithTag("dialog-confirm").performClick()
            waitUntil("cleared", 10_000) { runBlocking { history.entries.first() }.isEmpty() }
            waitForIdle()
            onNodeWithTag("clear-search-history").assertIsNotEnabled()
        }

    @Test
    fun storageShowsTheCacheClearsItAndOpensTheFolder() =
        runDesktopComposeUiTest(width = 1100, height = 780) {
            val cache = images.diskCache!!
            val entry = cache.openEditor("cover")!!
            cache.fileSystem.write(entry.data) { write(ByteArray(3 * 1024 * 1024)) }
            cache.fileSystem.write(entry.metadata) { writeUtf8("x") }
            entry.commit()
            setContent { AppContent(ThemeSettings(), navigator, settings = settings, storage = storage) }
            openPage("storage")
            waitForTag("cache-used")
            onNodeWithTag("cache-used").assertTextEquals("3.0 MB of 256 MB used")
            tap("setting-image-cache-512")
            waitUntil("saved", 10_000) { saved()[MaxImageCacheSizeKey] == 512 }
            waitUntil("told", 10_000) {
                onAllNodes(androidx.compose.ui.test.hasText("next time the app starts", substring = true))
                    .fetchSemanticsNodes()
                    .isNotEmpty()
            }
            shot("settings-storage")
            tap("cache-clear")
            onNodeWithTag("dialog-confirm").performClick()
            waitUntil("cleared", 10_000) { cache.size == 0L }
            waitUntil("shown", 10_000) {
                onAllNodes(androidx.compose.ui.test.hasText("0.0 MB of 256 MB used")).fetchSemanticsNodes().isNotEmpty()
            }
            tap("open-data-folder")
            waitUntil("opened", 10_000) { opened.toList() == listOf(temp.root) }
        }

    @Test
    fun theOtherPartsShowOnlyWhereTheyWork() =
        runDesktopComposeUiTest(width = 900, height = 600) {
            setContent { AppContent(ThemeSettings(), navigator, settings = settings) }
            waitForTag("settings-page-about")
            for (absent in listOf("accounts", "storage", "integrations")) {
                assertEquals(absent, 0, onAllNodesWithTag("settings-page-$absent").fetchSemanticsNodes().size)
            }
            waitForTag("settings-page-lyrics")
            openPage("about")
            onNodeWithTag("about-unofficial").assertTextContains("not affiliated", substring = true)
            shot("settings-about-900")
        }

    @Test
    fun aLinkFromElsewhereOpensItsPartOnce() =
        runDesktopComposeUiTest(width = 1100, height = 780) {
            val shell = ShellState().apply { wantedSettingsPage = SettingsPage.CONTENT }
            setContent { AppContent(ThemeSettings(), navigator, settings = settings, shell = shell) }
            waitForTag("setting-content-language")
            waitForIdle()
            assertEquals(null, shell.wantedSettingsPage)
            onNodeWithTag("settings-page-content").assertIsSelected()
            openPage("about")
            onNodeWithTag("settings-page-about").assertIsSelected()
        }

    @Test
    fun theHiddenVideoAndTokenSwitchesAreRead() {
        val library = TestLibrary(temp.newFolder("library"))
        try {
            runBlocking {
                library.settings.set(HideVideoKey, true)
                withTimeout(5_000) { library.library.contentFilter.filterNotNull().first { it.hideVideo } }
                assertFalse(settings.poTokenSettings().webClientPoTokenEnabled)
                settings.set(WebClientPoTokenEnabledKey, true)
                settings.set(UseVisitorDataKey, true)
                val tokens = settings.poTokenSettings()
                assertTrue(tokens.webClientPoTokenEnabled && tokens.useVisitorData)
            }
        } finally {
            library.close()
        }
    }
}
