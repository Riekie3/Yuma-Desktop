/*
 * YumaPlayer (2026) | Modified work by MuwMix
 * ArchiveTune (2026) | Original work by © Rukamori
 * GPL-3.0 License | Contributors: see git history
 *
 * Ported from app/src/main/kotlin/moe/rukamori/archivetune/ui/screens/artist/ @ 525b6cf.
 * Desktop: the picture sits beside the name; the songs saved here show above the online rows.
 */
package app.yumadesktop.ui.online

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.yumadesktop.library.toTrack
import app.yumadesktop.platform.Log
import app.yumadesktop.player.PlayerController
import app.yumadesktop.player.Track
import app.yumadesktop.player.toTrack
import app.yumadesktop.resources.Res
import app.yumadesktop.resources.add
import app.yumadesktop.resources.artist
import app.yumadesktop.resources.check
import app.yumadesktop.resources.desktop_from_your_library
import app.yumadesktop.resources.desktop_show_less
import app.yumadesktop.resources.more
import app.yumadesktop.resources.play
import app.yumadesktop.resources.radio
import app.yumadesktop.resources.see_all
import app.yumadesktop.resources.shuffle
import app.yumadesktop.resources.subscribe
import app.yumadesktop.resources.subscribed
import app.yumadesktop.ui.items.CopyLinkButton
import app.yumadesktop.ui.items.LocalOnline
import app.yumadesktop.ui.items.LocalPageActions
import app.yumadesktop.ui.items.OnlinePage
import app.yumadesktop.ui.items.PageButton
import app.yumadesktop.ui.items.PageButtons
import app.yumadesktop.ui.items.Shelf
import app.yumadesktop.ui.items.YtItemCard
import app.yumadesktop.ui.items.pageFilter
import app.yumadesktop.ui.library.LocalLibrary
import app.yumadesktop.ui.library.TrackRow
import app.yumadesktop.ui.shell.Screen
import app.yumadesktop.ui.theme.LocalYumaColors
import app.yumadesktop.ui.yds.Cover
import app.yumadesktop.ui.yds.NavigationTitle
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import re.muwmix.yuma.innertube.models.SongItem
import re.muwmix.yuma.innertube.models.WatchEndpoint
import re.muwmix.yuma.innertube.pages.ArtistPage
import re.muwmix.yuma.innertube.pages.ArtistSection
import org.jetbrains.compose.resources.stringResource

private val PictureSize = 180.dp

/** How many songs of a row show before "see all". */
private const val SONGS_SHOWN = 5

@Composable
fun ArtistScreen(browseId: String) {
    OnlinePage("artist:$browseId", { it.artist(browseId) }) { page, _ -> ArtistContent(browseId, page) }
}

@Composable
private fun ArtistContent(
    browseId: String,
    page: ArtistPage,
) {
    val actions = LocalPageActions.current
    val library = LocalLibrary.current
    val filter = pageFilter() ?: return
    val sections =
        remember(page, filter) {
            page.sections.mapNotNull { section ->
                val items = filter.apply(section.items)
                if (items.isEmpty()) null else section.copy(items = items)
            }
        }
    val savedSongs =
        remember(library, browseId) { library?.browse?.artistSongs(browseId) ?: flowOf(emptyList()) }
            .collectAsState(emptyList())
    val own = remember(savedSongs.value) { savedSongs.value.map { it.toTrack() } }

    LazyColumn(contentPadding = PaddingValues(bottom = 24.dp), modifier = Modifier.fillMaxSize().testTag("artist-page")) {
        item(key = "header") { ArtistHeader(page, topSongs(sections)) }
        if (own.isNotEmpty()) {
            item(key = "library-title") {
                NavigationTitle(
                    stringResource(Res.string.desktop_from_your_library),
                    onClick = { actions.open(Screen.LibraryArtist(browseId, page.artist.title)) },
                )
            }
            songs(own.take(SONGS_SHOWN), "artist-saved-song")
        }
        sections.forEachIndexed { index, section -> section(index, section) }
    }
}

/** The songs of the first row of songs, which is the artist's best known. */
private fun topSongs(sections: List<ArtistSection>): List<Track> =
    sections
        .firstOrNull { section -> section.items.all { it is SongItem } }
        ?.items
        ?.filterIsInstance<SongItem>()
        ?.map { it.toTrack() }
        .orEmpty()

private fun LazyListScope.songs(
    tracks: List<Track>,
    testTag: String,
) {
    items(tracks.size, key = { "$testTag-$it-${tracks[it].id}" }) { index ->
        val actions = LocalPageActions.current
        val track = tracks[index]
        Box(Modifier.padding(horizontal = 8.dp)) {
            TrackRow(
                track,
                playing = track.id == actions.nowPlayingId,
                onClick = actions.play?.let { play -> { play(tracks, index) } },
                testTag = testTag,
            )
        }
    }
}

/** A row of songs shows as a list; the rest as cards. */
private fun LazyListScope.section(
    index: Int,
    section: ArtistSection,
) {
    val onlySongs = section.items.all { it is SongItem }
    if (onlySongs) {
        item(key = "section-title-$index") {
            val actions = LocalPageActions.current
            SectionTitle(section, actions.open)
        }
        songs(section.items.filterIsInstance<SongItem>().take(SONGS_SHOWN).map { it.toTrack() }, "artist-song")
    } else {
        item(key = "section-$index") {
            val actions = LocalPageActions.current
            Shelf(section.title, onTitleClick = seeAll(section, actions.open)) {
                items(section.items.size, key = { "$it-${section.items[it].id}" }) {
                    YtItemCard(section.items[it], section.items)
                }
            }
        }
    }
}

private fun seeAll(
    section: ArtistSection,
    open: (Screen) -> Unit,
): (() -> Unit)? =
    section.moreEndpoint?.let { endpoint ->
        { open(Screen.ArtistItems(endpoint.browseId, endpoint.params, section.title)) }
    }

@Composable
private fun SectionTitle(
    section: ArtistSection,
    open: (Screen) -> Unit,
) {
    val all = seeAll(section, open)
    Row(verticalAlignment = Alignment.CenterVertically) {
        NavigationTitle(section.title, Modifier.weight(1f))
        if (all != null) {
            TextButton(onClick = all, modifier = Modifier.padding(end = 8.dp).testTag("see-all")) {
                Text(stringResource(Res.string.see_all))
            }
        }
    }
}

@Composable
private fun ArtistHeader(
    page: ArtistPage,
    topSongs: List<Track>,
) {
    val actions = LocalPageActions.current
    val library = LocalLibrary.current
    val online = LocalOnline.current
    val scope = rememberCoroutineScope()
    val artist = page.artist
    val secondary = LocalYumaColors.current.textSecondary
    val savedFlow = remember(library, artist.id) { library?.bookmarks?.artistSaved(artist.id) ?: flowOf(false) }
    val subscribed by savedFlow.collectAsState(false)
    var fetching by remember { mutableStateOf(false) }

    /** Plays what YouTube Music gives for [endpoint]; without it, or when it fails, [fallback]. */
    fun playFrom(
        endpoint: WatchEndpoint?,
        fallback: List<Track>,
    ) {
        val play = actions.play ?: return
        if (endpoint == null || online == null) {
            if (fallback.isNotEmpty()) play(fallback, PlayerController.FROM_START)
            return
        }
        fetching = true
        scope.launch {
            val queue =
                try {
                    online.api.queue(endpoint).map { it.toTrack() }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Log.w("pages", "Could not read the artist's queue: ${e.javaClass.simpleName}")
                    emptyList()
                }
            fetching = false
            val tracks = queue.ifEmpty { fallback }
            if (tracks.isNotEmpty()) play(tracks, PlayerController.FROM_START)
        }
    }

    Row(
        Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, bottom = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(24.dp),
    ) {
        Cover(artist.thumbnail, PictureSize, shape = CircleShape, placeholder = Res.drawable.artist)
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(
                artist.title,
                style = MaterialTheme.typography.headlineLarge,
                fontWeight = FontWeight.Bold,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.testTag("artist-name"),
            )
            val numbers = listOfNotNull(artist.subscriberCountText, artist.monthlyListenerCountText).filter { it.isNotBlank() }
            if (numbers.isNotEmpty()) {
                Text(numbers.joinToString(" • "), style = MaterialTheme.typography.bodyMedium, color = secondary)
            }
            page.description?.takeIf { it.isNotBlank() }?.let { Description(it) }
            PageButtons(Modifier.padding(top = 8.dp)) {
                val canPlay = actions.play != null && !fetching
                val playable = artist.playEndpoint != null || topSongs.isNotEmpty()
                PageButton(
                    stringResource(Res.string.play),
                    Res.drawable.play,
                    "artist-play",
                    onClick = { playFrom(artist.playEndpoint, topSongs) },
                    primary = true,
                    enabled = canPlay && playable,
                )
                if (artist.shuffleEndpoint != null || topSongs.isNotEmpty()) {
                    PageButton(
                        stringResource(Res.string.shuffle),
                        Res.drawable.shuffle,
                        "artist-shuffle",
                        onClick = { playFrom(artist.shuffleEndpoint, topSongs.shuffled()) },
                        enabled = canPlay,
                    )
                }
                if (artist.radioEndpoint != null) {
                    PageButton(
                        stringResource(Res.string.radio),
                        Res.drawable.radio,
                        "artist-radio",
                        onClick = { playFrom(artist.radioEndpoint, topSongs) },
                        enabled = canPlay,
                    )
                }
                if (library != null) {
                    PageButton(
                        stringResource(if (subscribed) Res.string.subscribed else Res.string.subscribe),
                        if (subscribed) Res.drawable.check else Res.drawable.add,
                        "artist-subscribe",
                        onClick = { library.bookmarks.toggleArtist(artist) },
                    )
                }
                CopyLinkButton(artist.shareLink)
            }
        }
    }
}

/** A few lines about the artist; "more" shows it all. */
@Composable
private fun Description(text: String) {
    var open by rememberSaveable(text) { mutableStateOf(false) }
    var long by remember(text) { mutableStateOf(false) }
    Column(Modifier.widthIn(max = 720.dp)) {
        Text(
            text,
            style = MaterialTheme.typography.bodySmall,
            color = LocalYumaColors.current.textSecondary,
            maxLines = if (open) Int.MAX_VALUE else 3,
            overflow = TextOverflow.Ellipsis,
            onTextLayout = { if (!open) long = it.hasVisualOverflow },
        )
        if (long || open) {
            TextButton(onClick = { open = !open }, modifier = Modifier.testTag("artist-more")) {
                Text(stringResource(if (open) Res.string.desktop_show_less else Res.string.more))
            }
        }
    }
}
