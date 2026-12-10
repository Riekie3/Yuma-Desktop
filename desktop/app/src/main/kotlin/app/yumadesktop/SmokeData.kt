/*
 * Yuma Desktop: unofficial desktop port of YumaPlayer.
 * GPL-3.0 License | Contributors: see git history
 */
package app.yumadesktop

import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import app.yumadesktop.library.Library
import app.yumadesktop.library.SpeedDialItem
import app.yumadesktop.platform.Log
import app.yumadesktop.player.PlayerController
import app.yumadesktop.search.SearchController
import app.yumadesktop.search.SearchTab
import app.yumadesktop.sync.SyncController
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import app.yumadesktop.data.constants.SongSortType
import app.yumadesktop.download.DownloadMark
import app.yumadesktop.download.Downloads
import app.yumadesktop.library.toTrack
import app.yumadesktop.lyrics.LyricsController
import app.yumadesktop.lyrics.SongLyrics
import app.yumadesktop.player.toTrack
import app.yumadesktop.settings.ProxyEnabledKey
import app.yumadesktop.settings.ProxyHostKey
import app.yumadesktop.settings.ProxyPortKey
import moe.rukamori.archivetune.innertube.YouTube
import moe.rukamori.archivetune.innertube.models.SongItem

private const val TAG = "smoke"
private const val SearchWaitMs = 20_000L
private const val SyncWaitMs = 10 * 60_000L
private const val TagColor = "#4ECDC4"
private const val DownloadWaitMs = 3 * 60_000L

/** The "discard" port: nothing listens on it, so a proxy there reaches nowhere. */
private const val UNUSED_PORT = 9

/**
 * `-Dyuma.smokeData=<step>;<step>;…` checks what is saved, in the real app (Phase 3). Use it
 * with `-Dyuma.dataDir`. Steps:
 *
 * - `wait:<seconds>`
 * - `like` the playing song, `likequeue` the first three queued songs
 * - `play` at volume 0 (resumes a restored queue)
 * - `playlist:<name>` makes a playlist of the first three queued songs
 * - `report` writes what is saved to the log
 * - `set:<setting>=<value>` changes a setting (library tab and sorting)
 * - `search:<words>` or `search:<words>|ALBUMS` runs a search and waits for the results
 * - `results` logs what that search shows
 * - `block:<artist>` blocks an artist found in the results; `unblock` unblocks everyone
 * - `tag:<name>=<playlist>` makes a tag and gives it to the playlist
 * - `pin` pins the playing song to speed dial
 * - `sync` syncs the signed-in account's library and waits (the log shows counts only)
 * - `shot:<page>:<file.png>` draws a page off-screen into a file ([render] does the drawing)
 * - `finishsetup` ends first-run setup as its last button does (task 5.13)
 * - `download:<count>` downloads the first songs of the search results with their cover and
 *   lyrics (task 9.7); `playdownloads` plays what is downloaded, at volume 0
 * - `offline` points the app at a proxy nothing listens on, so it cannot reach the internet
 * - `lyrics` logs what the playing song's lyrics are
 * - `setint:<key>=<number>` saves a number setting (crossfade seconds, task 10.2)
 * - `playresults:<count>` plays the first songs of the search results as a queue, very quietly
 * - `seekend:<seconds>` jumps to that many seconds before the end of the playing song
 * - `state` logs which song plays, its status and place
 */
suspend fun smokeData(
    steps: String,
    player: PlayerController,
    library: Library,
    search: SearchController,
    sync: SyncController,
    finishSetup: suspend () -> Unit = {},
    downloads: Downloads? = null,
    lyrics: LyricsController? = null,
    render: suspend (page: String, path: String) -> Unit,
) {
    for (step in steps.split(';').map { it.trim() }.filter { it.isNotEmpty() }) {
        val name = step.substringBefore(':')
        val value = step.substringAfter(':', "")
        Log.i(TAG, "Step $step")
        when (name) {
            "wait" -> delay(value.toLong() * 1000)
            "setint" -> library.settings.set(intPreferencesKey(value.substringBefore('=')), value.substringAfter('=').toInt())
            "playresults" -> {
                val songs =
                    search.state.value.current.page
                        ?.items
                        .orEmpty()
                        .filterIsInstance<SongItem>()
                        .take(value.toInt())
                        .map { it.toTrack() }
                player.setVolume(0.03f)
                player.play(songs, 0)
            }
            "seekend" -> {
                val length = player.durationMs.value ?: 0
                player.seekTo((length - value.toLong() * 1000).coerceAtLeast(0))
            }
            "state" -> {
                val now = player.state.value
                Log.i(TAG, "State: '${now.track?.title}' ${now.status}, ${player.positionMs.value / 1000} s of ${(player.durationMs.value ?: 0) / 1000} s")
            }
            "play" -> {
                player.setVolume(0f)
                player.resume()
            }
            "like" -> player.queue.state.value.current?.let { library.likes.toggle(it.track).join() }
            "playlist" ->
                library.playlists.create(value, player.queue.state.value.entries.take(3).map { it.track }).join()
            "likequeue" ->
                for (entry in player.queue.state.value.entries.take(3)) {
                    val id = entry.track.id
                    val liked = library.database.likedSongIds().first()
                    if (id !in liked) library.likes.toggle(entry.track).join()
                }
            "set" -> set(library, value.substringBefore('='), value.substringAfter('='))
            "search" -> search(search, value.substringBefore('|'), value.substringAfter('|', "SONGS"))
            "results" -> results(search, library)
            "block" -> block(search, library, value)
            "unblock" ->
                for (artist in library.artistBlocks.blocked.first()) library.artistBlocks.unblock(artist).join()
            "tag" -> {
                val playlist = library.playlists.all().first().first { it.title == value.substringAfter('=') }
                library.tags.create(value.substringBefore('='), TagColor, playlist.id).join()
            }
            "pin" -> player.queue.state.value.current?.let { library.speedDial.toggle(it.track).join() }
            "report" -> report(player, library)
            "sync" -> sync(sync)
            "finishsetup" -> finishSetup()
            "download" -> download(search, library, checkNotNull(downloads), value.toInt())
            "playdownloads" -> {
                player.setVolume(0f)
                player.play(library.browse.downloadedSongs(SongSortType.CREATE_DATE, false).first().map { it.toTrack() })
            }
            "offline" -> {
                library.settings.set(ProxyEnabledKey, true)
                library.settings.set(ProxyHostKey, "127.0.0.1")
                library.settings.set(ProxyPortKey, UNUSED_PORT)
            }
            "lyrics" -> reportLyrics(player, checkNotNull(lyrics))
            "shot" ->
                runCatching { render(value.substringBefore(':'), value.substringAfter(':')) }
                    .onFailure { Log.e(TAG, "Step $step failed", it) }
            else -> Log.w(TAG, "Unknown step $step")
        }
    }
    Log.i(TAG, "Steps done")
}

private suspend fun download(
    search: SearchController,
    library: Library,
    downloads: Downloads,
    count: Int,
) {
    val songs =
        search.state.value.current.page
            ?.items
            ?.filterIsInstance<SongItem>()
            .orEmpty()
            .take(count)
            .map { it.toTrack() }
    Log.i(TAG, "Downloading ${songs.size} songs, signed in: ${YouTube.currentPlaybackAuthState().hasPlaybackLoginContext}")
    downloads.download(songs)
    val done =
        withTimeoutOrNull(DownloadWaitMs) {
            // The sound first, then the cover and lyrics, which follow it.
            while (songs.any { downloads.markNow(it.id) != DownloadMark.Done || library.database.getLyricsById(it.id) == null }) {
                downloads.done.first()
                delay(500)
            }
        }
    Log.i(TAG, "Downloaded ${songs.size} songs: ${if (done != null) "with cover and lyrics" else "NOT finished"}")
}

private suspend fun reportLyrics(
    player: PlayerController,
    controller: LyricsController,
) {
    val track = player.queue.state.value.current?.track ?: return Log.w(TAG, "Lyrics: nothing is playing")
    val found = withTimeoutOrNull(SearchWaitMs) { controller.lyrics(track).first { it != SongLyrics.Loading } }
    val what =
        when (found) {
            is SongLyrics.Found -> "${found.lines.size} lines"
            null -> "still loading"
            else -> "none"
        }
    Log.i(TAG, "Lyrics of '${track.title}': $what; player ${player.state.value.status} at ${player.positionMs.value / 1000} s")
}

private suspend fun sync(controller: SyncController) {
    val before = controller.state.value
    controller.syncNow()
    val end =
        withTimeoutOrNull(SyncWaitMs) {
            // Not the result of an earlier sync.
            if (before is SyncController.State.Done) controller.state.first { it != before }
            controller.state.first { it is SyncController.State.Done || it == SyncController.State.Failed }
        }
    when (end) {
        is SyncController.State.Done -> Log.i(TAG, "Sync finished: ${end.summary}")
        else -> Log.w(TAG, "Sync did not finish: ${controller.state.value}")
    }
}

private suspend fun search(
    controller: SearchController,
    words: String,
    tab: String,
) {
    controller.selectTab(SearchTab.valueOf(tab))
    controller.submit(words)
    val done =
        withTimeoutOrNull(SearchWaitMs) { controller.state.first { it.current.page != null || it.current.failed } }
    if (done?.current?.page == null) Log.w(TAG, "No results for '$words'")
}

private suspend fun results(
    controller: SearchController,
    library: Library,
) {
    val state = controller.state.value
    val all = state.current.page?.items.orEmpty()
    val shown = library.currentFilter().apply(all)
    Log.i(
        TAG,
        "Results '${state.query}' ${state.tab}: ${shown.size} of ${all.size} shown: " +
            shown.joinToString { item ->
                if (item is SongItem) "${item.title} / ${item.artists.joinToString("+") { it.name }}" else item.title
            },
    )
}

private suspend fun block(
    controller: SearchController,
    library: Library,
    name: String,
) {
    val artist =
        controller.state.value.current.page
            ?.items
            ?.filterIsInstance<SongItem>()
            ?.flatMap { it.artists }
            ?.firstOrNull { it.name.equals(name, ignoreCase = true) && it.id != null }
    if (artist == null) {
        Log.w(TAG, "No artist '$name' in the results")
        return
    }
    library.artistBlocks.block(artist.id!!, artist.name).join()
    Log.i(TAG, "Blocked ${artist.name} (${artist.id})")
}

private suspend fun set(
    library: Library,
    name: String,
    value: String,
) {
    val flag = value.toBooleanStrictOrNull()
    if (flag != null) {
        library.settings.set(booleanPreferencesKey(name), flag)
    } else {
        library.settings.set(stringPreferencesKey(name), value)
    }
}

private suspend fun report(
    player: PlayerController,
    library: Library,
) = withContext(Dispatchers.IO) {
    val database = library.database
    val liked = database.likedSongsByRowIdAsc().first()
    Log.i(TAG, "Liked (${liked.size}): ${liked.joinToString { it.song.title }}")
    val plays = library.history.events.first()
    Log.i(TAG, "History (${plays.size}): ${plays.joinToString { "${it.song.song.title} ${it.event.playTime / 1000} s" }}")
    for (playlist in library.playlists.all().first()) {
        val songs = library.playlists.songs(playlist.id).first()
        Log.i(TAG, "Playlist '${playlist.playlist.name}' (${songs.size}): ${songs.joinToString { it.song.song.title }}")
    }
    for (tag in library.tags.tags.first()) {
        val ids = library.tags.playlistsWithAny(listOf(tag.id)).first()
        val tagged = library.playlists.all().first().filter { it.id in ids }
        Log.i(TAG, "Filter by tag '${tag.name}': ${tagged.joinToString { it.title }}")
    }
    val pins = library.speedDial.items.first()
    Log.i(
        TAG,
        "Speed dial (${pins.size}): " +
            pins.joinToString { (it as? SpeedDialItem.OfSong)?.song?.title ?: it.pin.encode() },
    )
    val queue = player.queue.state.value
    Log.i(
        TAG,
        "Queue: ${queue.entries.size} songs, at ${queue.currentIndex + 1} '${queue.current?.track?.title}', " +
            "${player.positionMs.value / 1000} s, ${player.state.value.status}, shuffle ${queue.shuffled}, repeat ${queue.repeat}",
    )
}
