/*
 * YumaPlayer (2026) | Modified work by MuwMix
 * ArchiveTune (2026) | Original work by © Rukamori
 * GPL-3.0 License | Contributors: see git history
 */
// Ported from app/src/main/kotlin/moe/rukamori/archivetune/ui/screens/stats/ @ 525b6cf
package app.yumadesktop.ui.stats

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.TooltipArea
import androidx.compose.foundation.TooltipPlacement
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.yumadesktop.data.db.entities.Album
import app.yumadesktop.data.db.entities.Artist
import app.yumadesktop.library.toTrack
import app.yumadesktop.player.Track
import app.yumadesktop.resources.Res
import app.yumadesktop.resources.albums
import app.yumadesktop.resources.artist
import app.yumadesktop.resources.continuous
import app.yumadesktop.resources.day_fri
import app.yumadesktop.resources.day_mon
import app.yumadesktop.resources.day_sat
import app.yumadesktop.resources.day_sun
import app.yumadesktop.resources.day_thu
import app.yumadesktop.resources.day_tue
import app.yumadesktop.resources.day_wed
import app.yumadesktop.resources.desktop_no_stats
import app.yumadesktop.resources.desktop_show_all
import app.yumadesktop.resources.desktop_show_less
import app.yumadesktop.resources.filter_all
import app.yumadesktop.resources.months
import app.yumadesktop.resources.music_note
import app.yumadesktop.resources.n_month
import app.yumadesktop.resources.n_time
import app.yumadesktop.resources.n_week
import app.yumadesktop.resources.n_year
import app.yumadesktop.resources.stats
import app.yumadesktop.resources.stats_axis_12am
import app.yumadesktop.resources.stats_axis_12pm
import app.yumadesktop.resources.stats_axis_6am
import app.yumadesktop.resources.stats_axis_6pm
import app.yumadesktop.resources.stats_favourite_artist
import app.yumadesktop.resources.stats_favourite_song
import app.yumadesktop.resources.stats_listening_by_day
import app.yumadesktop.resources.stats_listening_by_hour
import app.yumadesktop.resources.stats_peak_hour
import app.yumadesktop.resources.stats_total_plays
import app.yumadesktop.resources.stats_total_time_listened
import app.yumadesktop.resources.stats_unique_artists
import app.yumadesktop.resources.stats_unique_songs
import app.yumadesktop.resources.top_artists
import app.yumadesktop.resources.top_songs
import app.yumadesktop.resources.weeks
import app.yumadesktop.resources.year_in_music
import app.yumadesktop.resources.years
import app.yumadesktop.stats.PlayedSong
import app.yumadesktop.stats.StatOption
import app.yumadesktop.stats.StatPeriod
import app.yumadesktop.stats.Stats
import app.yumadesktop.stats.StatsController
import app.yumadesktop.stats.listenedTime
import app.yumadesktop.stats.stepsBackTo
import app.yumadesktop.stats.timeSpan
import app.yumadesktop.ui.items.LocalOnline
import app.yumadesktop.ui.library.EmptyList
import app.yumadesktop.ui.library.LocalLibrary
import app.yumadesktop.ui.library.TrackRow
import app.yumadesktop.ui.shell.Screen
import app.yumadesktop.ui.yds.Cover
import app.yumadesktop.ui.yds.coverShape
import org.jetbrains.compose.resources.pluralStringResource
import org.jetbrains.compose.resources.stringResource
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter

private val ContentWidth = 920.dp

/** How many of a top list show before "Show all". */
private const val SHORT_LIST = 5

/** The most a top list ever shows. */
private const val LONG_LIST = 50

@Composable
fun StatsScreen(
    nowPlayingId: String?,
    onPlay: ((List<Track>, Int) -> Unit)?,
    onOpen: (Screen) -> Unit,
) {
    val library = LocalLibrary.current ?: return
    val controller = remember(library) { StatsController(library.database) }
    var option by rememberSaveable { mutableStateOf(StatOption.CONTINUOUS) }
    var index by rememberSaveable { mutableStateOf(0) }
    val first by remember(controller) { controller.firstPlay }.collectAsState(null)
    val span = remember(option, index) { timeSpan(option, index) }
    val stats by remember(controller, span) { controller.stats(span) }.collectAsState(null)
    // Read here rather than inside the list, so a new answer redraws the page at once.
    val now = stats
    val online = LocalOnline.current
    val shownArtists = now?.artists?.take(SHORT_LIST).orEmpty()
    LaunchedEffect(online, shownArtists.map { it.id }) {
        if (online != null) controller.fillPictures(shownArtists, online.api)
    }
    var allSongs by rememberSaveable { mutableStateOf(false) }
    var allArtists by rememberSaveable { mutableStateOf(false) }
    var allAlbums by rememberSaveable { mutableStateOf(false) }

    LazyColumn(
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 32.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = Modifier.fillMaxSize().testTag("stats-list"),
    ) {
        item(key = "period") {
            Wide {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    ChipRow(Modifier.weight(1f)) {
                        for (choice in StatOption.entries) {
                            item(key = choice.name) {
                                Choice(optionName(choice), option == choice, "stats-option-${choice.name.lowercase()}") {
                                    option = choice
                                    index = 0
                                }
                            }
                        }
                    }
                    TextButton(
                        onClick = { onOpen(Screen.YearInMusic) },
                        modifier = Modifier.pointerHoverIcon(PointerIcon.Hand).testTag("stats-year-in-music"),
                    ) {
                        Text(stringResource(Res.string.year_in_music))
                    }
                }
            }
        }
        item(key = "span") {
            Wide {
                val count = if (option == StatOption.CONTINUOUS) StatPeriod.entries.size else first?.let { stepsBackTo(option, it) } ?: 1
                ChipRow(Modifier.fillMaxWidth()) {
                    items(count) { choice ->
                        Choice(spanName(option, choice), index == choice, "stats-span-$choice") { index = choice }
                    }
                }
            }
        }
        if (now == null) return@LazyColumn
        if (now.empty) {
            item(key = "empty") {
                Box(Modifier.height(360.dp)) { EmptyList(Res.drawable.music_note, stringResource(Res.string.desktop_no_stats)) }
            }
            return@LazyColumn
        }
        item(key = "summary") { Wide { Summary(now) } }
        item(key = "highlights") { Wide { Highlights(now, onPlay, onOpen) } }
        item(key = "charts") { Wide { Charts(now) } }

        heading("songs-title") { stringResource(Res.string.top_songs) }
        val songs = now.songs.take(if (allSongs) LONG_LIST else SHORT_LIST)
        val tracks = now.songs.take(LONG_LIST).map { it.song.toTrack() }
        items(songs.size, key = { "song-${songs[it].song.id}" }) { position ->
            Wide { SongLine(position, songs[position], tracks, nowPlayingId, onPlay) }
        }
        showAll("songs-all", now.songs.size, allSongs) { allSongs = !allSongs }

        if (now.artists.isNotEmpty()) {
            heading("artists-title") { stringResource(Res.string.top_artists) }
            val artists = now.artists.take(if (allArtists) LONG_LIST else SHORT_LIST)
            val most = (now.artists.first().timeListened ?: 0).coerceAtLeast(1)
            items(artists.size, key = { "artist-${artists[it].id}" }) { position ->
                Wide { ArtistLine(position, artists[position], most, onOpen) }
            }
            showAll("artists-all", now.artists.size, allArtists) { allArtists = !allArtists }
        }

        if (now.albums.isNotEmpty()) {
            heading("albums-title") { stringResource(Res.string.albums) }
            val albums = now.albums.take(if (allAlbums) LONG_LIST else SHORT_LIST)
            items(albums.size, key = { "album-${albums[it].id}" }) { position ->
                Wide { AlbumLine(position, albums[position], onOpen) }
            }
            showAll("albums-all", now.albums.size, allAlbums) { allAlbums = !allAlbums }
        }
    }
}

/** The page's column: as wide as the window up to [ContentWidth]. */
@Composable
private fun Wide(content: @Composable () -> Unit) {
    Box(Modifier.widthIn(max = ContentWidth).fillMaxWidth()) { content() }
}

private fun LazyListScope.heading(
    key: String,
    text: @Composable () -> String,
) {
    item(key = key) {
        Wide {
            Text(
                text(),
                style = MaterialTheme.typography.titleLarge,
                modifier = Modifier.padding(top = 16.dp, start = 8.dp).testTag(key),
            )
        }
    }
}

private fun LazyListScope.showAll(
    key: String,
    size: Int,
    all: Boolean,
    toggle: () -> Unit,
) {
    if (size <= SHORT_LIST) return
    item(key = key) {
        Wide {
            TextButton(onClick = toggle, modifier = Modifier.pointerHoverIcon(PointerIcon.Hand).testTag(key)) {
                Text(stringResource(if (all) Res.string.desktop_show_less else Res.string.desktop_show_all))
            }
        }
    }
}

@Composable
private fun ChipRow(
    modifier: Modifier,
    content: LazyListScope.() -> Unit,
) {
    LazyRow(modifier, horizontalArrangement = Arrangement.spacedBy(8.dp), content = content)
}

@Composable
private fun Choice(
    label: String,
    selected: Boolean,
    testTag: String,
    onClick: () -> Unit,
) {
    FilterChip(
        selected = selected,
        onClick = onClick,
        label = { Text(label) },
        modifier = Modifier.pointerHoverIcon(PointerIcon.Hand).testTag(testTag),
    )
}

@Composable
private fun optionName(option: StatOption): String =
    stringResource(
        when (option) {
            StatOption.CONTINUOUS -> Res.string.continuous
            StatOption.WEEKS -> Res.string.weeks
            StatOption.MONTHS -> Res.string.months
            StatOption.YEARS -> Res.string.years
        },
    )

@Composable
private fun spanName(
    option: StatOption,
    index: Int,
): String {
    if (option == StatOption.CONTINUOUS) {
        return when (StatPeriod.entries[index]) {
            StatPeriod.WEEK_1 -> pluralStringResource(Res.plurals.n_week, 1, 1)
            StatPeriod.MONTH_1 -> pluralStringResource(Res.plurals.n_month, 1, 1)
            StatPeriod.MONTH_3 -> pluralStringResource(Res.plurals.n_month, 3, 3)
            StatPeriod.MONTH_6 -> pluralStringResource(Res.plurals.n_month, 6, 6)
            StatPeriod.YEAR_1 -> pluralStringResource(Res.plurals.n_year, 1, 1)
            StatPeriod.ALL -> stringResource(Res.string.filter_all)
        }
    }
    return remember(option, index) { datesName(option, index, LocalDateTime.now()) }
}

/** "24 Nov – 30 Nov", "Nov 2025" or "2025". */
fun datesName(
    option: StatOption,
    index: Int,
    now: LocalDateTime,
): String {
    val span = timeSpan(option, index, now)
    val from = LocalDateTime.ofEpochSecond(span.from / 1000, 0, java.time.ZoneOffset.UTC)
    val last = LocalDateTime.ofEpochSecond(span.to / 1000 - 1, 0, java.time.ZoneOffset.UTC)
    val year = if (from.year != now.year) " ${from.year}" else ""
    return when (option) {
        StatOption.WEEKS -> {
            val day = DateTimeFormatter.ofPattern("d MMM")
            "${day.format(from)} – ${day.format(last)}$year"
        }
        StatOption.MONTHS -> DateTimeFormatter.ofPattern("MMM").format(from) + year
        else -> "${from.year}"
    }
}

@Composable
private fun Card(
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        modifier = modifier,
    ) {
        Box(Modifier.padding(16.dp)) { content() }
    }
}

@Composable
private fun Figure(
    label: String,
    value: String,
    testTag: String,
    modifier: Modifier = Modifier,
    large: Boolean = false,
) {
    Card(modifier) {
        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                value,
                style = if (large) MaterialTheme.typography.displaySmall else MaterialTheme.typography.headlineSmall,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.testTag(testTag),
            )
            Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun Summary(stats: Stats) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Figure(
            stringResource(Res.string.stats_total_time_listened),
            listenedTime(stats.time),
            "stats-time",
            Modifier.fillMaxWidth(),
            large = true,
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            val each = Modifier.weight(1f)
            Figure(stringResource(Res.string.stats_total_plays), "${stats.plays}", "stats-plays", each)
            Figure(stringResource(Res.string.stats_unique_songs), "${stats.songs.size}", "stats-songs", each)
            Figure(stringResource(Res.string.stats_unique_artists), "${stats.artists.size}", "stats-artists", each)
        }
    }
}

@Composable
private fun Highlights(
    stats: Stats,
    onPlay: ((List<Track>, Int) -> Unit)?,
    onOpen: (Screen) -> Unit,
) {
    val artist = stats.artists.firstOrNull()
    val song = stats.songs.firstOrNull()
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        if (artist != null) {
            Highlight(
                stringResource(Res.string.stats_favourite_artist),
                artist.title,
                // The query's "songCount" counts plays, so they are called times here.
                pluralStringResource(Res.plurals.n_time, artist.songCount, artist.songCount) + " • " +
                    listenedTime(artist.timeListened?.toLong() ?: 0),
                artist.thumbnailUrl,
                round = true,
                testTag = "stats-favourite-artist",
                modifier = Modifier.weight(1f),
            ) { onOpen(artistScreen(artist)) }
        }
        if (song != null) {
            Highlight(
                stringResource(Res.string.stats_favourite_song),
                song.song.title,
                pluralStringResource(Res.plurals.n_time, song.plays, song.plays) + " • " + listenedTime(song.time),
                song.song.thumbnailUrl,
                round = false,
                testTag = "stats-favourite-song",
                modifier = Modifier.weight(1f),
            ) { onPlay?.invoke(listOf(song.song.toTrack()), 0) }
        }
    }
}

@Composable
private fun Highlight(
    label: String,
    name: String,
    detail: String,
    picture: String?,
    round: Boolean,
    testTag: String,
    modifier: Modifier,
    onClick: () -> Unit,
) {
    Card(modifier.clip(RoundedCornerShape(16.dp)).clickable(onClick = onClick).pointerHoverIcon(PointerIcon.Hand).testTag(testTag)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            Cover(
                picture,
                72.dp,
                shape = if (round) CircleShape else coverShape(radius = 10.dp),
                placeholder = if (round) Res.drawable.artist else Res.drawable.music_note,
            )
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text(name, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(
                    detail,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

/** Whether hours are written on a 24-hour clock, as Windows is set. */
val LocalClock24 = staticCompositionLocalOf { false }

@Composable
private fun Charts(stats: Stats) {
    val days =
        listOf(
            Res.string.day_sun, Res.string.day_mon, Res.string.day_tue, Res.string.day_wed,
            Res.string.day_thu, Res.string.day_fri, Res.string.day_sat,
        ).map { stringResource(it) }
    val clock24 = LocalClock24.current
    val axis =
        if (clock24) {
            listOf(0, 6, 12, 18).associateWith { hourName(it, true) }
        } else {
            mapOf(
                0 to stringResource(Res.string.stats_axis_12am),
                6 to stringResource(Res.string.stats_axis_6am),
                12 to stringResource(Res.string.stats_axis_12pm),
                18 to stringResource(Res.string.stats_axis_6pm),
            )
        }
    val peak = stats.byHour.indices.maxByOrNull { stats.byHour[it] }?.takeIf { stats.byHour[it] > 0 }
    val hourChart: @Composable (Modifier) -> Unit = { modifier ->
        ChartCard(
            stringResource(Res.string.stats_listening_by_hour),
            peak?.let { stringResource(Res.string.stats_peak_hour, hourName(it, clock24)) },
            modifier,
        ) {
            Bars(stats.byHour, List(24) { hourName(it, clock24) }, "hour-bar")
            Row(Modifier.fillMaxWidth()) {
                for (hour in 0 until 24 step 6) {
                    AxisLabel(axis.getValue(hour), Modifier.weight(1f), TextAlign.Start)
                }
            }
        }
    }
    val dayChart: @Composable (Modifier) -> Unit = { modifier ->
        ChartCard(stringResource(Res.string.stats_listening_by_day), null, modifier) {
            Bars(stats.byDay, days, "day-bar")
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(BarGap)) {
                for (day in days) AxisLabel(day, Modifier.weight(1f), TextAlign.Center)
            }
        }
    }
    BoxWithConstraints {
        if (maxWidth >= 640.dp) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                hourChart(Modifier.weight(3f))
                dayChart(Modifier.weight(2f))
            }
        } else {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                hourChart(Modifier.fillMaxWidth())
                dayChart(Modifier.fillMaxWidth())
            }
        }
    }
}

fun hourName(
    hour: Int,
    clock24: Boolean = false,
): String {
    if (clock24) return "${hour.toString().padStart(2, '0')}:00"
    val twelve = if (hour % 12 == 0) 12 else hour % 12
    return "$twelve ${if (hour < 12) "AM" else "PM"}"
}

@Composable
private fun ChartCard(
    title: String,
    detail: String?,
    modifier: Modifier,
    content: @Composable () -> Unit,
) {
    Card(modifier) {
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(title, style = MaterialTheme.typography.titleMedium)
            // Kept even when empty, so that charts side by side are as tall as each other.
            Text(detail.orEmpty(), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            content()
        }
    }
}

@Composable
private fun AxisLabel(
    text: String,
    modifier: Modifier,
    align: TextAlign,
) {
    Text(
        text,
        style = MaterialTheme.typography.labelSmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        textAlign = align,
        maxLines = 1,
        modifier = modifier,
    )
}

private val BarGap = 2.dp
private val ChartHeight = 120.dp

/** One bar per value, from a shared baseline; pointing at one says what it stands for. */
@Composable
private fun Bars(
    values: List<Long>,
    names: List<String>,
    testTag: String,
) {
    val most = values.maxOrNull()?.coerceAtLeast(1) ?: 1
    Row(
        Modifier.fillMaxWidth().height(ChartHeight),
        horizontalArrangement = Arrangement.spacedBy(BarGap),
        verticalAlignment = Alignment.Bottom,
    ) {
        values.forEachIndexed { index, value ->
            // A little shows even when it is tiny next to the largest.
            val height = if (value <= 0) 0.dp else maxOf(2.dp, ChartHeight * (value.toFloat() / most))
            Bar(height, "${names[index]}: ${listenedTime(value)}", "$testTag-$index", Modifier.weight(1f))
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun Bar(
    height: Dp,
    says: String,
    testTag: String,
    modifier: Modifier,
) {
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    val colors = MaterialTheme.colorScheme
    TooltipArea(
        tooltip = {
            Surface(shape = MaterialTheme.shapes.extraSmall, color = colors.inverseSurface, shadowElevation = 4.dp) {
                Text(
                    says,
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.inverseOnSurface,
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                )
            }
        },
        delayMillis = 0,
        tooltipPlacement = TooltipPlacement.CursorPoint(),
        modifier = modifier,
    ) {
        // The whole column answers the pointer, not only the bar.
        Box(
            Modifier
                .fillMaxWidth()
                .fillMaxHeight()
                .hoverable(interaction)
                .semantics { contentDescription = says }
                .testTag(testTag),
            contentAlignment = Alignment.BottomCenter,
        ) {
            Box(
                Modifier
                    .widthIn(max = 28.dp)
                    .fillMaxWidth()
                    .height(height)
                    .clip(RoundedCornerShape(topStart = 4.dp, topEnd = 4.dp))
                    .background(if (hovered) colors.primary else colors.primary.copy(alpha = 0.75f)),
            )
        }
    }
}

@Composable
private fun Rank(position: Int) {
    Text(
        "${position + 1}",
        style = MaterialTheme.typography.titleMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        textAlign = TextAlign.End,
        modifier = Modifier.width(28.dp),
    )
    Spacer(Modifier.width(8.dp))
}

@Composable
private fun SongLine(
    position: Int,
    played: PlayedSong,
    tracks: List<Track>,
    nowPlayingId: String?,
    onPlay: ((List<Track>, Int) -> Unit)?,
) {
    val track = tracks[position]
    TrackRow(
        track,
        playing = track.id == nowPlayingId,
        onClick = onPlay?.let { play -> { play(tracks, position) } },
        testTag = "stats-song",
        leading = { Rank(position) },
        trailing = {
            Text(
                pluralStringResource(Res.plurals.n_time, played.plays, played.plays) + " • " + listenedTime(played.time),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(end = 8.dp),
            )
        },
    )
}

private fun artistScreen(artist: Artist): Screen =
    if (artist.artist.isYouTubeArtist) Screen.Artist(artist.id, artist.title) else Screen.LibraryArtist(artist.id, artist.title)

/** An artist with a bar showing the time next to the most heard one's. */
@Composable
private fun ArtistLine(
    position: Int,
    artist: Artist,
    most: Int,
    onOpen: (Screen) -> Unit,
) {
    val time = artist.timeListened ?: 0
    Line(position, "stats-artist", { onOpen(artistScreen(artist)) }) {
        Cover(artist.thumbnailUrl, 48.dp, shape = CircleShape, placeholder = Res.drawable.artist)
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(artist.title, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Box(Modifier.fillMaxWidth().height(6.dp)) {
                Box(
                    Modifier
                        .fillMaxWidth((time.toFloat() / most).coerceIn(0f, 1f))
                        .fillMaxHeight()
                        .clip(RoundedCornerShape(topEnd = 4.dp, bottomEnd = 4.dp))
                        .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.75f)),
                )
            }
        }
        Detail(pluralStringResource(Res.plurals.n_time, artist.songCount, artist.songCount) + " • " + listenedTime(time.toLong()))
    }
}

@Composable
private fun AlbumLine(
    position: Int,
    album: Album,
    onOpen: (Screen) -> Unit,
) {
    val screen =
        if (album.id.startsWith("MPRE")) Screen.Album(album.id, album.title) else Screen.LibraryAlbum(album.id, album.title)
    val plays = album.songCountListened ?: 0
    Line(position, "stats-album", { onOpen(screen) }) {
        Cover(album.thumbnailUrl, 48.dp, shape = coverShape(radius = 8.dp))
        Column(Modifier.weight(1f)) {
            Text(album.title, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Detail(album.artists.joinToString { it.name })
        }
        Detail(pluralStringResource(Res.plurals.n_time, plays, plays) + " • " + listenedTime(album.timeListened ?: 0))
    }
}

@Composable
private fun Detail(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
    )
}

@Composable
private fun Line(
    position: Int,
    testTag: String,
    onClick: () -> Unit,
    content: @Composable androidx.compose.foundation.layout.RowScope.() -> Unit,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .clickable(onClick = onClick)
            .pointerHoverIcon(PointerIcon.Hand)
            .padding(horizontal = 8.dp, vertical = 6.dp)
            .testTag(testTag),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) { Rank(position) }
        content()
    }
}
