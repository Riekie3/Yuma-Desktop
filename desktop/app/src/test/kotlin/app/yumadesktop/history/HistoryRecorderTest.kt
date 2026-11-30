/*
 * Yuma Desktop: unofficial desktop port of YumaPlayer.
 * GPL-3.0 License | Contributors: see git history
 */
package app.yumadesktop.history

import app.yumadesktop.player.PlaybackStatus
import app.yumadesktop.player.PlayerState
import app.yumadesktop.player.Track
import app.yumadesktop.player.testTracks
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test

/** When a play counts, with made-up time (runs offline, at once). */
@OptIn(ExperimentalCoroutinesApi::class)
class HistoryRecorderTest {
    private class FakeStore : HistoryStore {
        val added = mutableListOf<Pair<String, Long>>()
        val finished = mutableListOf<Pair<String, Long>>()

        override suspend fun add(
            track: Track,
            playedMs: Long,
        ): Long {
            added += track.id to playedMs
            return added.size.toLong()
        }

        override suspend fun finish(
            eventId: Long,
            songId: String,
            playedMs: Long,
        ) {
            finished += songId to playedMs
        }
    }

    private val songs = testTracks("ab")
    private val states = MutableStateFlow(PlayerState())
    private val settings = MutableStateFlow(HistorySettings())
    private val store = FakeStore()

    private fun recording(block: suspend TestScope.(HistoryRecorder) -> Unit) =
        runTest {
            val recorder =
                HistoryRecorder(states, store, settings, StandardTestDispatcher(testScheduler)) { testScheduler.currentTime }
            runCurrent()
            try {
                block(recorder)
            } finally {
                states.value = PlayerState()
                runCurrent()
                recorder.close()
            }
        }

    private fun TestScope.player(
        status: PlaybackStatus,
        song: Int,
        play: Int = song + 1,
    ) {
        states.value = PlayerState(status, playRequested = true, track = songs[song], playNumber = play)
        runCurrent()
    }

    private fun TestScope.pass(seconds: Int) {
        advanceTimeBy(seconds * 1000L)
        runCurrent()
    }

    @Test
    fun savedAfterThirtySecondsOfPlayingAndUpdatedAtTheEnd() =
        recording {
            player(PlaybackStatus.PLAYING, 0)
            pass(29)
            assertEquals(emptyList<Pair<String, Long>>(), store.added)
            pass(1)
            assertEquals(listOf("a" to 30_000L), store.added)
            pass(40)
            player(PlaybackStatus.LOADING, 1)
            assertEquals(listOf("a" to 70_000L), store.finished)
        }

    @Test
    fun onlyTimeSpentPlayingCounts() =
        recording {
            player(PlaybackStatus.LOADING, 0)
            pass(60)
            player(PlaybackStatus.PLAYING, 0)
            pass(20)
            player(PlaybackStatus.PAUSED, 0)
            pass(100)
            assertEquals(0, store.added.size)
            player(PlaybackStatus.PLAYING, 0)
            pass(9)
            assertEquals(0, store.added.size)
            pass(1)
            assertEquals(listOf("a" to 30_000L), store.added)
        }

    @Test
    fun aShortListenIsNotSaved() =
        recording {
            player(PlaybackStatus.PLAYING, 0)
            pass(20)
            player(PlaybackStatus.PLAYING, 1)
            pass(10)
            assertEquals(0, store.added.size)
            assertEquals(0, store.finished.size)
        }

    @Test
    fun aRetryIsTheSamePlayButRepeatIsANewOne() =
        recording {
            player(PlaybackStatus.PLAYING, 0, play = 1)
            pass(20)
            // The stream failed and is fetched again: same play number.
            player(PlaybackStatus.LOADING, 0, play = 1)
            pass(5)
            player(PlaybackStatus.PLAYING, 0, play = 1)
            pass(10)
            assertEquals(listOf("a" to 30_000L), store.added)
            // Repeat-one starts the song again.
            player(PlaybackStatus.PLAYING, 0, play = 2)
            pass(31)
            assertEquals(2, store.added.size)
            assertEquals(listOf("a" to 30_000L), store.finished)
        }

    @Test
    fun theEndOfTheQueueFinishesThePlayOnce() =
        recording { recorder ->
            player(PlaybackStatus.PLAYING, 0)
            pass(200)
            player(PlaybackStatus.ENDED, 0)
            assertEquals(listOf("a" to 200_000L), store.finished)
            recorder.close()
            assertEquals(1, store.finished.size)
        }

    @Test
    fun closingTheAppSavesThePlayThatIsGoingOn() =
        recording { recorder ->
            player(PlaybackStatus.PLAYING, 0)
            pass(45)
            recorder.close()
            assertEquals(listOf("a" to 45_000L), store.finished)
        }

    @Test
    fun nothingIsSavedWhileTheHistoryIsPaused() =
        recording {
            settings.value = HistorySettings(paused = true)
            player(PlaybackStatus.PLAYING, 0)
            pass(120)
            player(PlaybackStatus.PLAYING, 1)
            assertEquals(0, store.added.size)
        }

    @Test
    fun theChosenLengthIsUsed() =
        recording {
            settings.value = HistorySettings(afterMs = 5_000)
            player(PlaybackStatus.PLAYING, 0)
            pass(5)
            assertEquals(listOf("a" to 5_000L), store.added)
        }
}
