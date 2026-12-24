/*
 * YumaPlayer (2026) | Modified work by MuwMix
 * ArchiveTune (2026) | Original work by © Rukamori
 * GPL-3.0 License | Contributors: see git history
 */
// Ported from app/src/main/kotlin/moe/rukamori/archivetune/ui/screens/yearinmusic/ @ 525b6cf
package app.yumadesktop.ui.stats

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.yumadesktop.library.toTrack
import app.yumadesktop.player.PlayerController
import app.yumadesktop.player.Track
import app.yumadesktop.resources.Res
import app.yumadesktop.resources.artist
import app.yumadesktop.resources.music_note
import app.yumadesktop.resources.n_time
import app.yumadesktop.resources.play_all
import app.yumadesktop.resources.top_songs
import app.yumadesktop.resources.year_in_music_empty_subtitle
import app.yumadesktop.resources.year_in_music_empty_title
import app.yumadesktop.resources.year_in_music_intro_details
import app.yumadesktop.resources.year_in_music_intro_hero
import app.yumadesktop.resources.year_in_music_minutes_label
import app.yumadesktop.resources.year_in_music_minutes_unit
import app.yumadesktop.resources.year_in_music_plays_label
import app.yumadesktop.resources.year_in_music_ranked_albums
import app.yumadesktop.resources.year_in_music_ranked_artists
import app.yumadesktop.resources.year_in_music_recap
import app.yumadesktop.resources.year_in_music_top_track
import app.yumadesktop.resources.year_in_music_totals_title
import app.yumadesktop.stats.StatOption
import app.yumadesktop.stats.Stats
import app.yumadesktop.stats.StatsController
import app.yumadesktop.stats.timeSpan
import app.yumadesktop.ui.library.EmptyList
import app.yumadesktop.ui.library.LocalLibrary
import app.yumadesktop.ui.yds.Cover
import app.yumadesktop.ui.yds.coverShape
import org.jetbrains.compose.resources.pluralStringResource
import org.jetbrains.compose.resources.stringResource
import java.time.LocalDateTime
import java.util.Locale

// The recap's own colours, the same in light and dark.
private val RecapBlack = Color(0xFF070707)
private val RecapRed = Color(0xFFFF0033)
private val RecapRedDeep = Color(0xFFB60024)
private val RecapCream = Color(0xFFFFF7EF)
private val RecapYellow = Color(0xFFFFD447)
private val RecapGreen = Color(0xFF1ED760)
private val RecapPurple = Color(0xFF8A2CFF)
private val RecapBlue = Color(0xFF7CB7FF)
private val RecapSurface = Color(0xFF121212)
private val RecapInk = Color(0xFF151515)

private val ContentWidth = 720.dp

/** How many each ranked card lists. */
private const val RANKED = 5

/** The recap of one year of the local listening history. */
@Composable
fun YearInMusicScreen(
    onPlay: ((List<Track>, Int) -> Unit)?,
    now: LocalDateTime = remember { LocalDateTime.now() },
) {
    val library = LocalLibrary.current ?: return
    val controller = remember(library) { StatsController(library.database) }
    var year by rememberSaveable { mutableStateOf(now.year) }
    val first by remember(controller) { controller.firstPlay }.collectAsState(null)
    val span = remember(year) { timeSpan(StatOption.YEARS, now.year - year, now) }
    val stats by remember(controller, span) { controller.stats(span) }.collectAsState(null)
    // Read here rather than inside the list, so a new answer redraws the page at once.
    val recap = stats
    val years = (now.year downTo (first?.year ?: now.year).coerceIn(now.year - 50, now.year)).toList()

    LazyColumn(
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 32.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = Modifier.fillMaxSize().testTag("year-list"),
    ) {
        item(key = "years") {
            LazyRow(Modifier.widthIn(max = ContentWidth).fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                items(years.size) { index ->
                    val choice = years[index]
                    FilterChip(
                        selected = choice == year,
                        onClick = { year = choice },
                        label = { Text("$choice") },
                        modifier = Modifier.pointerHoverIcon(PointerIcon.Hand).testTag("year-$choice"),
                    )
                }
            }
        }
        if (recap == null) return@LazyColumn
        if (recap.empty) {
            item(key = "empty") {
                Box(Modifier.height(360.dp)) {
                    EmptyList(
                        Res.drawable.music_note,
                        stringResource(Res.string.year_in_music_empty_title) + "\n" +
                            stringResource(Res.string.year_in_music_empty_subtitle, year),
                    )
                }
            }
            return@LazyColumn
        }
        item(key = "intro") { Intro(year) }
        item(key = "totals") { Totals(recap) }
        recap.songs.firstOrNull()?.let { top ->
            item(key = "top-track") { TopTrack(top.song.title, top.song.artists.joinToString { it.name }, top.song.song.thumbnailUrl, top.plays) }
            item(key = "songs") { Songs(recap, onPlay) }
        }
        if (recap.artists.isNotEmpty()) {
            item(key = "artists") {
                RecapCard("year-artists", Brush.verticalGradient(listOf(RecapPurple, RecapSurface)), RecapCream) {
                    Heading(stringResource(Res.string.year_in_music_ranked_artists))
                    recap.artists.take(RANKED).forEachIndexed { index, artist ->
                        Ranked(
                            index,
                            artist.title,
                            pluralStringResource(Res.plurals.n_time, artist.songCount, artist.songCount),
                            artist.thumbnailUrl,
                            round = true,
                        )
                    }
                }
            }
        }
        if (recap.albums.isNotEmpty()) {
            item(key = "albums") {
                RecapCard("year-albums", Brush.verticalGradient(listOf(RecapBlue, RecapCream)), RecapInk) {
                    Heading(stringResource(Res.string.year_in_music_ranked_albums))
                    recap.albums.take(RANKED).forEachIndexed { index, album ->
                        val plays = album.songCountListened ?: 0
                        Ranked(
                            index,
                            album.title,
                            pluralStringResource(Res.plurals.n_time, plays, plays),
                            album.thumbnailUrl,
                            round = false,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun RecapCard(
    testTag: String,
    background: Brush,
    content: Color,
    body: @Composable ColumnScope.() -> Unit,
) {
    Box(
        Modifier
            .widthIn(max = ContentWidth)
            .fillMaxWidth()
            .clip(RoundedCornerShape(24.dp))
            .background(background)
            .padding(28.dp)
            .testTag(testTag),
    ) {
        androidx.compose.runtime.CompositionLocalProvider(androidx.compose.material3.LocalContentColor provides content) {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp), content = body)
        }
    }
}

@Composable
private fun Heading(text: String) {
    Text(text, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
}

@Composable
private fun Intro(year: Int) {
    RecapCard("year-intro", Brush.linearGradient(listOf(RecapRed, RecapRedDeep, RecapBlack)), RecapCream) {
        Text(stringResource(Res.string.year_in_music_recap), style = MaterialTheme.typography.titleMedium)
        Text("$year", style = MaterialTheme.typography.displayLarge, fontWeight = FontWeight.Black)
        Heading(stringResource(Res.string.year_in_music_intro_hero))
        Text(stringResource(Res.string.year_in_music_intro_details), style = MaterialTheme.typography.bodyLarge)
    }
}

@Composable
private fun Totals(stats: Stats) {
    RecapCard("year-totals", Brush.verticalGradient(listOf(RecapYellow, RecapCream)), RecapInk) {
        Heading(stringResource(Res.string.year_in_music_totals_title))
        Row(horizontalArrangement = Arrangement.spacedBy(48.dp)) {
            Column {
                Text(stringResource(Res.string.year_in_music_minutes_label), style = MaterialTheme.typography.labelLarge)
                Text(
                    "%,d".format(Locale.getDefault(), stats.time / 60_000),
                    style = MaterialTheme.typography.displayMedium,
                    fontWeight = FontWeight.Black,
                    modifier = Modifier.testTag("year-minutes"),
                )
                Text(stringResource(Res.string.year_in_music_minutes_unit), style = MaterialTheme.typography.bodyLarge)
            }
            Column {
                Text(stringResource(Res.string.year_in_music_plays_label), style = MaterialTheme.typography.labelLarge)
                Text(
                    "%,d".format(Locale.getDefault(), stats.plays),
                    style = MaterialTheme.typography.displayMedium,
                    fontWeight = FontWeight.Black,
                    modifier = Modifier.testTag("year-plays"),
                )
            }
        }
    }
}

@Composable
private fun TopTrack(
    title: String,
    artists: String,
    picture: String?,
    plays: Int,
) {
    RecapCard("year-top-track", Brush.linearGradient(listOf(RecapGreen, RecapSurface)), RecapCream) {
        Text(stringResource(Res.string.year_in_music_top_track), style = MaterialTheme.typography.titleMedium)
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(20.dp)) {
            Cover(picture, 160.dp, shape = coverShape(radius = 16.dp))
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(
                    title,
                    style = MaterialTheme.typography.headlineMedium,
                    fontWeight = FontWeight.Black,
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(artists, style = MaterialTheme.typography.titleMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                Text(pluralStringResource(Res.plurals.n_time, plays, plays), style = MaterialTheme.typography.bodyLarge)
            }
        }
    }
}

@Composable
private fun Songs(
    stats: Stats,
    onPlay: ((List<Track>, Int) -> Unit)?,
) {
    val tracks = remember(stats.songs) { stats.songs.take(RANKED).map { it.song.toTrack() } }
    RecapCard("year-songs", Brush.verticalGradient(listOf(RecapRedDeep, RecapBlack)), RecapCream) {
        Heading(stringResource(Res.string.top_songs))
        stats.songs.take(RANKED).forEachIndexed { index, played ->
            Ranked(
                index,
                played.song.title,
                pluralStringResource(Res.plurals.n_time, played.plays, played.plays),
                played.song.song.thumbnailUrl,
                round = false,
            )
        }
        if (onPlay != null) {
            Button(
                onClick = { onPlay(tracks, PlayerController.FROM_START) },
                colors = ButtonDefaults.buttonColors(containerColor = RecapCream, contentColor = RecapInk),
                modifier = Modifier.pointerHoverIcon(PointerIcon.Hand).testTag("year-play"),
            ) {
                Text(stringResource(Res.string.play_all))
            }
        }
    }
}

@Composable
private fun Ranked(
    position: Int,
    name: String,
    detail: String,
    picture: String?,
    round: Boolean,
) {
    Row(
        Modifier.fillMaxWidth().testTag("year-ranked"),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Text("${position + 1}", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Black, modifier = Modifier.width(28.dp))
        Cover(
            picture,
            52.dp,
            shape = if (round) CircleShape else coverShape(radius = 8.dp),
            placeholder = if (round) Res.drawable.artist else Res.drawable.music_note,
        )
        Column {
            Text(name, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(detail, style = MaterialTheme.typography.bodySmall)
        }
    }
}
