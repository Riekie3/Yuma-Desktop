/*
 * Yuma Desktop: unofficial desktop port of YumaPlayer.
 * GPL-3.0 License | Contributors: see git history
 */
package app.yumadesktop.ui.items

import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.rightClick
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import app.yumadesktop.AppContent
import app.yumadesktop.library.TestLibrary
import app.yumadesktop.library.savedTrack
import app.yumadesktop.online.FakeOnlineApi
import app.yumadesktop.online.OnlinePages
import app.yumadesktop.online.fakeAlbum
import app.yumadesktop.online.fakeArtist
import app.yumadesktop.online.fakePlaylist
import app.yumadesktop.online.fakeSong
import app.yumadesktop.player.FakeEngine
import app.yumadesktop.player.FakeStreams
import app.yumadesktop.player.PlayerController
import app.yumadesktop.player.QueueFiller
import app.yumadesktop.search.ResultPage
import app.yumadesktop.search.SearchController
import app.yumadesktop.search.SearchHistory
import app.yumadesktop.search.SearchSource
import app.yumadesktop.search.SearchTab
import app.yumadesktop.settings.DarkMode
import app.yumadesktop.ui.shell.Navigator
import app.yumadesktop.ui.shell.Screen
import app.yumadesktop.ui.theme.ThemeSettings
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** Done check of task 5.7: right-click menus on search, library and playlist rows (offline). */
@OptIn(ExperimentalTestApi::class)
class MenusUiTest {
    @get:Rule
    val temp = TemporaryFolder()

    private val saved by lazy { TestLibrary(temp.root) }
    private val engine = FakeEngine()
    private val player = PlayerController(FakeStreams(), { engine })
    private val filler = QueueFiller(player)
    private val navigator = Navigator()
    private val pages = OnlinePages()
    private val api = FakeOnlineApi()

    private val source =
        object : SearchSource {
            override suspend fun suggestions(query: String) = emptyList<String>()

            override suspend fun search(
                query: String,
                tab: SearchTab,
            ) = ResultPage(
                items =
                    when (tab) {
                        SearchTab.SONGS -> listOf(fakeSong("found", "Found song"), fakeSong("other", "Other song"))
                        SearchTab.ALBUMS -> listOf(fakeAlbum("a1", "Blue Hours"))
                        SearchTab.ARTISTS -> listOf(fakeArtist("x", "The Examples"))
                        SearchTab.PLAYLISTS -> listOf(fakePlaylist("PLpublic", "Long list"))
                    },
                next = emptyList(),
            )

            override suspend fun more(next: List<String>) = ResultPage(emptyList(), emptyList())
        }
    private val search by lazy { SearchController(source, SearchHistory(saved.settings), suggestionDelayMillis = 0) }

    @After
    fun tearDown() {
        search.close()
        filler.close()
        pages.close()
        player.close()
        saved.close()
    }

    private fun window(
        first: Screen,
        block: ComposeUiTest.() -> Unit,
    ) = runDesktopComposeUiTest(width = 1200, height = 900) {
        player.play(listOf(savedTrack("now", "Playing now")), 0)
        waitUntil("playing", 5_000) { engine.loads.isNotEmpty() }
        navigator.navigate(first)
        setContent {
            AppContent(
                ThemeSettings(DarkMode.ON),
                navigator,
                search,
                player,
                library = saved.library,
                online = Online(api, pages, filler),
            )
        }
        block()
    }

    private fun ComposeUiTest.waitFor(tag: String) =
        waitUntil(tag, 5_000) { onAllNodesWithTag(tag).fetchSemanticsNodes().isNotEmpty() }

    private fun ComposeUiTest.openMenu(tag: String) {
        waitFor(tag)
        onAllNodesWithTag(tag).onFirst().performMouseInput { rightClick() }
        waitForIdle()
    }

    private fun ComposeUiTest.offers(vararg labels: String) {
        for (label in labels) {
            waitUntil("menu offers $label", 5_000) { onAllNodesWithText(label).fetchSemanticsNodes().isNotEmpty() }
        }
    }

    private fun ComposeUiTest.choose(label: String) {
        offers(label)
        onNodeWithText(label).performClick()
        waitForIdle()
    }

    private fun queued() = player.queue.state.value.entries.map { it.track.id }

    private fun ComposeUiTest.waitForQueue(vararg ids: String) {
        waitUntil("queue ${ids.toList()}", 5_000) { queued() == ids.toList() }
    }

    private val albumSongs = arrayOf("al0", "al1", "al2", "al3", "al4", "al5", "rude")
    private val playlistSongs = arrayOf("p0", "p1", "p2", "p3", "p4", "q0", "q1", "q2", "r0", "r1")

    @Test
    fun searchRows() =
        window(Screen.Search) {
            onNodeWithTag("search-box").performTextInput("blue")
            onNodeWithTag("search-box").performKeyInput { pressKey(Key.Enter) }

            // A song.
            openMenu("result-row")
            offers(
                "Play next", "Add to queue", "Add to playlist", "Like", "View artist", "Copy link",
                "Pin to speed dial", "Block Artist",
            )
            choose("Add to queue")
            waitForQueue("now", "found")
            openMenu("result-row")
            choose("Like")
            waitUntil("liked", 5_000) { runBlocking { saved.database.song("found").first()?.song?.liked == true } }

            // An album.
            onNodeWithTag("tab-albums").performClick()
            waitUntil("the album", 5_000) { onAllNodesWithText("Blue Hours").fetchSemanticsNodes().isNotEmpty() }
            openMenu("result-row")
            offers("Play next", "Add to queue", "Add to playlist", "Add to library", "View artist", "Copy link", "Block Artist")
            choose("Play next")
            waitForQueue("now", *albumSongs, "found")
            openMenu("result-row")
            choose("Add to library")
            waitUntil("saved", 5_000) {
                runBlocking { saved.library.bookmarks.albumSaved("MPREa1").first() }
            }
            openMenu("result-row")
            offers("Remove from library")
            choose("View artist")
            assertEquals(Screen.Artist("UCArtist", "Artist"), navigator.current)
            runOnIdle { navigator.back() }

            // An artist.
            onNodeWithTag("tab-artists").performClick()
            waitUntil("the artist", 5_000) { onAllNodesWithText("The Examples").fetchSemanticsNodes().isNotEmpty() }
            openMenu("result-row")
            offers("Play next", "Add to queue", "Add to playlist", "Subscribe", "View artist", "Copy link", "Block The Examples")
            choose("Subscribe")
            waitUntil("subscribed", 5_000) { runBlocking { saved.library.bookmarks.artistSaved("UCx").first() } }
            openMenu("result-row")
            offers("Unsubscribe")
            choose("Add to queue")
            waitUntil("top songs queued", 5_000) { queued().takeLast(7) == List(7) { "top$it" } }

            // A playlist: its further pages are read too, suggestions are not.
            onNodeWithTag("tab-playlists").performClick()
            waitUntil("the playlist", 5_000) { onAllNodesWithText("Long list").fetchSemanticsNodes().isNotEmpty() }
            openMenu("result-row")
            offers("Play next", "Add to queue", "Add to playlist", "Add to library", "Copy link")
            choose("Add to queue")
            waitUntil("all ten queued", 5_000) { queued().takeLast(10) == playlistSongs.toList() }
            openMenu("result-row")
            choose("Add to playlist")
            waitFor("add-new-playlist")
            onNodeWithTag("add-new-playlist").performClick()
            waitFor("name-field")
            onNodeWithTag("name-field").performTextInput("Kept")
            onNodeWithTag("dialog-confirm").performClick()
            waitUntil("a playlist with the ten", 5_000) {
                runBlocking { saved.library.playlists.all().first().singleOrNull()?.songCount == 10 }
            }
        }

    @Test
    fun libraryRows() {
        saved.library.likes.toggle(savedTrack("one", "First song", albumId = "MPREone")).let { runBlocking { it.join() } }
        runBlocking {
            saved.library.playlists.create("Road", listOf(savedTrack("two", "Second song"), savedTrack("three", "Third song"))).join()
        }
        window(Screen.Library) {
            openMenu("library-song")
            offers("Play next", "Add to queue", "Add to playlist", "Remove like", "View artist", "View album", "Copy link")
            choose("Add to queue")
            waitForQueue("now", "one")

            onNodeWithTag("library-tab-albums").performClick()
            openMenu("album-row")
            offers("Play next", "Add to queue", "Add to playlist", "View artist", "Copy link", "Pin to speed dial", "Block Artist one")
            choose("Play next")
            waitForQueue("now", "one", "one")

            onNodeWithTag("library-tab-artists").performClick()
            openMenu("artist-row")
            offers("Play next", "Add to queue", "Add to playlist", "Subscribe", "View artist", "Copy link", "Block Artist one")
            choose("Add to queue")
            waitForQueue("now", "one", "one", "one")

            onNodeWithTag("library-tab-playlists").performClick()
            openMenu("playlist-row")
            offers("Play next", "Add to queue", "Add to playlist", "Pin to speed dial")
            choose("Add to queue")
            waitForQueue("now", "one", "one", "one", "two", "three")
        }
    }

    @Test
    fun playlistRows() {
        runBlocking {
            saved.library.playlists.create("Road", listOf(savedTrack("two", "Second song"), savedTrack("three", "Third song"))).join()
        }
        val id = runBlocking { saved.library.playlists.all().first().single().id }
        window(Screen.Playlist(id, "Road")) {
            openMenu("playlist-song")
            offers("Add to queue", "Add to playlist", "Like", "View artist", "Copy link", "Remove from playlist")
            choose("Play next")
            waitForQueue("now", "two")

            runOnIdle { navigator.navigate(Screen.OnlinePlaylist("PLpublic", "Long list")) }
            openMenu("online-playlist-song")
            offers("Play next", "Add to playlist", "Like", "View artist", "Copy link")
            choose("Add to queue")
            waitForQueue("now", "two", "p0")
        }
    }
}
