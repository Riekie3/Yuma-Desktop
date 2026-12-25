/*
 * Yuma Desktop: unofficial desktop port of YumaPlayer.
 * GPL-3.0 License | Contributors: see git history
 */
// The player and the queue (R1.4), for what ui/shell/NowPlayingBar.kt, ui/shell/PlayerMenus.kt
// and ui/queue/QueuePanel.kt did with them.
package app.yumadesktop.brain.topics

import app.yumadesktop.brain.App
import app.yumadesktop.brain.PlayerCommand
import app.yumadesktop.brain.PlayerValue
import app.yumadesktop.brain.PlayerWatch
import app.yumadesktop.brain.PositionValue
import app.yumadesktop.brain.QueueEntryValue
import app.yumadesktop.brain.QueueValue
import app.yumadesktop.brain.SleepValue
import app.yumadesktop.brain.wireJson
import app.yumadesktop.download.DownloadStore
import app.yumadesktop.library.Library
import app.yumadesktop.player.PlaybackStatus
import app.yumadesktop.player.PlayerController
import app.yumadesktop.player.PlayerState
import app.yumadesktop.player.QueueState
import app.yumadesktop.player.SleepState
import app.yumadesktop.player.SleepTimer
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onStart
import kotlinx.serialization.json.JsonElement
import kotlin.math.abs

/** The window's own clock is left alone while it is no further off than this. */
internal const val POSITION_SLACK_MS = 100L
private const val POSITION_EVERY_MS = 1_000L
private const val POSITION_DRIFT_MS = 40L

internal class PlayerTopics(
    private val app: App,
) {
    private val player by lazy { app.koin.get<PlayerController>() }
    private val sleep by lazy { app.koin.get<SleepTimer>() }

    fun values(watch: PlayerWatch): Flow<JsonElement> =
        when (watch) {
            is PlayerWatch.Player -> playerValues().map { wireJson.encodeToJsonElement(PlayerValue.serializer(), it) }
            is PlayerWatch.Position -> positionValues().map { wireJson.encodeToJsonElement(PositionValue.serializer(), it) }
            is PlayerWatch.Queue ->
                player.queue.state.map { wireJson.encodeToJsonElement(QueueValue.serializer(), queueValue(it)) }
        }

    fun command(command: PlayerCommand) {
        when (command) {
            is PlayerCommand.Play -> player.play(command.tracks, command.index)
            PlayerCommand.PlayPause -> player.togglePlayPause()
            PlayerCommand.Next -> player.next()
            PlayerCommand.Previous -> player.previous()
            is PlayerCommand.Seek -> player.seekTo(command.ms)
            is PlayerCommand.Volume -> player.setVolume(command.volume)
            PlayerCommand.Mute -> player.toggleMute()
            is PlayerCommand.Speed -> player.setSpeed(command.speed)
            PlayerCommand.Shuffle -> player.queue.toggleShuffle()
            PlayerCommand.Repeat -> player.queue.cycleRepeat()
            is PlayerCommand.QueueSelect -> player.select(command.key)
            is PlayerCommand.QueueRemove -> player.remove(command.key)
            is PlayerCommand.QueueMove -> {
                val entries = player.queue.state.value.entries
                // A key that is gone gives -1, which move() ignores.
                player.queue.move(entries.indexOfFirst { it.key == command.key }, entries.indexOfFirst { it.key == command.overKey })
            }
            is PlayerCommand.QueueMoveNext -> player.queue.moveToNext(command.key)
            is PlayerCommand.PlayNext -> player.playNext(command.tracks)
            is PlayerCommand.AddToQueue -> player.addToQueue(command.tracks)
            is PlayerCommand.SleepIn -> sleep.start(command.minutes)
            PlayerCommand.SleepAtSongEnd -> sleep.stopAtEndOfSong()
            PlayerCommand.SleepOff -> sleep.cancel()
        }
    }

    private fun queueValue(queue: QueueState) =
        QueueValue(
            entries = queue.entries.map { QueueEntryValue(it.key, it.track) },
            currentIndex = queue.currentIndex,
            shuffled = queue.shuffled,
            repeat = queue.repeat,
            hasNext = queue.hasNext,
            hasPrevious = queue.hasPrevious,
        )

    private data class Sound(
        val state: PlayerState,
        val volume: Float,
        val speed: Float,
        val sleep: SleepState,
    )

    private data class Marks(
        val liked: Set<String>,
        val disliked: Set<String>,
        val downloaded: Set<String>,
    )

    private fun playerValues(): Flow<PlayerValue> {
        val library = app.koin.get<Library>()
        val sound = combine(player.state, player.volume, player.speed, sleep.state, ::Sound)
        val marks =
            combine(
                library.likes.likedIds,
                library.dislikes.ids,
                // Not through Downloads, which starts its work only once the window has shown.
                app.koin.get<DownloadStore>().downloadedIds.onStart { emit(emptySet()) },
                ::Marks,
            )
        return combine(sound, marks) { now, known ->
            val id = now.state.track?.id
            PlayerValue(
                status = now.state.status.name.lowercase(),
                showsPause = now.state.showsPause,
                track = now.state.track,
                problem = now.state.problem?.name?.lowercase(),
                volume = now.volume,
                speed = now.speed,
                liked = id in known.liked,
                disliked = id in known.disliked,
                downloaded = id in known.downloaded,
                sleep =
                    when (val timer = now.sleep) {
                        SleepState.Off -> SleepValue("off", null)
                        // Whole seconds are all that is shown: no message for each step of the fade.
                        is SleepState.Counting -> SleepValue("counting", (timer.remainingMs + 999) / 1_000 * 1_000)
                        SleepState.EndOfSong -> SleepValue("song_end", null)
                    },
            )
        }
    }

    /** What makes the window's clock wrong however small the step: sent at once. */
    private data class Course(
        val playing: Boolean,
        val playNumber: Int,
        val song: String?,
        val duration: Long?,
        val speed: Float,
        val seeks: Int,
    )

    private data class Sample(
        val course: Course,
        val position: Long,
    )

    private fun positionValues(): Flow<PositionValue> {
        val samples =
            combine(player.state, player.positionMs, player.durationMs, player.speed) { state, position, duration, speed ->
                val playing = state.status == PlaybackStatus.PLAYING
                Sample(Course(playing, state.playNumber, state.track?.id, duration, speed, player.userSeekCount), position)
            }
        return flow {
            var sent: Pair<Course, PositionValue>? = null
            samples.collect { now ->
                val at = System.currentTimeMillis()
                val last = sent
                val due =
                    if (last == null || last.first != now.course) {
                        true
                    } else {
                        val value = last.second
                        val expected = expectedPosition(value, at)
                        // A jump (skipped part, buffering) at once; the small drift at most once a
                        // second, and nothing at all while the window's clock is right.
                        val off = abs(now.position - expected)
                        off > POSITION_SLACK_MS || (off > POSITION_DRIFT_MS && at - value.atMs >= POSITION_EVERY_MS)
                    }
                if (due) {
                    val value = PositionValue(now.position, now.course.duration, at, now.course.speed, now.course.playing)
                    sent = now.course to value
                    emit(value)
                }
            }
        }
    }
}

/** Where the window's clock stands at [atMs], after [value]. The window works it out the same way. */
internal fun expectedPosition(
    value: PositionValue,
    atMs: Long,
): Long = value.positionMs + if (value.playing) ((atMs - value.atMs) * value.speed).toLong() else 0L
