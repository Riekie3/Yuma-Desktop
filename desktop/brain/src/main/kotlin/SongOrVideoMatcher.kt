/*
 * Yuma Desktop: unofficial desktop port of YumaPlayer.
 * GPL-3.0 License | Contributors: see git history
 */
package app.yumadesktop.brain

import app.yumadesktop.data.db.MusicDatabase
import app.yumadesktop.player.Track
import app.yumadesktop.spotify.SpotifyMatcher
import app.yumadesktop.spotify.SpotifySong
import re.muwmix.yuma.innertube.models.SongItem
import kotlin.math.abs

/** How much longer or shorter than the Spotify song a video may be: intros and endings, no more. */
private const val VIDEO_SLACK_SECONDS = 90

/** What uploaders put after a video's title, brackets or not ("... | Official Music Video"). */
private val VIDEO_ENDING =
    Regex(
        """(?:[\s|:\-–—]*\b(?:official(?:\s+(?:music\s+video|lyrics?\s+video|video|audio|mv))?""" +
            """|music\s+video|lyrics?\s+video|video\s+lirik|lirik\s+video))+\s*$""",
        RegexOption.IGNORE_CASE,
    )

private fun plainTitle(title: String): String = title.replace(VIDEO_ENDING, "").ifBlank { title }

/**
 * The Spotify copy's second chance: a song that is not among YouTube Music's songs is looked for
 * among its videos, since many small releases are only there. The rules for name and artist are the
 * ones for songs. A video must also be about as long as the song, so that a teaser or an hour-long
 * repeat is not taken.
 */
internal class SongOrVideoMatcher(
    private val database: MusicDatabase,
    private val songs: SpotifyMatcher,
    /** Videos YouTube Music finds for a query. */
    private val videos: suspend (String) -> List<SongItem>,
) {
    suspend fun match(song: SpotifySong): Track? = songs.match(song) ?: video(song)

    private suspend fun video(song: SpotifySong): Track? {
        val wanted = song.durationMs / 1000
        val matcher =
            SpotifyMatcher(database) { query ->
                videos(query)
                    .filter { video ->
                        val length = video.duration
                        length != null && (wanted <= 0 || abs(length - wanted) <= VIDEO_SLACK_SECONDS)
                    }.map { it.copy(title = plainTitle(it.title)) }
            }
        // A video's title and channel are not the song's name and artist.
        return matcher.match(song)?.copy(
            title = song.title,
            artists = song.artists.joinToString(),
            artistList = emptyList(),
            albumId = null,
            albumName = null,
        )
    }
}
