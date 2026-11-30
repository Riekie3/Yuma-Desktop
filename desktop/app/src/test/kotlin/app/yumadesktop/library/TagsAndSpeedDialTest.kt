/*
 * Yuma Desktop: unofficial desktop port of YumaPlayer.
 * GPL-3.0 License | Contributors: see git history
 */
package app.yumadesktop.library

import app.yumadesktop.settings.SpeedDialSongIdsKey
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class TagsAndSpeedDialTest {
    @get:Rule
    val temp = TemporaryFolder()

    private fun withLibrary(block: suspend TestLibrary.() -> Unit) =
        TestLibrary(temp.root).use { saved -> runBlocking { withTimeout(20_000) { saved.block() } } }

    @Test
    fun pinsAreReadAndWrittenAsAndroidDoes() {
        val pins = parseSpeedDialPins("abc, playlist:PL1,artist:UC1,abc,bogus:x,album:")
        assertEquals(
            listOf("song:abc", "playlist:PL1", "artist:UC1"),
            pins.map { it.encode() },
        )
        val song = SpeedDialPin(SpeedDialPinType.SONG, "abc")
        assertEquals("playlist:PL1,artist:UC1", serializeSpeedDialPins(toggleSpeedDialPin(pins, song)))
        val many = (1..30).fold(emptyList<SpeedDialPin>()) { all, n -> toggleSpeedDialPin(all, SpeedDialPin(song.type, "$n")) }
        assertEquals(MaxSpeedDialPins, many.size)
    }

    @Test
    fun pinnedThingsAreStillThereAfterARestartInPinOrder() {
        var playlistId = ""
        withLibrary {
            library.playlists.create("Mix", listOf(savedTrack("m"))).join()
            playlistId = library.playlists.all().first().single().id
            library.speedDial.toggle(savedTrack("a", "Pinned song")).join()
            library.speedDial.toggle(SpeedDialPin(SpeedDialPinType.PLAYLIST, playlistId)).join()
        }
        withLibrary {
            assertEquals("song:a,playlist:$playlistId", settings.get(SpeedDialSongIdsKey))
            val items = library.speedDial.items.first()
            assertEquals("Pinned song", (items[0] as SpeedDialItem.OfSong).song.title)
            assertEquals("Mix", (items[1] as SpeedDialItem.OfPlaylist).playlist.playlist.name)

            // A deleted playlist drops out; unpinning removes the song.
            library.playlists.delete(playlistId).join()
            library.speedDial.toggle(savedTrack("a")).join()
            assertEquals(emptyList<SpeedDialItem>(), library.speedDial.items.first())
        }
    }

    @Test
    fun blockedArtistsAreNotShownOnSpeedDial() =
        withLibrary {
            library.speedDial.toggle(savedTrack("a", artist = "Bad", artistId = "UCbad")).join()
            library.speedDial.toggle(savedTrack("b", artist = "Good", artistId = "UCgood")).join()
            library.artistBlocks.block("UCbad", "Bad").join()
            val shown = library.speedDial.items.first { it.size == 1 }
            assertEquals("song:b", shown.single().pin.encode())
        }

    @Test
    fun aFullSpeedDialTakesNoMore() =
        withLibrary {
            for (n in 1..MaxSpeedDialPins + 1) library.speedDial.toggle(savedTrack("$n")).join()
            val pins = library.speedDial.pins.first()
            assertEquals(MaxSpeedDialPins, pins.size)
            assertEquals("25", pins.last().id)
        }

    @Test
    fun tagsFilterPlaylistsAndGoWithDeletion() =
        withLibrary {
            library.playlists.create("Quiet", listOf(savedTrack("a"))).join()
            library.playlists.create("Loud", listOf(savedTrack("b"))).join()
            val (quiet, loud) = listOf("Quiet", "Loud").map { name -> library.playlists.all().first().first { it.title == name }.id }

            library.tags.create("  Chill ", "#4ECDC4", quiet).join()
            library.tags.create("Gym", "#FF6B6B", loud).join()
            library.tags.create("   ", "#FF6B6B", loud).join()
            val (chill, gym) = library.tags.tags.first()
            assertEquals(listOf("Chill", "Gym"), listOf(chill.name, gym.name))

            assertEquals(setOf(quiet), library.tags.playlistsWithAny(listOf(chill.id)).first())
            assertEquals(setOf(quiet, loud), library.tags.playlistsWithAny(listOf(chill.id, gym.id)).first())

            library.tags.setTagged(loud, chill.id, true).join()
            library.tags.setTagged(quiet, chill.id, false).join()
            assertEquals(setOf(loud), library.tags.playlistsWithAny(listOf(chill.id)).first())

            library.tags.update(chill, "Calm", "#45B7D1").join()
            assertEquals("Calm", library.tags.tagsOf(loud).first().first { it.id == chill.id }.name)
            library.tags.delete(chill).join()
            assertEquals(listOf("Gym"), library.tags.tagsOf(loud).first().map { it.name })
        }
}
