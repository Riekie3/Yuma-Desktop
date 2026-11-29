/*
 * Yuma Desktop: unofficial desktop port of YumaPlayer.
 * GPL-3.0 License | Contributors: see git history
 */
package app.yumadesktop.search

import app.yumadesktop.settings.PauseSearchHistoryKey
import app.yumadesktop.settings.SettingsStore
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class SearchControllerTest {
    @get:Rule
    val temp = TemporaryFolder()

    private val source = FakeSearchSource()
    private lateinit var settings: SettingsStore
    private lateinit var history: SearchHistory
    private lateinit var controller: SearchController

    @Before
    fun setUp() {
        settings = SettingsStore(File(temp.root, "s.preferences_pb"))
        history = SearchHistory(settings, limit = 3)
        controller = SearchController(source, history, suggestionDelayMillis = 0)
    }

    @After
    fun tearDown() =
        runBlocking {
            controller.close()
            settings.close()
        }

    private suspend fun await(condition: (SearchState) -> Boolean): SearchState =
        withTimeout(5_000) { controller.state.first(condition) }

    private suspend fun awaitRecent(expected: List<String>) {
        withTimeout(5_000) { controller.recent.first { it == expected } }
    }

    @Test
    fun typingShowsSuggestionsAndSubmittingShowsSongs() =
        runBlocking {
            controller.onInput("Adele")
            val typed = await { it.suggestions.isNotEmpty() }
            assertEquals(listOf("Adele one", "Adele two"), typed.suggestions)
            assertFalse(typed.showResults)

            controller.submit()
            val done = await { it.current.page != null }
            assertTrue(done.showResults)
            assertEquals("Adele", done.query)
            assertEquals(10, done.current.page!!.items.size)
            awaitRecent(listOf("Adele"))
        }

    @Test
    fun eachTabLoadsOnce() =
        runBlocking {
            controller.submit("  Adele  ")
            await { it.current.page != null }
            controller.selectTab(SearchTab.ALBUMS)
            await { it.current.page != null }
            controller.selectTab(SearchTab.SONGS)
            controller.selectTab(SearchTab.ALBUMS)
            assertEquals(listOf("search Adele SONGS", "search Adele ALBUMS"), source.calls.filter { it.startsWith("search") })
        }

    @Test
    fun loadMoreAppendsUntilThereIsNoNextPage() =
        runBlocking {
            controller.submit("Adele")
            await { it.current.page != null }
            controller.loadMore()
            val both = await { it.current.page!!.items.size == 20 }
            assertTrue(both.current.page!!.next.isEmpty())
            controller.loadMore() // nothing left: no request
            assertEquals(1, source.calls.count { it.startsWith("more") })
        }

    @Test
    fun failureCanBeRetried() =
        runBlocking {
            source.offline = true
            controller.submit("Adele")
            await { it.current.failed }
            source.offline = false
            controller.retry()
            await { it.current.page != null }
            Unit
        }

    @Test
    fun failedNextPageKeepsResultsAndWaitsForRetry() =
        runBlocking {
            controller.submit("Adele")
            await { it.current.page != null }
            source.offline = true
            controller.loadMore()
            val failed = await { it.current.moreFailed }
            assertEquals(10, failed.current.page!!.items.size)
            controller.loadMore() // scrolling again must not hammer the server
            assertEquals(1, source.calls.count { it.startsWith("more") })
            source.offline = false
            controller.retry()
            await { it.current.page!!.items.size == 20 }
            Unit
        }

    @Test
    fun newSearchReplacesOldResults() =
        runBlocking {
            controller.submit("Adele")
            controller.submit("Beyonce")
            val done = await { it.current.page != null }
            assertTrue(done.current.page!!.items.all { it.title.startsWith("Beyonce") })
        }

    @Test
    fun editingTheBoxShowsSuggestionsAgain() =
        runBlocking {
            controller.submit("Adele")
            await { it.current.page != null }
            controller.onInput("Adele 2")
            assertFalse(controller.state.value.showResults)
            controller.onInput("Adele")
            assertTrue(controller.state.value.showResults)
        }

    @Test
    fun historyIsNewestFirstWithoutRepeatsAndLimited() =
        runBlocking {
            for (query in listOf("one", "two", "three", "ONE", "four")) history.add(query)
            assertEquals(listOf("four", "ONE", "three"), history.entries.first())
            history.remove("ONE")
            assertEquals(listOf("four", "three"), history.entries.first())
            history.clear()
            assertEquals(emptyList<String>(), history.entries.first())
        }

    @Test
    fun pausedHistorySavesNothing() =
        runBlocking {
            settings.set(PauseSearchHistoryKey, true)
            history.add("secret")
            assertEquals(emptyList<String>(), history.entries.first())
        }
}
