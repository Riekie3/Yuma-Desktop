/*
 * Yuma Desktop: unofficial desktop port of YumaPlayer.
 * GPL-3.0 License | Contributors: see git history
 */
package app.yumadesktop.online

import app.yumadesktop.history.DatabaseHistoryStore
import app.yumadesktop.library.TestLibrary
import app.yumadesktop.library.savedTrack
import app.yumadesktop.settings.HideExplicitKey
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class HomeControllerTest {
    @get:Rule
    val temp = TemporaryFolder()

    private val saved by lazy { TestLibrary(temp.root) }
    private val api = FakeOnlineApi()
    private val account = MutableStateFlow("nobody")
    private val home by lazy { HomeController(api, saved.library, reloadOn = account) }

    @After
    fun tearDown() {
        home.close()
        saved.close()
    }

    private fun <T> StateFlow<T>.await(condition: (T) -> Boolean): T = runBlocking { withTimeout(5_000) { first(condition) } }

    private fun loaded() = home.feed.await { !it.loading }

    @Test
    fun fetchesNothingUntilShown() {
        home.feed.value
        Thread.sleep(200)
        assertTrue(api.calls.isEmpty())
        home.show()
        loaded()
        home.show() // a second look does not fetch again
        Thread.sleep(200)
        assertEquals(1, api.calls.count { it.startsWith("home") })
    }

    @Test
    fun dropsPodcastChipsAndEmptyRows() {
        home.show()
        val feed = loaded()
        assertEquals(listOf("Relax"), feed.chips.map { it.title })
        assertEquals(listOf("Fresh songs", "Albums for you"), feed.sections.map { it.title })
        assertFalse(feed.failed)
    }

    @Test
    fun picksAChipAndUnpicksIt() {
        home.show()
        val chip = loaded().chips.single()
        home.select(chip)
        val filtered = home.feed.await { !it.loading && it.selected == chip }
        assertEquals(listOf("Relaxing"), filtered.sections.map { it.title })
        assertEquals("the chips stay", listOf(chip), filtered.chips)

        val before = api.calls.size
        home.select(chip) // again: the filter goes, without fetching
        val back = home.feed.await { it.selected == null }
        assertEquals(listOf("Fresh songs", "Albums for you"), back.sections.map { it.title })
        assertEquals(before, api.calls.size)
    }

    @Test
    fun loadsMoreUntilThereIsNoMore() {
        home.show()
        loaded()
        home.loadMore()
        val feed = home.feed.await { it.continuation == null && !it.loadingMore }
        assertEquals("Even more", feed.sections.last().title)
        val before = api.calls.size
        home.loadMore()
        Thread.sleep(150)
        assertEquals(before, api.calls.size)
    }

    @Test
    fun failsOfflineAndRetries() {
        api.offline = true
        home.show()
        val failed = loaded()
        assertTrue(failed.failed)
        assertTrue(failed.sections.isEmpty())
        api.offline = false
        home.refresh()
        val feed = home.feed.await { !it.loading && !it.failed }
        assertEquals(2, feed.sections.size)
    }

    @Test
    fun readsShelvesFromWhatWasPlayedAndHidesExplicit() {
        runBlocking {
            saved.settings.set(HideExplicitKey, true)
            val store = DatabaseHistoryStore(saved.database)
            store.add(savedTrack("clean", "Clean song"), 60_000)
            store.add(savedTrack("rude", "Rude song", explicit = true), 60_000)
        }
        home.show()
        val shelves = home.shelves.await { it.quickPicks.isNotEmpty() }
        assertEquals(listOf("clean"), shelves.quickPicks.map { it.id })
    }

    @Test
    fun quickPicksChangeAsTheListeningHistoryGrows() {
        val store = DatabaseHistoryStore(saved.database)
        runBlocking { listOf("a1", "a2", "a3").forEach { store.add(savedTrack(it), 60_000) } }
        home.show()
        val first = home.shelves.await { it.quickPicks.isNotEmpty() }
        assertEquals(setOf("a1", "a2", "a3"), first.quickPicks.map { it.id }.toSet())

        // More is listened to; Refresh reads the history again.
        runBlocking { listOf("b1", "b2", "b3").forEach { store.add(savedTrack(it), 60_000) } }
        home.refresh()
        val grown = home.shelves.await { shelves -> shelves.quickPicks.any { it.id.startsWith("b") } }
        assertEquals(setOf("a1", "a2", "a3", "b1", "b2", "b3"), grown.quickPicks.map { it.id }.toSet())
    }

    @Test
    fun anotherAccountFetchesAgain() {
        api.playlists = listOf(fakePlaylist("mine"))
        home.show()
        loaded()
        home.accountPlaylists.await { it.size == 1 }
        api.playlists = listOf(fakePlaylist("theirs"), fakePlaylist("also"))
        account.value = "someone"
        home.accountPlaylists.await { it.size == 2 }
        // The playlists can arrive before the feed has been asked for again.
        fun feedRequests() = api.calls.count { it == "home params=null continuation=null" }
        val until = System.currentTimeMillis() + 5_000
        while (feedRequests() < 2 && System.currentTimeMillis() < until) Thread.sleep(10)
        assertEquals(2, feedRequests())
    }
}
