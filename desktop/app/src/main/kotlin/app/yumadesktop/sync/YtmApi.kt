/*
 * Yuma Desktop: unofficial desktop port of YumaPlayer.
 * GPL-3.0 License | Contributors: see git history
 */
package app.yumadesktop.sync

import app.yumadesktop.platform.Log
import kotlinx.coroutines.CancellationException
import re.muwmix.yuma.innertube.YouTube
import re.muwmix.yuma.innertube.models.AlbumItem
import re.muwmix.yuma.innertube.models.ArtistItem
import re.muwmix.yuma.innertube.models.PlaylistItem
import re.muwmix.yuma.innertube.models.SongItem
import re.muwmix.yuma.innertube.models.YTItem
import re.muwmix.yuma.innertube.pages.AlbumPage

/** A playlist as its own page gives it. */
data class PlaylistContents(
    val songs: List<SongItem>,
    /** The page offers editing: the account's own playlist, or one it may change. */
    val editable: Boolean = false,
)

/**
 * What the library sync reads from the signed-in YouTube Music account. Every list is complete
 * or a failure: a list cut short would look like things were removed from the account.
 * [YouTubeMusicApi] asks YouTube; tests use their own.
 */
interface YtmApi {
    /** A playlist (`LM` is "Liked songs") with its songs, in its order. */
    suspend fun playlist(playlistId: String): Result<PlaylistContents>

    /** The songs added to the library, newest first. */
    suspend fun librarySongs(): Result<List<SongItem>>

    suspend fun savedAlbums(): Result<List<AlbumItem>>

    suspend fun subscribedArtists(): Result<List<ArtistItem>>

    suspend fun savedPlaylists(): Result<List<PlaylistItem>>

    suspend fun album(browseId: String): Result<AlbumPage>
}

/** The changes sent to the signed-in account (task 4.5). */
interface YtmEdits {
    suspend fun like(
        songId: String,
        liked: Boolean,
    ): Result<Unit>

    /** Rates the song "dislike" on the account. Taking that away is [like] with false. */
    suspend fun dislike(songId: String): Result<Unit>

    /** Returns the id of the new playlist entry. */
    suspend fun addToPlaylist(
        playlistId: String,
        songId: String,
    ): Result<String>

    /** The ids of the entries of a song in a playlist. */
    suspend fun entryIds(
        playlistId: String,
        songId: String,
    ): Result<List<String>>

    suspend fun removeFromPlaylist(
        playlistId: String,
        songId: String,
        entryId: String,
    ): Result<Unit>

    /** Saves a playlist, or an album by the id of its playlist, to the account, or takes it out. */
    suspend fun saveList(
        playlistId: String,
        saved: Boolean,
    ): Result<Unit>

    suspend fun renamePlaylist(
        playlistId: String,
        name: String,
    ): Result<Unit>

    /** Moves an entry in front of the entry [beforeEntryId]; null moves it to the end. */
    suspend fun moveInPlaylist(
        playlistId: String,
        entryId: String,
        beforeEntryId: String?,
    ): Result<Unit>

    /** Subscribes to an artist, or stops. [channelId] is looked up from [artistId] when null. */
    suspend fun subscribe(
        artistId: String,
        channelId: String?,
        subscribed: Boolean,
    ): Result<Unit>
}

object YouTubeMusicApi : YtmApi, YtmEdits {
    // 500 pages are about 50,000 songs; more than that is treated as a failure, not cut short.
    private const val MAX_PAGES = 500

    override suspend fun playlist(playlistId: String) =
        fetch {
            val page = YouTube.playlist(playlistId).getOrThrow()
            val songs =
                allPages(page.songs, page.songsContinuation ?: page.continuation) { next ->
                    val more = YouTube.playlistContinuation(next, page.playlist.id).getOrThrow()
                    more.songs to more.continuation
                }
            PlaylistContents(songs, page.playlist.isEditable)
        }

    override suspend fun librarySongs() = library<SongItem>("FEmusic_liked_videos")

    override suspend fun savedAlbums() = library<AlbumItem>("FEmusic_liked_albums")

    override suspend fun subscribedArtists() = library<ArtistItem>("FEmusic_library_corpus_artists")

    override suspend fun savedPlaylists() = library<PlaylistItem>("FEmusic_liked_playlists")

    override suspend fun album(browseId: String) = fetch { YouTube.album(browseId).getOrThrow() }

    private suspend inline fun <reified T : YTItem> library(browseId: String): Result<List<T>> =
        fetch {
            val page = YouTube.library(browseId).getOrThrow()
            val entries =
                allPages(page.items, page.continuation) { next ->
                    val more = YouTube.libraryContinuation(next).getOrThrow()
                    more.items to more.continuation
                }
            val wanted = entries.filterIsInstance<T>()
            // Counts only; tells an empty account from a page that was read differently.
            Log.i("sync", "$browseId: ${entries.size} entries, ${wanted.size} used")
            wanted
        }

    override suspend fun like(
        songId: String,
        liked: Boolean,
    ) = fetch<Unit> { YouTube.likeVideo(songId, liked).getOrThrow() }

    override suspend fun dislike(songId: String) = fetch<Unit> { YouTube.dislikeVideo(songId).getOrThrow() }

    override suspend fun addToPlaylist(
        playlistId: String,
        songId: String,
    ) = fetch { YouTube.addToPlaylist(playlistId, songId).getOrThrow() }

    override suspend fun entryIds(
        playlistId: String,
        songId: String,
    ) = fetch { YouTube.playlistEntrySetVideoIds(playlistId, songId).getOrThrow() }

    override suspend fun removeFromPlaylist(
        playlistId: String,
        songId: String,
        entryId: String,
    ) = fetch<Unit> { YouTube.removeFromPlaylist(playlistId, songId, entryId).getOrThrow() }

    override suspend fun saveList(
        playlistId: String,
        saved: Boolean,
    ) = fetch<Unit> { YouTube.likePlaylist(playlistId, saved).getOrThrow() }

    override suspend fun renamePlaylist(
        playlistId: String,
        name: String,
    ) = fetch<Unit> { YouTube.renamePlaylist(playlistId, name).getOrThrow() }

    override suspend fun moveInPlaylist(
        playlistId: String,
        entryId: String,
        beforeEntryId: String?,
    ) = fetch<Unit> { YouTube.moveSongPlaylist(playlistId, entryId, beforeEntryId).getOrThrow() }

    override suspend fun subscribe(
        artistId: String,
        channelId: String?,
        subscribed: Boolean,
    ) = fetch<Unit> { YouTube.subscribeChannel(channelId ?: YouTube.getChannelId(artistId), subscribed).getOrThrow() }

    /** The first page and every following one; throws if one of them can't be had. */
    internal suspend fun <T> allPages(
        first: List<T>,
        continuation: String?,
        more: suspend (String) -> Pair<List<T>, String?>,
    ): List<T> {
        val all = first.toMutableList()
        val seen = HashSet<String>()
        var next = continuation
        while (!next.isNullOrBlank() && seen.add(next)) {
            check(seen.size <= MAX_PAGES) { "The list has too many pages" }
            val (items, following) = more(next)
            all += items
            next = following
        }
        return all
    }

    private suspend fun <T> fetch(block: suspend () -> T): Result<T> =
        try {
            Result.success(block())
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            Result.failure(error)
        }
}
