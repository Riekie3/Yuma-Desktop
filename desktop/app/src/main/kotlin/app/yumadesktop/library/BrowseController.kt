/*
 * Yuma Desktop: unofficial desktop port of YumaPlayer.
 * GPL-3.0 License | Contributors: see git history
 */
package app.yumadesktop.library

import app.yumadesktop.data.constants.AlbumSortType
import app.yumadesktop.data.constants.ArtistSongSortType
import app.yumadesktop.data.constants.ArtistSortType
import app.yumadesktop.data.constants.SongSortType
import app.yumadesktop.data.db.MusicDatabase
import app.yumadesktop.data.db.entities.Artist
import app.yumadesktop.data.db.entities.LibraryAlbum
import app.yumadesktop.data.db.entities.Song
import app.yumadesktop.data.extensions.reversed
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import java.text.Collator
import java.time.LocalDateTime
import java.time.ZoneOffset
import java.util.Locale

/** Which songs the library's Songs tab shows. The names are Android's. */
enum class SongFilter { LIKED, LIBRARY }

/** Which albums or artists a tab shows: all the library's songs come from, or only the saved ones. */
enum class CollectionFilter { LIBRARY, LIKED }

/** The lists the app makes itself. */
enum class AutoPlaylistKind { LIKED, TOP, DOWNLOADED, DISLIKED }

/** The time "My top" looks back over, as on Android (`MyTopFilter`). */
enum class TopPeriod {
    ALL_TIME,
    DAY,
    WEEK,
    MONTH,
    YEAR,
    ;

    /** The oldest play that counts, in the database's way of writing times. */
    fun since(now: LocalDateTime = LocalDateTime.now()): Long {
        val from =
            when (this) {
                ALL_TIME -> return 0
                DAY -> now.minusDays(1)
                WEEK -> now.minusWeeks(1)
                MONTH -> now.minusMonths(1)
                YEAR -> now.minusYears(1)
            }
        return from.toInstant(ZoneOffset.UTC).toEpochMilli()
    }
}

/** How many songs "My top" lists (Android's default). */
private const val TOP_SONGS = 50

/** The library's lists, sorted as asked. Blocked artists and hidden songs are left out. */
class BrowseController(
    private val database: MusicDatabase,
    private val filters: Flow<ContentFilter>,
) {
    fun songs(
        filter: SongFilter,
        sortType: SongSortType,
        descending: Boolean,
    ): Flow<List<Song>> =
        flow {
            emitAll(
                when (filter) {
                    SongFilter.LIKED -> database.likedSongs(sortType, descending)
                    SongFilter.LIBRARY -> database.songs(sortType, descending)
                },
            )
        }.allowed()

    /**
     * The albums of the library's songs, and the saved albums. Android lists an album once its
     * page was saved; the desktop has no album pages yet, so it also goes by what the songs say.
     */
    fun albums(
        sortType: AlbumSortType,
        descending: Boolean,
        filter: CollectionFilter = CollectionFilter.LIBRARY,
    ): Flow<List<LibraryAlbum>> {
        if (filter == CollectionFilter.LIKED) return savedAlbums(sortType, descending)
        return database.albumsOfLibrarySongs().map { albums ->
            val byName = Collator.getInstance(Locale.getDefault()).apply { strength = Collator.PRIMARY }
            val sorted =
                when (sortType) {
                    AlbumSortType.NAME -> albums.sortedWith(compareBy(byName) { it.title })
                    AlbumSortType.SONG_COUNT -> albums.sortedBy { it.songCount }
                    AlbumSortType.PLAY_TIME -> albums.sortedBy { it.playTime }
                    // The other kinds need the album pages.
                    else -> albums.sortedBy { it.addedAt }
                }
            sorted.reversed(descending)
        }
    }

    /** The albums saved to the library. */
    private fun savedAlbums(
        sortType: AlbumSortType,
        descending: Boolean,
    ): Flow<List<LibraryAlbum>> =
        flow { emitAll(database.albumsLiked(sortType, descending)) }.map { albums ->
            albums.map { saved ->
                LibraryAlbum(
                    id = saved.id,
                    title = saved.album.title,
                    thumbnailUrl = saved.album.thumbnailUrl,
                    songCount = saved.album.songCount,
                    addedAt = saved.album.bookmarkedAt?.toInstant(ZoneOffset.UTC)?.toEpochMilli() ?: 0,
                    playTime = 0,
                )
            }
        }

    fun artists(
        sortType: ArtistSortType,
        descending: Boolean,
        filter: CollectionFilter = CollectionFilter.LIBRARY,
    ): Flow<List<Artist>> =
        flow {
            emitAll(
                when (filter) {
                    CollectionFilter.LIBRARY -> database.artists(sortType, descending)
                    CollectionFilter.LIKED -> database.artistsBookmarked(sortType, descending)
                },
            )
        }

    /** The songs kept on this computer, sorted by when they were downloaded, name or artist. */
    fun downloadedSongs(
        sortType: SongSortType,
        descending: Boolean,
    ): Flow<List<Song>> =
        database
            .downloadedSongsByDate()
            .map { songs ->
                val byName = Collator.getInstance(Locale.getDefault()).apply { strength = Collator.PRIMARY }
                val sorted =
                    when (sortType) {
                        SongSortType.NAME -> songs.sortedWith(compareBy(byName) { it.song.title })
                        SongSortType.ARTIST ->
                            songs.sortedWith(compareBy(byName) { song -> song.artists.joinToString { it.name } })
                        else -> songs
                    }
                sorted.reversed(descending)
            }.allowed()

    /** The most played songs of [period], from this computer's history. */
    fun topSongs(period: TopPeriod): Flow<List<Song>> =
        // No upper end, so what is played while the page is open counts too.
        flow { emitAll(database.mostPlayedSongs(period.since(), limit = TOP_SONGS, toTimeStamp = Long.MAX_VALUE)) }.allowed()

    /**
     * The songs of one album: all of them for a saved (bookmarked) album, in its order;
     * otherwise the ones in the library, in the order they were saved.
     */
    @OptIn(ExperimentalCoroutinesApi::class)
    fun albumSongs(albumId: String): Flow<List<Song>> =
        database
            .album(albumId)
            .map { it?.album?.bookmarkedAt != null }
            .distinctUntilChanged()
            .flatMapLatest { saved -> if (saved) database.albumSongs(albumId) else database.librarySongsOfAlbum(albumId) }
            .allowed()

    /** The library's songs of one artist, newest first. */
    fun artistSongs(artistId: String): Flow<List<Song>> =
        flow { emitAll(database.artistSongs(artistId, ArtistSongSortType.CREATE_DATE, descending = true)) }.allowed()

    private fun Flow<List<Song>>.allowed(): Flow<List<Song>> =
        combine(filters) { songs, filter -> songs.filter { filter.allows(it) } }
}
