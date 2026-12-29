/*
 * Yuma Desktop: unofficial desktop port of YumaPlayer.
 * GPL-3.0 License | Contributors: see git history
 */
// Home, search and the online pages as the window sees them, on the made-up YouTube Music of the
// app's tests. Also writes their values into desktop/rust/fixtures/ for the pretend brain.
package app.yumadesktop.brain

import app.yumadesktop.brain.topics.SpotifyReader
import app.yumadesktop.data.db.MusicDatabase
import app.yumadesktop.history.DatabaseHistoryStore
import app.yumadesktop.library.Library
import app.yumadesktop.library.savedTrack
import app.yumadesktop.news.NewsApi
import app.yumadesktop.news.NewsItem
import app.yumadesktop.online.FakeOnlineApi
import app.yumadesktop.online.fakePlaylist
import app.yumadesktop.online.fakeSong
import app.yumadesktop.player.waitFor
import app.yumadesktop.search.FakeSearchSource
import app.yumadesktop.spotify.SpotifySong
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException

private class FakeNews : NewsApi {
    @Volatile
    var offline = false

    override suspend fun items(): List<NewsItem> {
        if (offline) throw IOException("offline")
        return listOf(
            NewsItem("first.md", "A made-up announcement", "Nothing happened.", emptyList(), true, "Nobody", 1_790_000_000),
            NewsItem("second.md", "An older one", "Still nothing.", emptyList(), false, "Nobody", 1_780_000_000),
        )
    }

    override suspend fun content(id: String) = "# Made up\n\nThis is **$id**."
}

private val spotifySongs =
    listOf(
        SpotifySong("s1", "Invented Tune", listOf("The Examples"), durationMs = 200_000),
        SpotifySong("s2", "Second Invention", listOf("The Examples", "A Friend"), durationMs = 180_000, explicit = true),
    )

class PageScenarioTest {
    @get:Rule
    val folder = TemporaryFolder()

    private val api = FakeOnlineApi().apply { playlists = listOf(fakePlaylist("mine", "My mix")) }
    private val source = FakeSearchSource(pageSize = 4, pages = 2)
    private val newsApi = FakeNews()
    private val brain by lazy {
        Harness(
            folder.root,
            onlineApi = api,
            searchSource = source,
            newsApi = newsApi,
            spotifySongs = SpotifyReader { spotifySongs },
            spotifySearch = { query -> listOf(fakeSong("found-${query.hashCode()}", "Invented Tune", "The Examples")) },
        )
    }

    @After
    fun tearDown() = brain.close()

    private val latest = HashMap<Int, JsonObject>()
    private var nextSub = 0

    private fun start() {
        brain.start()
        doIt("set", ""","key":"autoLoadMore","value":false""")
    }

    private fun doIt(
        name: String,
        more: String = "",
    ) = brain.call("""{"do":"$name"$more}""")

    private fun watch(
        name: String,
        more: String = "",
    ): Int {
        val sub = ++nextSub
        brain.call("""{"watch":"$name","sub":$sub$more}""")
        return sub
    }

    /** The topic watched as [sub], as soon as it satisfies [wanted]. */
    private fun topic(
        sub: Int,
        wanted: (JsonObject) -> Boolean,
    ): JsonObject {
        latest[sub]?.takeIf(wanted)?.let { return it }
        brain.await { message ->
            val from = message["sub"]?.jsonPrimitive?.int ?: return@await false
            val value = message["v"]!!.jsonObject
            latest[from] = value
            from == sub && wanted(value)
        }
        return latest.getValue(sub)
    }

    private fun JsonObject.flag(key: String) = this[key]!!.jsonPrimitive.boolean

    private fun JsonObject.value() = this["value"] as? JsonObject

    private fun JsonObject.list(key: String): JsonArray = value()?.get(key)?.jsonArray ?: JsonArray(emptyList())

    private fun JsonElement.field(key: String) = jsonObject[key]!!.jsonPrimitive.content

    private fun loaded(
        sub: Int,
        wanted: (JsonObject) -> Boolean = { true },
    ) = topic(sub) { !it.flag("loading") && !it.flag("failed") && it.value() != null && wanted(it) }

    private fun queued() =
        brain.core.app!!
            .koin
            .get<app.yumadesktop.player.PlayerController>()
            .queue.state.value.entries
            .map { it.track.id }

    @Test
    fun homeFailsRetriesShowsChipsAndMore() {
        api.offline = true
        start()
        val home = watch("home")
        topic(home) { it.flag("failed") }
        api.offline = false
        doIt("home_refresh")
        val first = loaded(home) { it.list("sections").size == 2 && it.list("accountPlaylists").isNotEmpty() }
        assertEquals("the podcast chip is left out", listOf("Relax"), first.list("chips").map { it.field("title") })
        assertEquals("true", first.list("sections")[0].field("asSongs"))
        assertEquals("browse", first.list("sections")[1].jsonObject["more"]!!.field("page"))

        doIt("home_more")
        loaded(home) { it.list("sections").size == 3 && !it.value()!!.flag("hasMore") }
        doIt("home_chip", ""","title":"Relax"""")
        loaded(home) { it.list("sections").size == 1 && it.list("accountPlaylists").isEmpty() }
        doIt("home_chip", ""","title":"Relax"""")
        loaded(home) { it.list("sections").size == 3 }
    }

    @Test
    fun blockingAnArtistWhileHomeIsWatched() {
        start()
        val home = watch("home")
        loaded(home) { it.list("sections").size == 2 }
        brain.core.app!!.koin.get<Library>().artistBlocks.block("UCArtist", "Artist")
        // Every song and album of the made-up artist goes; what is left of the rows stays.
        loaded(home) { now ->
            now.list("sections").size == 1 &&
                now.list("sections")[0].jsonObject["items"]!!.jsonArray.map { it.field("kind") } == listOf("artist", "playlist")
        }
        doIt("set", ""","key":"hideExplicit","value":true""")
    }

    @Test
    fun searchTypesSearchesPagesAndForgets() {
        start()
        val search = watch("search")
        topic(search) { it.value() != null }
        doIt("search_input", ""","text":"calm"""")
        topic(search) { it.list("suggestions").size == 2 }
        doIt("search_submit", ""","text":null""")
        val first = loaded(search) { it.list("items").size == 4 }
        assertTrue(first.value()!!.flag("hasMore"))
        topic(search) { it.list("recent").size == 1 }
        doIt("search_more")
        loaded(search) { it.list("items").size == 8 && !it.value()!!.flag("hasMore") }

        source.offline = true
        doIt("search_tab", ""","tab":"albums"""")
        topic(search) { it.flag("failed") }
        source.offline = false
        doIt("search_retry")
        loaded(search) { it.list("items").size == 4 && it.value()!!.field("tab") == "albums" }
        doIt("search_forget_all")
        topic(search) { it.list("recent").isEmpty() }
    }

    @Test
    fun albumPlaysSavesAndGivesAllSongs() {
        start()
        val album = watch("album", ""","id":"MPREx"""")
        val page = loaded(album) { it.list("songs").size == 7 }
        assertEquals("MPREx", page.list("songs")[0].jsonObject["click"]!!.jsonObject["track"]!!.field("albumId"))

        doIt("play_source", ""","source":"album:MPREx","index":2,"shuffle":false""")
        waitFor("the album in the queue") { queued().size == 7 }
        doIt("set", ""","key":"hideExplicit","value":true""")
        loaded(album) { it.list("songs").size == 6 }
        doIt("page_save", ""","page":"album:MPREx"""")
        loaded(album) { it.value()!!.flag("saved") }

        brain.call("""{"ask":"all_songs","req":9,"page":"album:MPREx"}""")
        val answer = brain.await { it["re"]?.jsonPrimitive?.int == 9 }
        assertEquals(6, answer["v"]!!.jsonObject["songs"]!!.jsonArray.size)
    }

    /** ui/items/Menus.kt: a card's menu works before its page was ever opened. */
    @Test
    fun aCardsMenuQueuesAndSavesWithoutThePage() {
        start()
        fun songs(
            req: Int,
            page: String,
        ): Int {
            brain.call("""{"ask":"all_songs","req":$req,"page":"$page"}""")
            return brain.await { it["re"]?.jsonPrimitive?.int == req }["v"]!!.jsonObject["songs"]!!.jsonArray.size
        }
        doIt("page_save", ""","page":"album:MPREx"""")
        val album = watch("album", ""","id":"MPREx"""")
        loaded(album) { it.value()!!.flag("saved") }
        assertTrue(songs(21, "artist:UCx") > 0)
        assertEquals(songs(22, "album:MPREx"), songs(23, "library_album:MPREx"))
    }

    @Test
    fun aFailedPageIsRetriedAndAPlaylistReadsOn() {
        start()
        api.offline = true
        val list = watch("online_playlist", ""","id":"PLother"""")
        topic(list) { it.flag("failed") }
        api.offline = false
        doIt("page_retry", ""","page":"playlist:PLother"""")
        loaded(list) { it.list("songs").size == 5 && it.value()!!.flag("hasMore") }
        doIt("page_more", ""","page":"playlist:PLother"""")
        loaded(list) { it.list("songs").size == 8 }
        // Playing from a row reads the rest into the queue as it goes.
        doIt("play_source", ""","source":"playlist:PLother","index":1,"shuffle":false""")
        waitFor("the whole list in the queue") { queued().size == 10 }
    }

    @Test
    fun editOnlinePlaylistSavesAllSongsAndReturnsLocalCopy() {
        start()
        val list = watch("online_playlist", ""","id":"PLother"""")
        loaded(list) { it.list("songs").size == 5 }

        brain.call("""{"ask":"edit_online_playlist","req":15,"id":"PLother"}""")
        val answer = brain.await { it["re"]?.jsonPrimitive?.int == 15 }
        val saved = answer["v"]!!.jsonObject
        val localId = saved["id"]!!.jsonPrimitive.content
        assertEquals(true, localId.isNotBlank())
        assertEquals(true, saved["title"]!!.jsonPrimitive.content.isNotBlank())

        // The saved copy exists locally with all 10 songs across continuation pages.
        val local = watch("playlist", ""","id":"$localId"""")
        topic(local) { it.flag("found") && it["entries"]!!.jsonArray.size == 10 }
    }

    @Test
    fun artistItemsAndSpotify() {
        start()
        val artist = watch("artist", ""","id":"UCx"""")
        val page = loaded(artist) { it.list("sections").size == 2 }
        assertEquals(5, page.list("sections")[0].jsonObject["items"]!!.jsonArray.size)
        doIt("play_source", ""","source":"artist_radio:UCx","index":-1,"shuffle":false""")
        waitFor("the radio in the queue") { queued().size == 3 }

        val items = watch("artist_items", ""","id":"VLall-songs","params":null""")
        loaded(items) { it.list("items").size == 10 && it.value()!!.flag("songs") }
        doIt("page_more", ""","page":"items:VLall-songs|"""")
        loaded(items) { it.list("items").size == 15 && !it.value()!!.flag("hasMore") }

        val spotify = watch("spotify_playlist", ""","id":"madeup"""")
        loaded(spotify) { it.list("songs").size == 2 }
        doIt("play_source", ""","source":"spotify:madeup","index":0,"shuffle":false""")
        waitFor("the found songs") { queued().any { it.startsWith("found-") } }
    }

    @Test
    fun exploreChartsAndNews() {
        start()
        val charts = watch("charts")
        loaded(charts) { it.list("rows").size == 2 && it.value()!!.flag("hasMore") }
        doIt("page_more", ""","page":"charts"""")
        loaded(charts) { it.list("rows").size == 3 }

        newsApi.offline = true
        val news = watch("news")
        topic(news) { it.flag("failed") }
        newsApi.offline = false
        doIt("page_retry", ""","page":"news"""")
        loaded(news) { it.list("items").size == 2 && it.value()!!.flag("unread") }
        doIt("news_read")
        loaded(news) { !it.value()!!.flag("unread") }
    }

    /** One value of every page topic, for the pretend brain (`fixtures/<topic>.json`). */
    @Test
    fun writesFixtures() {
        start()
        runBlocking {
            val store = DatabaseHistoryStore(brain.core.app!!.koin.get<MusicDatabase>())
            // One singer only: which "similar to" rows Home picks is chance when there are more.
            for (n in 1..6) store.add(savedTrack("h$n", "Heard song $n", "Made-up Singer"), 60_000)
        }
        val values = LinkedHashMap<String, JsonObject>()

        fun take(
            name: String,
            more: String = "",
            wanted: (JsonObject) -> Boolean = { true },
        ) {
            values[name] = loaded(watch(name, more), wanted)
        }
        take("home") { it.list("quickPicks").size == 6 && it.list("accountPlaylists").isNotEmpty() && it.list("sections").size == 2 }
        val search = watch("search")
        doIt("search_submit", ""","text":"made up"""")
        values["search"] = loaded(search) { it.list("items").size == 4 && it.list("recent").size == 1 }
        take("album", ""","id":"MPREx"""")
        take("artist", ""","id":"UCx"""")
        take("artist_items", ""","id":"VLall-songs","params":null""")
        take("online_playlist", ""","id":"PLother"""")
        take("spotify_playlist", ""","id":"madeup"""")
        take("explore")
        take("new_releases")
        take("charts")
        take("browse", ""","id":"FEmusic_moods","params":"p-chill","title":"Chill"""")
        take("news") { it.value()!!.flag("unread") }
        take("news_article", ""","id":"first.md"""")

        val to = File(System.getProperty("yuma.wireFixtures")).parentFile
        val pretty = Json { prettyPrint = true }
        for ((name, value) in values) {
            val text = pretty.encodeToString(JsonElement.serializer(), steady(value)) + "\n"
            val file = File(to, "$name.json")
            // Only written when it changes, as the wire examples.
            if (!file.isFile || file.readText().replace("\r\n", "\n") != text) file.writeText(text)
        }
    }

    /** The rows made from the listening history come shuffled: sorted, so the file does not change. */
    private fun steady(value: JsonObject): JsonObject {
        val inner = value.value() ?: return value
        fun byId(row: JsonElement) = JsonArray(row.jsonArray.sortedBy { it.field("id") })
        val sorted =
            inner.mapValues { (key, row) ->
                when (key) {
                    "quickPicks", "keepListening", "forgotten" -> byId(row)
                    "similar" ->
                        JsonArray(
                            row.jsonArray.map { shelf -> JsonObject(shelf.jsonObject + ("items" to byId(shelf.jsonObject["items"]!!))) },
                        )
                    else -> row
                }
            }
        return JsonObject(value + ("value" to JsonObject(sorted)))
    }
}
