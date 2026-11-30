/*
 * Yuma Desktop: unofficial desktop port of YumaPlayer.
 * GPL-3.0 License | Contributors: see git history
 */
package app.yumadesktop

import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import app.yumadesktop.library.Library
import app.yumadesktop.platform.Log
import app.yumadesktop.player.PlayerController
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext

private const val TAG = "smoke"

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
 * - `shot:<page>:<file.png>` draws a page off-screen into a file ([render] does the drawing)
 */
suspend fun smokeData(
    steps: String,
    player: PlayerController,
    library: Library,
    render: suspend (page: String, path: String) -> Unit,
) {
    for (step in steps.split(';').map { it.trim() }.filter { it.isNotEmpty() }) {
        val name = step.substringBefore(':')
        val value = step.substringAfter(':', "")
        Log.i(TAG, "Step $step")
        when (name) {
            "wait" -> delay(value.toLong() * 1000)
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
            "report" -> report(player, library)
            "shot" ->
                runCatching { render(value.substringBefore(':'), value.substringAfter(':')) }
                    .onFailure { Log.e(TAG, "Step $step failed", it) }
            else -> Log.w(TAG, "Unknown step $step")
        }
    }
    Log.i(TAG, "Steps done")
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
    val queue = player.queue.state.value
    Log.i(
        TAG,
        "Queue: ${queue.entries.size} songs, at ${queue.currentIndex + 1} '${queue.current?.track?.title}', " +
            "${player.positionMs.value / 1000} s, ${player.state.value.status}, shuffle ${queue.shuffled}, repeat ${queue.repeat}",
    )
}
