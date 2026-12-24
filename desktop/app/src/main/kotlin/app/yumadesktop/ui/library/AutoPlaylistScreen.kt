/*
 * Yuma Desktop: unofficial desktop port of YumaPlayer.
 * GPL-3.0 License | Contributors: see git history
 */
package app.yumadesktop.ui.library

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import app.yumadesktop.data.constants.SongSortType
import app.yumadesktop.library.AutoPlaylistKind
import app.yumadesktop.library.SongFilter
import app.yumadesktop.library.TopPeriod
import app.yumadesktop.library.toTrack
import app.yumadesktop.player.Track
import app.yumadesktop.resources.Res
import app.yumadesktop.resources.all_time
import app.yumadesktop.resources.desktop_no_liked_songs
import app.yumadesktop.resources.desktop_no_top_songs
import app.yumadesktop.resources.favorite_border
import app.yumadesktop.resources.past_24_hours
import app.yumadesktop.resources.past_month
import app.yumadesktop.resources.past_week
import app.yumadesktop.resources.past_year
import app.yumadesktop.resources.trending_up
import app.yumadesktop.settings.TopPeriodKey
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource

private val TopPeriod.label: StringResource
    get() =
        when (this) {
            TopPeriod.ALL_TIME -> Res.string.all_time
            TopPeriod.DAY -> Res.string.past_24_hours
            TopPeriod.WEEK -> Res.string.past_week
            TopPeriod.MONTH -> Res.string.past_month
            TopPeriod.YEAR -> Res.string.past_year
        }

/** A list the app makes itself: every liked song, or the most played ones of a time. */
@Composable
fun AutoPlaylistScreen(
    kind: AutoPlaylistKind,
    nowPlayingId: String?,
    onPlay: ((List<Track>, Int) -> Unit)?,
) {
    if (kind == AutoPlaylistKind.DOWNLOADED) {
        Column(Modifier.fillMaxSize().padding(horizontal = 16.dp)) { DownloadsList(nowPlayingId, onPlay) }
        return
    }
    if (kind == AutoPlaylistKind.DISLIKED) {
        DislikedList(nowPlayingId, onPlay)
        return
    }
    val library = LocalLibrary.current ?: return
    val settings = library.settings
    val scope = rememberCoroutineScope()
    val saved by
        remember(settings) {
            settings.data.map { values ->
                TopPeriod.entries.firstOrNull { it.name == values[TopPeriodKey] } ?: TopPeriod.ALL_TIME
            }
        }.collectAsState(null)
    val period = saved ?: return
    val songs by
        remember(library, kind, period) {
            when (kind) {
                AutoPlaylistKind.LIKED -> library.browse.songs(SongFilter.LIKED, SongSortType.CREATE_DATE, descending = true)
                else -> library.browse.topSongs(period)
            }
        }.collectAsState(null)
    val tracks = remember(songs) { songs?.map { it.toTrack() } }

    Column(Modifier.fillMaxSize().padding(horizontal = 16.dp)) {
        if (kind == AutoPlaylistKind.TOP) {
            Row(Modifier.padding(bottom = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                for (choice in TopPeriod.entries) {
                    Chip(stringResource(choice.label), period == choice, "top-period-${choice.name.lowercase()}") {
                        scope.launch { settings.set(TopPeriodKey, choice.name) }
                    }
                }
            }
        }
        when {
            tracks == null -> Unit
            tracks.isEmpty() ->
                if (kind == AutoPlaylistKind.LIKED) {
                    EmptyList(Res.drawable.favorite_border, stringResource(Res.string.desktop_no_liked_songs))
                } else {
                    EmptyList(Res.drawable.trending_up, stringResource(Res.string.desktop_no_top_songs))
                }
            else -> {
                PlayButtons(tracks, onPlay)
                SongList(tracks, nowPlayingId, onPlay)
            }
        }
    }
}
