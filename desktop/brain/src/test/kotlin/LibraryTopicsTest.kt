/*
 * Yuma Desktop: unofficial desktop port of YumaPlayer.
 * GPL-3.0 License | Contributors: see git history
 */
package app.yumadesktop.brain

import org.junit.Assert.assertTrue
import app.yumadesktop.data.db.entities.AlbumEntity
import app.yumadesktop.data.db.entities.ArtistEntity
import app.yumadesktop.data.db.entities.Event
import app.yumadesktop.data.db.entities.PlaylistEntity
import app.yumadesktop.data.db.entities.SongArtistMap
import app.yumadesktop.data.db.entities.SongEntity
import app.yumadesktop.library.Library
import app.yumadesktop.player.waitFor
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.time.LocalDateTime

class LibraryTopicsTest {
    @get:Rule
    val temp = TemporaryFolder()

    private fun song(n: Int) =
        """{"id":"seed$n","title":"Made-up $n","artists":"The Invented","thumbnailUrl":null,"durationSeconds":100,""" +
            """"explicit":false,"artistList":[{"id":"UCseed","name":"The Invented"}],"albumId":"MPREseed",""" +
            """"albumName":"Invented Album","isVideo":false}"""

    /** Messages that came while another topic was waited for. */
    private val kept = mutableListOf<JsonObject>()

    private fun Harness.value(
        sub: Int,
        wanted: (JsonObject) -> Boolean,
    ): JsonObject {
        fun matches(message: JsonObject) = message["sub"]?.jsonPrimitive?.int == sub && wanted(message["v"]!!.jsonObject)
        val found = kept.firstOrNull(::matches)?.also { kept.remove(it) }
        val message = found ?: await { matches(it).also { yes -> if (!yes) kept.add(it) } }
        return message["v"]!!.jsonObject
    }

    private fun JsonObject.list(name: String): JsonArray = this[name]!!.jsonArray

    private fun JsonObject.text(name: String) = this[name]!!.jsonPrimitive.content

    @Test
    fun likesPlaylistsAndMarksFollowTheCommands() {
        Harness(temp.newFolder("data")).use { harness ->
            harness.start()
            harness.call("""{"watch":"song_marks","sub":1}""")
            harness.value(1) { it.text("reset") == "true" }
            harness.call("""{"watch":"library_songs","sub":2,"filter":"LIKED","sort":"CREATE_DATE","descending":true}""")
            harness.value(2) { it.list("songs").isEmpty() }

            harness.call("""{"do":"like","song":${song(1)}}""")
            harness.value(1) { it.text("reset") == "false" && it.list("liked").size == 1 }
            harness.value(2) { it.list("songs").size == 1 }

            harness.call("""{"do":"playlist_create","name":"Mix","songs":[${song(1)},${song(2)},${song(3)}]}""")
            harness.call("""{"watch":"library_playlists","sub":3,"sort":"NAME","descending":false,"tags":[]}""")
            val cards = harness.value(3) { it.list("cards").isNotEmpty() }.list("cards")
            val id = cards[0].jsonObject["card"]!!.jsonObject.text("id")
            harness.call("""{"watch":"playlist","sub":4,"id":"$id"}""")

            fun songs(v: JsonObject) = v.list("entries").map { it.jsonObject["song"]!!.jsonObject.text("id") }
            val entries = harness.value(4) { it.list("entries").size == 3 }.list("entries")
            val keys = entries.map { it.jsonObject["key"]!!.jsonPrimitive.int }
            harness.call("""{"do":"playlist_move","id":"$id","from":${keys[0]},"before":${keys[2]}}""")
            harness.value(4) { songs(it) == listOf("seed2", "seed1", "seed3") }
            harness.call("""{"do":"playlist_move","id":"$id","from":${keys[0]},"before":null}""")
            harness.value(4) { songs(it) == listOf("seed2", "seed3", "seed1") }
            harness.call("""{"do":"playlist_move","id":"$id","from":${keys[0]},"before":${keys[1]}}""")
            harness.value(4) { songs(it) == listOf("seed1", "seed2", "seed3") }
            harness.call("""{"do":"playlist_remove","id":"$id","key":${keys[1]}}""")
            harness.value(4) { songs(it) == listOf("seed1", "seed3") }

            harness.call("""{"do":"tag_save","id":null,"name":"Evening","color":"#FF6B6B","playlist":"$id"}""")
            harness.call("""{"watch":"tags","sub":5}""")
            val tags = harness.value(5) { it.list("tags").size == 1 && it["of"]!!.jsonObject.size == 1 }
            val tag = tags.list("tags")[0].jsonObject.text("id")
            harness.call("""{"do":"tag_set","playlist":"$id","tag":"$tag","tagged":false}""")
            harness.value(5) { it["of"]!!.jsonObject.isEmpty() }

            // The queue is stopped first, so that nothing is asked of YouTube.
            harness.call("""{"do":"download_pause_all"}""")
            harness.call("""{"do":"download","songs":[${song(2)}]}""")
            harness.value(1) { it.list("waiting").size == 1 }
            harness.call("""{"do":"download_remove","ids":["seed2"]}""")
            harness.value(1) { it.list("settled").size == 1 }

            harness.call("""{"do":"dislike","song":${song(1)}}""")
            harness.value(1) { it.list("disliked").size == 1 }
            harness.value(2) { it.list("songs").isEmpty() }

            harness.call("""{"watch":"stats","sub":6,"option":"CONTINUOUS","index":5}""")
            assertEquals("0", harness.value(6) { true }.text("plays"))
            val topics = harness.core.topics!!
            for (sub in 1..6) harness.call("""{"unwatch":$sub}""")
            waitFor("no collector") { topics.collectors.get() == 0 }
        }
    }

    @Test
    fun playlistCardCarriesBrowseId() {
        Harness(temp.newFolder("data-f1")).use { harness ->
            harness.start()
            val db = harness.core.app!!.koin.get<Library>().database
            runBlocking {
                val now = LocalDateTime.now()
                db.insert(PlaylistEntity(id = "LPdev", name = "On PC", browseId = null, isEditable = true, bookmarkedAt = now))
                db.insert(PlaylistEntity(id = "LPyt", name = "Synced YT", browseId = "VLPLyt1", isEditable = true, bookmarkedAt = now))
            }
            harness.call("""{"watch":"library_playlists","sub":10,"sort":"NAME","descending":false,"tags":[]}""")
            val cards = harness.value(10) { it.list("cards").size == 2 }.list("cards")
            val byId = cards.associate { it.jsonObject["card"]!!.jsonObject.text("id") to it.jsonObject }
            assertEquals(JsonNull, byId["LPdev"]!!["browseId"])
            assertEquals("VLPLyt1", byId["LPyt"]!!["browseId"]?.jsonPrimitive?.content)
        }
    }

    @Test
    fun historyRowCarriesLocalizedTime() {
        Harness(temp.newFolder("data-f2")).use { harness ->
            harness.start()
            val db = harness.core.app!!.koin.get<Library>().database
            val at = LocalDateTime.of(2026, 12, 25, 14, 30)
            runBlocking {
                db.insert(SongEntity(id = "seed-h1", title = "History Song", duration = 120))
                db.insert(Event(songId = "seed-h1", timestamp = at, playTime = 60_000L))
            }
            harness.call("""{"do":"set","key":"appLanguage","value":"de"}""")
            harness.call("""{"watch":"history","sub":11}""")
            val dePlay =
                harness
                    .value(11) { it.list("plays").size == 1 && it.list("plays")[0].jsonObject["time"]?.jsonPrimitive?.content == "14:30" }
                    .list("plays")[0]
                    .jsonObject
            assertEquals("14:30", dePlay["time"]?.jsonPrimitive?.content)
            harness.call("""{"do":"set","key":"appLanguage","value":"en"}""")
            val enPlay =
                harness
                    .value(11) {
                        val t = it.list("plays").firstOrNull()?.jsonObject?.get("time")?.jsonPrimitive?.content ?: ""
                        t.contains("2:30") && t.contains("PM")
                    }.list("plays")[0]
                    .jsonObject
            val enTime = enPlay["time"]!!.jsonPrimitive.content
            assertEquals(true, enTime.contains("2:30") && enTime.contains("PM"))
        }
    }

    @Test
    fun libraryAlbumAndArtistCardsCarrySavedState() {
        Harness(temp.newFolder("data-f3")).use { harness ->
            harness.start()
            val db = harness.core.app!!.koin.get<Library>().database
            val now = LocalDateTime.now()
            runBlocking {
                db.insert(AlbumEntity(id = "MPREsaved", title = "Saved Album", songCount = 1, duration = 120, bookmarkedAt = now, playlistId = "OLAK5saved"))
                db.insert(AlbumEntity(id = "MPREunsaved", title = "Unsaved Album", songCount = 1, duration = 120, bookmarkedAt = null))
                db.insert(ArtistEntity(id = "UCsaved", name = "Saved Artist", bookmarkedAt = now))
                db.insert(ArtistEntity(id = "UCunsaved", name = "Unsaved Artist", bookmarkedAt = null))
                db.insert(SongEntity(id = "s-a1", title = "Song 1", duration = 120, albumId = "MPREsaved", albumName = "Saved Album", inLibrary = now))
                db.insert(SongEntity(id = "s-a2", title = "Song 2", duration = 120, albumId = "MPREunsaved", albumName = "Unsaved Album", inLibrary = now))
                db.insert(SongEntity(id = "s-a3", title = "Song 3", duration = 120, albumId = "MPREnoentry", albumName = "No Entry", inLibrary = now))
                db.insert(SongArtistMap(songId = "s-a1", artistId = "UCsaved", position = 0))
                db.insert(SongArtistMap(songId = "s-a2", artistId = "UCunsaved", position = 0))
            }
            harness.call("""{"watch":"library_albums","sub":12,"filter":"LIBRARY","sort":"NAME","descending":false}""")
            val albums = harness.value(12) { it.list("cards").size == 3 }.list("cards").associate { it.jsonObject.text("id") to it.jsonObject }
            assertEquals("true", albums["MPREsaved"]!!["saved"]?.jsonPrimitive?.content)
            assertEquals("false", albums["MPREunsaved"]!!["saved"]?.jsonPrimitive?.content)
            // For the menu: artists, the album's playlist as its link, and no "save" without an entry.
            assertTrue("Saved Artist" in albums["MPREsaved"]!!["artists"].toString())
            assertTrue("list=OLAK5saved" in albums["MPREsaved"]!!["link"].toString())
            assertTrue("true" !in albums["MPREsaved"]!!["editable"].toString())
            assertEquals("true", albums["MPREnoentry"]!!["editable"]?.jsonPrimitive?.content)

            harness.call("""{"watch":"library_artists","sub":13,"filter":"LIBRARY","sort":"NAME","descending":false}""")
            val artists = harness.value(13) { it.list("cards").size == 2 }.list("cards").associate { it.jsonObject.text("id") to it.jsonObject }
            assertEquals("true", artists["UCsaved"]!!["saved"]?.jsonPrimitive?.content)
            assertEquals("false", artists["UCunsaved"]!!["saved"]?.jsonPrimitive?.content)
        }
    }
}
