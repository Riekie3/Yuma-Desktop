/*
 * Yuma Desktop: unofficial desktop port of YumaPlayer.
 * GPL-3.0 License | Contributors: see git history
 */
package app.yumadesktop.scrobble

import app.yumadesktop.player.PlaybackStatus
import app.yumadesktop.player.PlayerState
import app.yumadesktop.player.Track
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException

/** Task 7.1/7.2: when a song is scrobbled, with made-up time (runs offline, at once). */
@OptIn(ExperimentalCoroutinesApi::class)
class ScrobblerTest {
    private class FakeTarget(
        override val name: String = "Fake",
        var fails: Boolean = false,
    ) : ScrobbleTarget {
        val nowPlayingCalls = mutableListOf<ScrobblePlay>()
        val scrobbles = mutableListOf<ScrobblePlay>()

        override fun scrobbles(settings: ScrobbleSettings) = settings.lastFm

        override fun sendsNowPlaying(settings: ScrobbleSettings) = settings.lastFm && settings.lastFmNowPlaying

        override suspend fun nowPlaying(play: ScrobblePlay) {
            nowPlayingCalls += play
            if (fails) throw IOException("nope")
        }

        override suspend fun scrobble(play: ScrobblePlay) {
            scrobbles += play
            if (fails) throw IOException("nope")
        }
    }

    private fun track(
        id: String,
        seconds: Int?,
    ) = Track(id, "Song $id", "Artist $id", durationSeconds = seconds, albumName = "Album $id")

    private val states = MutableStateFlow(PlayerState())
    private val settings = MutableStateFlow(ScrobbleSettings(lastFm = true, lastFmNowPlaying = true))
    private val target = FakeTarget()

    private fun scrobbling(
        targets: List<ScrobbleTarget> = listOf(target),
        block: suspend TestScope.(Scrobbler) -> Unit,
    ) = runTest {
        val scrobbler =
            Scrobbler(
                states,
                settings,
                targets,
                StandardTestDispatcher(testScheduler),
                clock = { testScheduler.currentTime },
                unixSeconds = { 1_000_000 + testScheduler.currentTime / 1000 },
            )
        runCurrent()
        try {
            block(scrobbler)
        } finally {
            states.value = PlayerState()
            runCurrent()
            scrobbler.close()
        }
    }

    private fun TestScope.player(
        status: PlaybackStatus,
        song: Track,
        play: Int = 1,
    ) {
        states.value = PlayerState(status, playRequested = true, track = song, playNumber = play)
        runCurrent()
    }

    private fun TestScope.pass(seconds: Int) {
        advanceTimeBy(seconds * 1000L)
        runCurrent()
    }

    @Test
    fun scrobbledAfterHalfOfTheSongAndNotBefore() =
        scrobbling {
            player(PlaybackStatus.PLAYING, track("a", 200))
            pass(99)
            assertTrue(target.scrobbles.isEmpty())
            pass(2)
            assertEquals(1, target.scrobbles.size)
            val sent = target.scrobbles.single()
            assertEquals("Artist a", sent.artist)
            assertEquals("Song a", sent.title)
            assertEquals("Album a", sent.album)
            assertEquals(200, sent.durationSeconds)
            // Dated when the song started, not when it counted.
            assertEquals(1_000_000L, sent.startedAtSeconds)
        }

    @Test
    fun aLongSongCountsAfterThreeMinutes() =
        scrobbling {
            player(PlaybackStatus.PLAYING, track("a", 900))
            pass(179)
            assertTrue(target.scrobbles.isEmpty())
            pass(2)
            assertEquals(1, target.scrobbles.size)
        }

    @Test
    fun pausesDoNotCountAndASongIsSentOnce() =
        scrobbling {
            val song = track("a", 200)
            player(PlaybackStatus.PLAYING, song)
            pass(60)
            player(PlaybackStatus.PAUSED, song)
            pass(600)
            assertTrue("a pause is not playing", target.scrobbles.isEmpty())
            player(PlaybackStatus.PLAYING, song)
            pass(39)
            assertTrue(target.scrobbles.isEmpty())
            pass(2)
            assertEquals(1, target.scrobbles.size)
            // Pausing and playing on, to the end: still one.
            player(PlaybackStatus.PAUSED, song)
            player(PlaybackStatus.PLAYING, song)
            pass(300)
            assertEquals(1, target.scrobbles.size)
        }

    @Test
    fun aSongSkippedEarlyIsNotSent() =
        scrobbling {
            player(PlaybackStatus.PLAYING, track("a", 200), play = 1)
            pass(50)
            player(PlaybackStatus.PLAYING, track("b", 200), play = 2)
            pass(50)
            assertTrue("neither song reached its half", target.scrobbles.isEmpty())
            pass(60)
            assertEquals(listOf("Song b"), target.scrobbles.map { it.title })
        }

    @Test
    fun shortSongsAndSongsOfUnknownLengthNeverCount() =
        scrobbling {
            player(PlaybackStatus.PLAYING, track("a", 30), play = 1) // 30 s is not longer than 30 s
            pass(600)
            player(PlaybackStatus.PLAYING, track("b", null), play = 2)
            pass(600)
            assertTrue(target.scrobbles.isEmpty())
            player(PlaybackStatus.PLAYING, track("c", 31), play = 3)
            pass(16)
            assertEquals(1, target.scrobbles.size)
        }

    @Test
    fun theUsersChoicesChangeTheRule() =
        scrobbling {
            settings.value = settings.value.copy(delayPercent = 0.9f, delaySeconds = 60, minSongSeconds = 10)
            runCurrent()
            player(PlaybackStatus.PLAYING, track("a", 200))
            pass(59)
            assertTrue(target.scrobbles.isEmpty())
            pass(2)
            assertEquals("the seconds cap beats 90 %", 1, target.scrobbles.size)
        }

    @Test
    fun nowPlayingIsToldHalfASecondIntoTheSongOnceAndOnlyWhenSwitchedOn() =
        scrobbling {
            val song = track("a", 200)
            player(PlaybackStatus.PLAYING, song)
            pass(0)
            assertTrue(target.nowPlayingCalls.isEmpty())
            advanceTimeBy(501)
            runCurrent()
            assertEquals(1, target.nowPlayingCalls.size)
            player(PlaybackStatus.PAUSED, song)
            player(PlaybackStatus.PLAYING, song)
            pass(5)
            assertEquals("a resume is not a new song", 1, target.nowPlayingCalls.size)

            settings.value = settings.value.copy(lastFmNowPlaying = false)
            runCurrent()
            player(PlaybackStatus.PLAYING, track("b", 200), play = 2)
            pass(5)
            assertEquals(1, target.nowPlayingCalls.size)
        }

    @Test
    fun nothingIsSentWhenSwitchedOffOrWhileTheTargetIsNotReady() =
        scrobbling {
            settings.value = ScrobbleSettings()
            runCurrent()
            player(PlaybackStatus.PLAYING, track("a", 200))
            pass(300)
            assertTrue(target.scrobbles.isEmpty())
            assertTrue(target.nowPlayingCalls.isEmpty())
        }

    @Test
    fun switchingItOnDuringASongStillCountsTheTimeAlreadyPlayed() =
        scrobbling {
            settings.value = ScrobbleSettings()
            runCurrent()
            player(PlaybackStatus.PLAYING, track("a", 200))
            pass(80)
            settings.value = ScrobbleSettings(lastFm = true)
            runCurrent()
            pass(19)
            assertTrue(target.scrobbles.isEmpty())
            pass(2)
            assertEquals(1, target.scrobbles.size)
        }

    @Test
    fun aTargetThatFailsDoesNotStopTheOthers() =
        scrobbling(listOf(FakeTarget("Broken", fails = true), target)) {
            player(PlaybackStatus.PLAYING, track("a", 200))
            pass(101)
            assertEquals(1, target.scrobbles.size)
        }

    @Test
    fun theSameSongPlayedAgainIsAnotherPlay() =
        scrobbling {
            val song = track("a", 100)
            player(PlaybackStatus.PLAYING, song, play = 1)
            pass(51)
            player(PlaybackStatus.ENDED, song, play = 1)
            player(PlaybackStatus.PLAYING, song, play = 2)
            pass(51)
            assertEquals(2, target.scrobbles.size)
        }

    @Test
    fun thresholdIsTheShorterOfPercentAndSeconds() {
        val chosen = ScrobbleSettings()
        assertEquals(100_000L, scrobbleThresholdMs(200, chosen))
        assertEquals(180_000L, scrobbleThresholdMs(1000, chosen))
        assertNull(scrobbleThresholdMs(30, chosen))
        assertNull(scrobbleThresholdMs(null, chosen))
    }
}
