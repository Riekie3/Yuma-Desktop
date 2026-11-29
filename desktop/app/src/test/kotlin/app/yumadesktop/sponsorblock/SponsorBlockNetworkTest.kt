/*
 * Yuma Desktop: unofficial desktop port of YumaPlayer.
 * GPL-3.0 License | Contributors: see git history
 */
package app.yumadesktop.sponsorblock

import app.yumadesktop.notice.Notice
import app.yumadesktop.notice.Notices
import app.yumadesktop.player.MpvPlayerEngine
import app.yumadesktop.player.PlayerController
import app.yumadesktop.player.Track
import app.yumadesktop.player.waitFor
import app.yumadesktop.settings.SettingsStore
import app.yumadesktop.stream.StreamResolver
import app.yumadesktop.youtube.YouTubeSession
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.concurrent.CopyOnWriteArrayList

/**
 * Done check of task 2.8, on the real services: Michael Jackson's "Thriller" video starts with a
 * film scene that SponsorBlock marks as not music. The player has no speakers here (silent).
 */
class SponsorBlockNetworkTest {
    @get:Rule
    val temp = TemporaryFolder()

    @Test
    fun skipsTheNonMusicOpeningOfThriller() {
        val video = "sOnqjkJTMaA"
        val settings = SettingsStore(File(temp.root, "s.preferences_pb"))
        val resolver = StreamResolver(YouTubeSession(settings), temp.newFolder("cache"))
        val repository = SponsorBlockRepository(OkHttpClient())
        val player = PlayerController({ resolver.resolve(it) }, { MpvPlayerEngine.create("null") })
        val notices = Notices()
        val shown = CopyOnWriteArrayList<Notice>()
        val listening = CoroutineScope(Dispatchers.Unconfined)
        listening.launch(start = CoroutineStart.UNDISPATCHED) { notices.messages.collect { shown += it } }
        val skipper = SponsorBlockSkipper(player, repository::segmentsToSkip, settings.sponsorBlockSettings(), notices)
        try {
            val marked = runBlocking { repository.segmentsToSkip(video, SponsorBlockSettings.Default) }
            println("Marked as not music: $marked")
            val opening = marked.first()
            assertTrue("the film opening is marked", opening.startMs < 5_000 && opening.endMs > 60_000)

            val started = System.currentTimeMillis()
            player.play(listOf(Track(video, "Thriller", "Michael Jackson")))
            waitFor("the skip", 60_000) { player.positionMs.value >= opening.endMs }
            println("Jumped to ${player.positionMs.value} ms after ${System.currentTimeMillis() - started} ms")
            // And the song really plays on from there.
            Thread.sleep(4_000)
            val later = player.positionMs.value
            println("4 s later: $later ms, ${player.state.value}")
            assertTrue("plays on after the skip", later in (opening.endMs + 2_000)..(opening.endMs + 10_000))
            assertTrue(player.state.value.showsPause)
            assertEquals(listOf<Notice>(Notice.SkippedPart(nonMusicOnly = true)), shown.toList())
        } finally {
            skipper.close()
            listening.cancel()
            player.close()
            runBlocking { settings.close() }
        }
    }
}
