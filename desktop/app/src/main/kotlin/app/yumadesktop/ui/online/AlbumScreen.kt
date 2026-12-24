/*
 * YumaPlayer (2026) | Modified work by MuwMix
 * ArchiveTune (2026) | Original work by © Rukamori
 * GPL-3.0 License | Contributors: see git history
 *
 * Ported from app/src/main/kotlin/moe/rukamori/archivetune/ui/screens/album/ @ 525b6cf.
 * Desktop: the cover sits beside the title; downloads are left out.
 */
package app.yumadesktop.ui.online

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.yumadesktop.player.PlayerController
import app.yumadesktop.player.Track
import app.yumadesktop.player.toTrack
import app.yumadesktop.resources.Res
import app.yumadesktop.resources.add
import app.yumadesktop.resources.album
import app.yumadesktop.resources.check
import app.yumadesktop.resources.desktop_release_single
import app.yumadesktop.resources.desktop_save_to_library
import app.yumadesktop.resources.desktop_saved_to_library
import app.yumadesktop.resources.desktop_song_count
import app.yumadesktop.resources.ep
import app.yumadesktop.resources.other_versions
import app.yumadesktop.resources.play_all
import app.yumadesktop.resources.play
import app.yumadesktop.resources.shuffle
import app.yumadesktop.resources.sort_by_album
import app.yumadesktop.search.formatDuration
import app.yumadesktop.ui.items.CopyLinkButton
import app.yumadesktop.ui.items.LocalPageActions
import app.yumadesktop.ui.items.OnlinePage
import app.yumadesktop.ui.items.PageButton
import app.yumadesktop.ui.items.PageButtons
import app.yumadesktop.ui.items.Shelf
import app.yumadesktop.ui.items.YtItemCard
import app.yumadesktop.ui.items.pageFilter
import app.yumadesktop.ui.library.DownloadAllButtons
import app.yumadesktop.ui.library.LocalLibrary
import app.yumadesktop.ui.library.TrackRow
import app.yumadesktop.ui.shell.Screen
import app.yumadesktop.ui.theme.LocalYumaColors
import app.yumadesktop.ui.yds.Cover
import app.yumadesktop.ui.yds.coverShape
import app.yumadesktop.ui.yds.yumaClickable
import kotlinx.coroutines.flow.flowOf
import re.muwmix.yuma.innertube.models.AlbumReleaseType
import re.muwmix.yuma.innertube.pages.AlbumPage
import org.jetbrains.compose.resources.stringResource

private val CoverSize = 220.dp

@Composable
fun AlbumScreen(browseId: String) {
    OnlinePage("album:$browseId", { it.album(browseId) }) { page, _ -> AlbumContent(page) }
}

@Composable
private fun AlbumContent(page: AlbumPage) {
    val actions = LocalPageActions.current
    val filter = pageFilter() ?: return
    val tracks =
        remember(page, filter) {
            filter.apply(page.songs).map { song ->
                val track = song.toTrack()
                // Songs on an album's page need not say which album they are on.
                track.copy(albumId = track.albumId ?: page.album.browseId, albumName = track.albumName ?: page.album.title)
            }
        }
    val versions = remember(page, filter) { filter.apply(page.otherVersions) }

    LazyColumn(contentPadding = PaddingValues(bottom = 24.dp), modifier = Modifier.fillMaxSize().testTag("album-page")) {
        item(key = "header") { AlbumHeader(page, tracks) }
        items(tracks.size, key = { "$it-${tracks[it].id}" }) { index ->
            val track = tracks[index]
            Box(Modifier.padding(horizontal = 8.dp)) {
                TrackRow(
                    track,
                    playing = track.id == actions.nowPlayingId,
                    onClick = actions.play?.let { play -> { play(tracks, index) } },
                    testTag = "album-song",
                    artwork = false,
                    leading = {
                        Text(
                            "${index + 1}",
                            style = MaterialTheme.typography.bodyMedium,
                            color = LocalYumaColors.current.textSecondary,
                            textAlign = TextAlign.Center,
                            modifier = Modifier.width(40.dp).padding(end = 12.dp),
                        )
                    },
                )
            }
        }
        if (versions.isNotEmpty()) {
            item(key = "other-versions") {
                Shelf(stringResource(Res.string.other_versions), Modifier.testTag("other-versions")) {
                    items(versions.size, key = { "$it-${versions[it].id}" }) { YtItemCard(versions[it]) }
                }
            }
        }
    }
}

@Composable
private fun AlbumHeader(
    page: AlbumPage,
    tracks: List<Track>,
) {
    val actions = LocalPageActions.current
    val library = LocalLibrary.current
    val album = page.album
    val secondary = LocalYumaColors.current.textSecondary
    val savedFlow = remember(library, album.browseId) { library?.bookmarks?.albumSaved(album.browseId) ?: flowOf(false) }
    val saved by savedFlow.collectAsState(false)
    val canPlay = actions.play != null && tracks.isNotEmpty()

    Row(
        Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, bottom = 16.dp),
        verticalAlignment = Alignment.Bottom,
        horizontalArrangement = Arrangement.spacedBy(24.dp),
    ) {
        Cover(album.thumbnail, CoverSize, shape = coverShape(radius = 12.dp), placeholder = Res.drawable.album)
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(
                album.title,
                style = MaterialTheme.typography.headlineMedium,
                fontWeight = FontWeight.Bold,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.testTag("album-title"),
            )
            // Each artist opens their page.
            FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                album.artists.orEmpty().forEach { artist ->
                    val id = artist.id
                    Text(
                        artist.name,
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.primary,
                        modifier =
                            if (id == null) {
                                Modifier
                            } else {
                                Modifier
                                    .pointerHoverIcon(PointerIcon.Hand)
                                    .yumaClickable { actions.open(Screen.Artist(id, artist.name)) }
                                    .testTag("album-artist")
                            },
                    )
                }
            }
            val kind =
                stringResource(
                    when (album.releaseType) {
                        AlbumReleaseType.ALBUM -> Res.string.sort_by_album
                        AlbumReleaseType.SINGLE -> Res.string.desktop_release_single
                        AlbumReleaseType.EP -> Res.string.ep
                    },
                )
            val seconds = tracks.sumOf { it.durationSeconds ?: 0 }
            Text(
                listOfNotNull(
                    kind,
                    album.year?.toString(),
                    stringResource(Res.string.desktop_song_count, tracks.size),
                    if (seconds > 0) formatDuration(seconds) else null,
                ).joinToString(" • "),
                style = MaterialTheme.typography.bodyMedium,
                color = secondary,
            )
            PageButtons(Modifier.padding(top = 8.dp)) {
                PageButton(
                    stringResource(Res.string.play_all),
                    Res.drawable.play,
                    "album-play",
                    onClick = { actions.play?.invoke(tracks, PlayerController.FROM_START) },
                    primary = true,
                    enabled = canPlay,
                )
                PageButton(
                    stringResource(Res.string.shuffle),
                    Res.drawable.shuffle,
                    "album-shuffle",
                    onClick = { actions.play?.invoke(tracks.shuffled(), PlayerController.FROM_START) },
                    enabled = canPlay,
                )
                DownloadAllButtons(tracks)
                if (library != null) {
                    PageButton(
                        stringResource(if (saved) Res.string.desktop_saved_to_library else Res.string.desktop_save_to_library),
                        if (saved) Res.drawable.check else Res.drawable.add,
                        "album-save",
                        onClick = { library.bookmarks.toggleAlbum(page) },
                    )
                }
                CopyLinkButton(album.shareLink)
            }
        }
    }
}
