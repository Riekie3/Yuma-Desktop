/*
 * Yuma Desktop: unofficial desktop port of YumaPlayer.
 * GPL-3.0 License | Contributors: see git history
 */
package app.yumadesktop.brain

import app.yumadesktop.data.constants.AlbumSortType
import app.yumadesktop.data.constants.ArtistSortType
import app.yumadesktop.data.constants.PlaylistSortType
import app.yumadesktop.data.constants.SongSortType
import app.yumadesktop.library.AutoPlaylistKind
import app.yumadesktop.library.CollectionFilter
import app.yumadesktop.library.SongFilter
import app.yumadesktop.library.TopPeriod
import app.yumadesktop.player.Track
import app.yumadesktop.player.TrackArtist
import app.yumadesktop.stats.StatOption
import kotlinx.serialization.KSerializer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Test
import java.io.File

/**
 * The made-up messages of the library, the services and the pictures. Requests go to
 * desktop/rust/fixtures/wire4/ and topic values to desktop/rust/fixtures/<topic>.json, which the
 * pretend brain of the window answers with. `tests/wire_parts.rs` reads them all.
 */
class PartFixturesTest {
    private val pretty =
        Json {
            encodeDefaults = true
            prettyPrint = true
        }

    private fun write(
        file: File,
        text: String,
    ) {
        file.parentFile.mkdirs()
        if (!file.isFile || file.readText().replace("\r\n", "\n") != text) file.writeText(text)
    }

    @Test
    fun writeThem() {
        val fixtures = File(System.getProperty("yuma.wireFixtures")).parentFile
        val made = mutableSetOf<String>()

        fun <T> request(
            kind: String,
            serializer: KSerializer<T>,
            value: T,
        ) {
            val written = wireJson.encodeToJsonElement(serializer, value).jsonObject
            val name = "$kind.${written[kind]!!.jsonPrimitive.content}.json"
            check(made.add(name)) { "Two examples named $name" }
            write(File(fixtures, "wire4/$name"), pretty.encodeToString(serializer, value) + "\n")
        }
        PartExamples.commands.forEach { request("do", Command.serializer(), it) }
        PartExamples.watches.forEach { request("watch", Watch.serializer(), it) }
        File(fixtures, "wire4").listFiles()?.filter { it.name !in made }?.forEach { it.delete() }

        PartExamples.values.forEach { (topic, text) -> write(File(fixtures, "$topic.json"), text(pretty) + "\n") }
    }
}

/** One of each, with invented names. Also used by WireFixturesTest to leave these names to us. */
internal object PartExamples {
    private val song =
        Track(
            id = "seed0000001",
            title = "Amber River",
            artists = "Paper Lantern",
            thumbnailUrl = "https://example.invalid/cover.jpg",
            durationSeconds = 201,
            artistList = listOf(TrackArtist("UCseed1", "Paper Lantern")),
            albumId = "MPREseed1",
            albumName = "Quiet Harbour",
        )

    private fun card(
        kind: CardKind,
        page: CardPage,
        id: String,
        title: String,
    ) = Card(id, kind, title, listOf(LinePart.Word("desktop_song_count", listOf("12"))), null, false, false, false, Click.Open(page, id))

    private val album = card(CardKind.ALBUM, CardPage.LIBRARY_ALBUM, "MPREseed1", "Quiet Harbour")
    private val artist = card(CardKind.ARTIST, CardPage.LIBRARY_ARTIST, "UCseed1", "Paper Lantern")
    private val playlist = card(CardKind.PLAYLIST, CardPage.PLAYLIST, "LPseed1", "Glass Meadow Mix")

    val commands: List<Command> =
        listOf(
            Like(song), Dislike(song), SaveAlbum("MPREseed1"), SaveArtist("UCseed1"),
            BlockArtist("UCseed1", "Paper Lantern", true), PlaylistCreate("Glass Meadow Mix", listOf(song)),
            PlaylistRename("LPseed1", "Northern Orchard"), PlaylistDelete("LPseed1"), PlaylistUnsave("LPseed1"),
            PlaylistAdd("LPseed1", listOf(song)), PlaylistRemove("LPseed1", 4), PlaylistMove("LPseed1", 4, null),
            TagSave(null, "Evening", "#FF6B6B", "LPseed1"), TagDelete("TAGseed"), TagSet("LPseed1", "TAGseed", true),
            Pin("song", "seed0000001", song), Download(listOf(song)), DownloadPause(listOf("seed0000001")),
            DownloadResume(listOf("seed0000001")), DownloadRemove(listOf("seed0000001")), DownloadPauseAll,
            DownloadResumeAll, DownloadRemoveAll, HistoryRemove(12), HistoryClear,
        )

    val watches: List<Watch> =
        listOf(
            WatchLibrarySongs(1, SongFilter.LIKED, SongSortType.CREATE_DATE, true),
            WatchLibraryAlbums(2, CollectionFilter.LIBRARY, AlbumSortType.NAME, false),
            WatchLibraryArtists(3, CollectionFilter.LIKED, ArtistSortType.NAME, false),
            WatchLibraryPlaylists(4, PlaylistSortType.NAME, false, listOf("TAGseed")),
            WatchAutoPlaylist(5, AutoPlaylistKind.TOP, TopPeriod.MONTH, SongSortType.CREATE_DATE, true),
            WatchLibraryAlbum(6, "MPREseed1"), WatchLibraryArtist(7, "UCseed1"), WatchPlaylist(8, "LPseed1"),
            WatchEditablePlaylists(9), WatchTags(10), WatchSpeedDial(11), WatchBlockedArtists(12), WatchSongMarks(13),
            WatchDownloads(14), WatchHistory(15), WatchStats(16, StatOption.YEARS, 0),
        )

    private fun <T> value(
        topic: String,
        serializer: KSerializer<T>,
        value: T,
    ): Pair<String, (Json) -> String> = topic to { json: Json -> json.encodeToString(serializer, value) }

    private val songs = SongsValue("Quiet Harbour", listOf(song))

    val values: List<Pair<String, (Json) -> String>> =
        listOf(
            value("library_songs", SongsValue.serializer(), SongsValue(null, listOf(song))),
            value("library_albums", CardsValue.serializer(), CardsValue(listOf(album))),
            value("library_artists", CardsValue.serializer(), CardsValue(listOf(artist))),
            value("library_playlists", PlaylistsValue.serializer(), PlaylistsValue(listOf(PlaylistCard(playlist, emptyList())))),
            value("auto_playlist", SongsValue.serializer(), SongsValue(null, listOf(song))),
            value("library_album", SongsValue.serializer(), songs),
            value("library_artist", SongsValue.serializer(), SongsValue("Paper Lantern", listOf(song))),
            value(
                "playlist",
                PlaylistValue.serializer(),
                PlaylistValue(true, "Glass Meadow Mix", true, null, null, listOf(PlaylistEntry(4, song))),
            ),
            value("editable_playlists", CardsValue.serializer(), CardsValue(listOf(playlist))),
            value(
                "tags",
                TagsValue.serializer(),
                TagsValue(listOf(TagValue("TAGseed", "Evening", "#FF6B6B")), mapOf("LPseed1" to listOf("TAGseed"))),
            ),
            value("speed_dial", PinsValue.serializer(), PinsValue(listOf(PinCard("album", album)))),
            value("blocked_artists", CardsValue.serializer(), CardsValue(listOf(artist))),
            value(
                "song_marks",
                SongMarksValue.serializer(),
                SongMarksValue(
                    true, listOf("seed0000001"), emptyList(), emptyList(), emptyList(), emptyList(), emptyList(),
                    listOf(WaitingMark("seed0000002", MarkState.RUNNING, 40)), emptyList(),
                ),
            ),
            value(
                "downloads",
                DownloadsValue.serializer(),
                DownloadsValue(listOf(DownloadRow(song, MarkState.FAILED, null, "SERVER")), "BY_USER"),
            ),
            value("history", HistoryValue.serializer(), HistoryValue(listOf(PlayRow(12, "2026-12-25", song)))),
            value(
                "stats",
                StatsValue.serializer(),
                StatsValue(
                    steps = 2,
                    years = listOf(2026, 2025),
                    plays = 3,
                    time = "9:00",
                    songs = listOf(RankedSong(song, 3, "9:00")),
                    artists = listOf(RankedCard(artist, 3, "9:00")),
                    albums = listOf(RankedCard(album, 3, "9:00")),
                    byHour = List(24) { if (it == 20) 540_000L else 0L },
                    byDay = List(7) { if (it == 4) 540_000L else 0L },
                    byHourText = List(24) { if (it == 20) "9:00" else "0:00" },
                    byDayText = List(7) { if (it == 4) "9:00" else "0:00" },
                ),
            ),
        )
}
