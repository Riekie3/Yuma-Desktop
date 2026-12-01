/*
 * YumaPlayer (2026) | Modified work by MuwMix
 * ArchiveTune (2026) | Original work by © Rukamori
 * GPL-3.0 License | Contributors: see git history
 *
 * Ported from app/src/main/kotlin/moe/rukamori/archivetune/ui/screens/playlist/
 * SpotifyPlaylistScreen.kt and spotify/SpotifyPlaylistQueue.kt @ 525b6cf.
 */
package app.yumadesktop.ui.online

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import app.yumadesktop.player.Track
import app.yumadesktop.resources.Res
import app.yumadesktop.resources.desktop_empty_page
import app.yumadesktop.resources.desktop_song_count
import app.yumadesktop.resources.desktop_spotify_matching
import app.yumadesktop.resources.desktop_spotify_no_match
import app.yumadesktop.resources.music_note
import app.yumadesktop.resources.play
import app.yumadesktop.resources.play_all
import app.yumadesktop.resources.shuffle
import app.yumadesktop.search.formatDuration
import app.yumadesktop.spotify.SpotifyMatcher
import app.yumadesktop.spotify.SpotifySong
import app.yumadesktop.ui.items.SpotifySongMenu
import app.yumadesktop.ui.items.LocalOnline
import app.yumadesktop.ui.items.OnlinePage
import app.yumadesktop.ui.items.PageButton
import app.yumadesktop.ui.items.PageButtons
import app.yumadesktop.ui.library.EmptyList
import app.yumadesktop.ui.theme.LocalYumaColors
import app.yumadesktop.ui.yds.Cover
import app.yumadesktop.ui.yds.YdsListItem
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import org.jetbrains.compose.resources.stringResource

/** How many songs are looked for at once before the searches slow down. */
private const val QUICK_MATCHES = 5
private const val MATCH_SPACING_MS = 1_500L

/**
 * The songs of [songs] found on YouTube Music, one at a time; songs without a match are left
 * out. After the first few, the searches are spread out.
 */
fun SpotifyMatcher.parts(songs: List<SpotifySong>): Flow<List<Track>> =
    flow {
        var found = 0
        for (song in songs) {
            val track = match(song) ?: continue
            emit(listOf(track))
            if (++found >= QUICK_MATCHES) delay(MATCH_SPACING_MS)
        }
    }

@Composable
fun SpotifyPlaylistScreen(
    playlistId: String,
    title: String,
) {
    val online = LocalOnline.current ?: return
    val spotify = online.spotify ?: return
    OnlinePage("spotify:$playlistId", { spotify.playlistTracks(playlistId).getOrThrow() }) { songs, _ ->
        SpotifySongs(title, songs)
    }
}

@Composable
private fun SpotifySongs(
    title: String,
    songs: List<SpotifySong>,
) {
    val online = LocalOnline.current ?: return
    val matcher = online.spotifyMatcher
    val filler = online.filler
    val secondary = LocalYumaColors.current.textSecondary
    var nothing by remember { mutableStateOf(false) }

    if (songs.isEmpty()) {
        EmptyList(Res.drawable.music_note, stringResource(Res.string.desktop_empty_page))
        return
    }

    fun play(list: List<SpotifySong>) {
        if (matcher == null || filler == null) return
        nothing = false
        filler.play(matcher.parts(list), onNothing = { nothing = true })
    }

    val canPlay = matcher != null && filler != null
    LazyColumn(contentPadding = PaddingValues(bottom = 24.dp), modifier = Modifier.fillMaxSize().testTag("spotify-playlist")) {
        item(key = "header") {
            Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)) {
                PageButtons {
                    PageButton(
                        stringResource(Res.string.play_all),
                        Res.drawable.play,
                        "spotify-play",
                        onClick = { play(songs) },
                        primary = true,
                        enabled = canPlay,
                    )
                    PageButton(
                        stringResource(Res.string.shuffle),
                        Res.drawable.shuffle,
                        "spotify-shuffle",
                        onClick = { play(songs.shuffled()) },
                        enabled = canPlay,
                    )
                }
                Text(
                    stringResource(Res.string.desktop_song_count, songs.size) + " • " +
                        stringResource(
                            if (nothing) Res.string.desktop_spotify_no_match else Res.string.desktop_spotify_matching,
                        ),
                    style = MaterialTheme.typography.bodySmall,
                    color = secondary,
                    modifier = Modifier.padding(top = 8.dp).testTag("spotify-note"),
                )
            }
        }
        items(songs.size, key = { "$it-${songs[it].id}" }) { index ->
            val song = songs[index]
            SpotifySongMenu(song) {
                YdsListItem(
                    title = song.title,
                    subtitle = listOfNotNull(song.artists.joinToString().takeIf { it.isNotBlank() }, song.album).joinToString(" • "),
                    modifier = Modifier.fillMaxWidth().testTag("spotify-song"),
                    onClick = if (canPlay) ({ play(songs.drop(index)) }) else null,
                    thumbnail = {
                        Box(Modifier.height(48.dp), contentAlignment = Alignment.Center) {
                            Cover(song.imageUrl, 48.dp, placeholder = Res.drawable.music_note)
                        }
                    },
                    trailing = {
                        if (song.durationMs > 0) {
                            Text(formatDuration(song.durationMs / 1000), style = MaterialTheme.typography.labelSmall, color = secondary)
                        }
                    },
                )
            }
        }
    }
}
