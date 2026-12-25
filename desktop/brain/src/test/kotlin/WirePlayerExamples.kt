/*
 * Yuma Desktop: unofficial desktop port of YumaPlayer.
 * GPL-3.0 License | Contributors: see git history
 */
// The examples of the player's and queue's messages, for WireFixturesTest.
package app.yumadesktop.brain

import app.yumadesktop.player.RepeatMode
import app.yumadesktop.player.Track
import kotlinx.serialization.json.JsonElement

internal fun playerCommands(track: Track): List<PlayerCommand> =
    listOf(
        PlayerCommand.Play(listOf(track), 0),
        PlayerCommand.PlayPause,
        PlayerCommand.Next,
        PlayerCommand.Previous,
        PlayerCommand.Seek(61_000),
        PlayerCommand.Volume(0.5f),
        PlayerCommand.Mute,
        PlayerCommand.Speed(1.25f),
        PlayerCommand.Shuffle,
        PlayerCommand.Repeat,
        PlayerCommand.QueueSelect(3),
        PlayerCommand.QueueRemove(3),
        PlayerCommand.QueueMove(3, 1),
        PlayerCommand.QueueMoveNext(3),
        PlayerCommand.PlayNext(listOf(track)),
        PlayerCommand.AddToQueue(listOf(track)),
        PlayerCommand.SleepIn(30),
        PlayerCommand.SleepAtSongEnd,
        PlayerCommand.SleepOff,
    )

internal val playerWatches: List<PlayerWatch> =
    listOf(PlayerWatch.Player(6), PlayerWatch.Position(7), PlayerWatch.Queue(8))

/** The value of each topic in [playerWatches], by its name. */
internal fun playerTopicValues(track: Track): Map<String, JsonElement> =
    mapOf(
        "player" to
            wireJson.encodeToJsonElement(
                PlayerValue.serializer(),
                PlayerValue(
                    status = "playing",
                    showsPause = true,
                    track = track,
                    problem = null,
                    volume = 0.5f,
                    speed = 1f,
                    liked = true,
                    disliked = false,
                    downloaded = false,
                    sleep = SleepValue("counting", 1_800_000),
                ),
            ),
        "position" to
            wireJson.encodeToJsonElement(PositionValue.serializer(), PositionValue(41_000, 225_000, 1_790_000_000_000, 1f, true)),
        "queue" to
            wireJson.encodeToJsonElement(
                QueueValue.serializer(),
                QueueValue(listOf(QueueEntryValue(3, track)), 0, false, RepeatMode.OFF, hasNext = false, hasPrevious = false),
            ),
    )
