/*
 * Yuma Desktop: unofficial desktop port of YumaPlayer.
 * GPL-3.0 License | Contributors: see git history
 */
// The messages of the library, history, stats and downloads (step R1.6). The other half is
// desktop/rust/crates/yd-bridge/src/library.rs.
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
import app.yumadesktop.stats.StatOption
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/** A watch of [app.yumadesktop.brain.topics.LibraryTopics]. */
sealed interface LibraryWatch : Watch

/** A command of [app.yumadesktop.brain.topics.LibraryTopics]. */
sealed interface LibraryCommand : Command

// Watches. The sort names are those of the Kotlin enums, such as "CREATE_DATE".

@Serializable
@SerialName("library_songs")
data class WatchLibrarySongs(override val sub: Int, val filter: SongFilter, val sort: SongSortType, val descending: Boolean) : LibraryWatch

@Serializable
@SerialName("library_albums")
data class WatchLibraryAlbums(override val sub: Int, val filter: CollectionFilter, val sort: AlbumSortType, val descending: Boolean) : LibraryWatch

@Serializable
@SerialName("library_artists")
data class WatchLibraryArtists(override val sub: Int, val filter: CollectionFilter, val sort: ArtistSortType, val descending: Boolean) : LibraryWatch

/** The playlists tab. With [tags], only playlists carrying one of them. */
@Serializable
@SerialName("library_playlists")
data class WatchLibraryPlaylists(override val sub: Int, val sort: PlaylistSortType, val descending: Boolean, val tags: List<String>) : LibraryWatch

/** Liked, top, downloaded or disliked. [period] counts only for "top", the sort only for "downloaded". */
@Serializable
@SerialName("auto_playlist")
data class WatchAutoPlaylist(
    override val sub: Int,
    val kind: AutoPlaylistKind,
    val period: TopPeriod,
    val sort: SongSortType,
    val descending: Boolean,
) : LibraryWatch

@Serializable
@SerialName("library_album")
data class WatchLibraryAlbum(override val sub: Int, val id: String) : LibraryWatch

@Serializable
@SerialName("library_artist")
data class WatchLibraryArtist(override val sub: Int, val id: String) : LibraryWatch

@Serializable
@SerialName("playlist")
data class WatchPlaylist(override val sub: Int, val id: String) : LibraryWatch

/** The playlists a song can be added to. */
@Serializable
@SerialName("editable_playlists")
data class WatchEditablePlaylists(override val sub: Int) : LibraryWatch

@Serializable
@SerialName("tags")
data class WatchTags(override val sub: Int) : LibraryWatch

@Serializable
@SerialName("speed_dial")
data class WatchSpeedDial(override val sub: Int) : LibraryWatch

@Serializable
@SerialName("blocked_artists")
data class WatchBlockedArtists(override val sub: Int) : LibraryWatch

/** Liked, disliked, downloaded and waiting songs: first all of them, then only what changed. */
@Serializable
@SerialName("song_marks")
data class WatchSongMarks(override val sub: Int) : LibraryWatch

@Serializable
@SerialName("downloads")
data class WatchDownloads(override val sub: Int) : LibraryWatch

@Serializable
@SerialName("history")
data class WatchHistory(override val sub: Int) : LibraryWatch

/** As the Stats page's chips: [index] counts back from now. Year in Music is YEARS. */
@Serializable
@SerialName("stats")
data class WatchStats(override val sub: Int, val option: StatOption, val index: Int) : LibraryWatch

// Commands.

@Serializable
@SerialName("like")
data class Like(val song: Track) : LibraryCommand

@Serializable
@SerialName("dislike")
data class Dislike(val song: Track) : LibraryCommand

@Serializable
@SerialName("save_album")
data class SaveAlbum(val id: String) : LibraryCommand

@Serializable
@SerialName("save_artist")
data class SaveArtist(val id: String) : LibraryCommand

@Serializable
@SerialName("block_artist")
data class BlockArtist(val id: String, val name: String, val blocked: Boolean) : LibraryCommand

@Serializable
@SerialName("playlist_create")
data class PlaylistCreate(val name: String, val songs: List<Track>) : LibraryCommand

@Serializable
@SerialName("playlist_rename")
data class PlaylistRename(val id: String, val name: String) : LibraryCommand

@Serializable
@SerialName("playlist_delete")
data class PlaylistDelete(val id: String) : LibraryCommand

/** Takes a saved online playlist out of the library. */
@Serializable
@SerialName("playlist_unsave")
data class PlaylistUnsave(val id: String) : LibraryCommand

@Serializable
@SerialName("playlist_add")
data class PlaylistAdd(val id: String, val songs: List<Track>) : LibraryCommand

/** [key] is the entry's, as the "playlist" topic gives it. */
@Serializable
@SerialName("playlist_remove")
data class PlaylistRemove(val id: String, val key: Int) : LibraryCommand

/** Puts the entry [from] in front of the entry [before]; null: at the end. */
@Serializable
@SerialName("playlist_move")
data class PlaylistMove(val id: String, val from: Int, val before: Int?) : LibraryCommand

/** A new tag, put on [playlist] if one is named. [id] null: new; else that tag is changed. */
@Serializable
@SerialName("tag_save")
data class TagSave(val id: String?, val name: String, val color: String, val playlist: String?) : LibraryCommand

@Serializable
@SerialName("tag_delete")
data class TagDelete(val id: String) : LibraryCommand

@Serializable
@SerialName("tag_set")
data class TagSet(val playlist: String, val tag: String, val tagged: Boolean) : LibraryCommand

/** Pins or unpins. [kind] is "song", "album", "artist" or "playlist"; a new song pin needs [song]. */
@Serializable
@SerialName("pin")
data class Pin(val kind: String, val id: String, val song: Track?) : LibraryCommand

@Serializable
@SerialName("download")
data class Download(val songs: List<Track>) : LibraryCommand

@Serializable
@SerialName("download_pause")
data class DownloadPause(val ids: List<String>) : LibraryCommand

@Serializable
@SerialName("download_resume")
data class DownloadResume(val ids: List<String>) : LibraryCommand

@Serializable
@SerialName("download_remove")
data class DownloadRemove(val ids: List<String>) : LibraryCommand

@Serializable
@SerialName("download_pause_all")
data object DownloadPauseAll : LibraryCommand

@Serializable
@SerialName("download_resume_all")
data object DownloadResumeAll : LibraryCommand

@Serializable
@SerialName("download_remove_all")
data object DownloadRemoveAll : LibraryCommand

@Serializable
@SerialName("history_remove")
data class HistoryRemove(val event: Long) : LibraryCommand

@Serializable
@SerialName("history_clear")
data object HistoryClear : LibraryCommand

// Values.

/** Songs in the order to show (and to play). [title] is null where the window knows it already. */
@Serializable
data class SongsValue(val title: String?, val songs: List<Track>)

@Serializable
data class CardsValue(val cards: List<Card>)

@Serializable
data class PlaylistEntry(val key: Int, val song: Track)

@Serializable
data class PlaylistValue(
    /** False once the playlist is gone. */
    val found: Boolean,
    val name: String,
    /** Songs may be added, moved and removed. */
    val editable: Boolean,
    /** The playlist on YouTube it is a copy of. */
    val browseId: String?,
    val picture: String?,
    val entries: List<PlaylistEntry>,
)

@Serializable
data class TagValue(val id: String, val name: String, val color: String)

@Serializable
data class TagsValue(
    val tags: List<TagValue>,
    /** Playlist id to the ids of its tags. */
    val of: Map<String, List<String>>,
)

@Serializable
enum class MarkState {
    @SerialName("waiting")
    WAITING,

    @SerialName("running")
    RUNNING,

    @SerialName("paused")
    PAUSED,

    @SerialName("failed")
    FAILED,
}

@Serializable
data class WaitingMark(val id: String, val mark: MarkState, val percent: Int?)

@Serializable
data class SongMarksValue(
    /** True in the first value: forget what was known. */
    val reset: Boolean,
    val liked: List<String>,
    val unliked: List<String>,
    val disliked: List<String>,
    val undisliked: List<String>,
    val downloaded: List<String>,
    val undownloaded: List<String>,
    /** New or changed marks of songs in the download queue. */
    val waiting: List<WaitingMark>,
    /** Songs that left the queue. */
    val settled: List<String>,
)

@Serializable
data class DownloadRow(
    val song: Track,
    val mark: MarkState,
    val percent: Int?,
    /** The name of a DownloadProblem, or null. */
    val problem: String?,
)

@Serializable
data class DownloadsValue(
    val rows: List<DownloadRow>,
    /** The name of a QueueStop, or null while the queue runs. */
    val stopped: String?,
)

@Serializable
data class PlayRow(
    val event: Long,
    /** The local day, "2026-12-25". */
    val day: String,
    /** Localized short time of day in the app's language, e.g. "2:30 PM" or "14:30". */
    val time: String,
    val song: Track,
)

@Serializable
data class HistoryValue(val plays: List<PlayRow>)

/** A row of a ranking: [plays] times, [time] written out ("1h 2m 3s"). */
@Serializable
data class RankedSong(val song: Track, val plays: Int, val time: String)

@Serializable
data class RankedCard(val card: Card, val plays: Int, val time: String)

@Serializable
data class StatsValue(
    /** How many chips there are for this option. */
    val steps: Int,
    /** The years that can be chosen, newest first. */
    val years: List<Int>,
    val plays: Int,
    val time: String,
    val songs: List<RankedSong>,
    val artists: List<RankedCard>,
    val albums: List<RankedCard>,
    /** 24 and 7 numbers of milliseconds, with each written out in [byHourText] and [byDayText]. */
    val byHour: List<Long>,
    val byDay: List<Long>,
    val byHourText: List<String>,
    val byDayText: List<String>,
)

/** A playlist with up to four pictures, for the covers made of its songs' covers. */
@Serializable
data class PlaylistCard(val card: Card, val pictures: List<String>, val browseId: String?)

@Serializable
data class PlaylistsValue(val cards: List<PlaylistCard>)

@Serializable
data class PinCard(val kind: String, val card: Card)

@Serializable
data class PinsValue(val cards: List<PinCard>)
