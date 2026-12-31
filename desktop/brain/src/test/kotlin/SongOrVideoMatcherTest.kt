/*
 * Yuma Desktop: unofficial desktop port of YumaPlayer.
 * GPL-3.0 License | Contributors: see git history
 */
package app.yumadesktop.brain

import app.yumadesktop.data.db.MusicDatabase
import app.yumadesktop.spotify.SpotifyMatcher
import app.yumadesktop.spotify.SpotifySong
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import re.muwmix.yuma.innertube.models.Artist
import re.muwmix.yuma.innertube.models.SongItem
import java.io.File

class SongOrVideoMatcherTest {
    @get:Rule
    val temp = TemporaryFolder()

    private val database by lazy { MusicDatabase.open(File(temp.root, "db")) }
    private var videoSearches = 0

    @After
    fun close() = database.close()

    private fun item(
        id: String,
        title: String,
        channel: String,
        seconds: Int?,
    ) = SongItem(
        id = id,
        title = title,
        artists = listOf(Artist(channel, "UC$id")),
        duration = seconds,
        thumbnail = "",
    )

    private fun song(
        title: String = "Glass Meadow",
        artist: String = "Paper Lantern",
    ) = SpotifySong(id = "s-$title", title = title, artists = listOf(artist), durationMs = 230_000)

    private fun matcher(
        songs: List<SongItem> = emptyList(),
        videos: List<SongItem> = emptyList(),
    ) = SongOrVideoMatcher(database, SpotifyMatcher(database) { songs }) {
        videoSearches++
        videos
    }

    private fun match(
        matcher: SongOrVideoMatcher,
        song: SpotifySong = song(),
    ) = runBlocking { matcher.match(song) }

    @Test
    fun aSongFoundAmongTheSongsAsksForNoVideos() {
        val found = match(matcher(songs = listOf(item("audio", "Glass Meadow", "Paper Lantern", 231))))
        assertEquals("audio", found?.id)
        assertEquals(0, videoSearches)
    }

    @Test
    fun aVideoOfTheSongIsTakenAndKeepsTheSpotifyNames() {
        val video = item("video", "Paper Lantern - Glass Meadow (Official Music Video)", "Some Records", 262)
        val found = match(matcher(videos = listOf(video)))
        assertEquals("video", found?.id)
        assertEquals("Glass Meadow", found?.title)
        assertEquals("Paper Lantern", found?.artists)
        assertEquals(emptyList<Any>(), found?.artistList)
    }

    @Test
    fun aOneWordTitleWithoutBracketsIsFoundToo() {
        val video = item("video", "Paper Lantern - Meadow Official Music Video", "Some Records", 240)
        assertEquals("video", match(matcher(videos = listOf(video)), song(title = "Meadow"))?.id)
    }

    @Test
    fun teasersRepeatsCoversAndOtherArtistsAreNotTaken() {
        val wrong =
            listOf(
                item("teaser", "Paper Lantern - Glass Meadow (Teaser)", "Some Records", 30),
                item("hour", "Paper Lantern - Glass Meadow", "Some Records", 3600),
                item("unknown", "Paper Lantern - Glass Meadow", "Some Records", null),
                item("cover", "Glass Meadow - Paper Lantern cover", "A Fan", 230),
                item("other", "Tin Harbour - Glass Meadow", "Tin Harbour", 230),
            )
        assertNull(match(matcher(videos = wrong)))
    }
}
