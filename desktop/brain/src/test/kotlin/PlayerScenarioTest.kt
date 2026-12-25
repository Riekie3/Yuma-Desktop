/*
 * Yuma Desktop: unofficial desktop port of YumaPlayer.
 * GPL-3.0 License | Contributors: see git history
 */
// The player and the queue as the window sees them, with the pretend player of the app's tests.
package app.yumadesktop.brain

import app.yumadesktop.brain.topics.expectedPosition
import app.yumadesktop.library.Library
import app.yumadesktop.online.FakeOnlineApi
import app.yumadesktop.player.FakeEngine
import app.yumadesktop.player.Track
import app.yumadesktop.player.testTracks
import app.yumadesktop.player.waitFor
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class PlayerScenarioTest {
    @get:Rule
    val folder = TemporaryFolder()

    private val api = FakeOnlineApi()
    private val brain by lazy { Harness(folder.root, onlineApi = api) }

    @After
    fun tearDown() = brain.close()

    /** Never-ending play is off except where it is the thing tried. */
    private fun start(endless: Boolean = false) {
        brain.start()
        doIt("set", ""","key":"autoLoadMore","value":$endless""")
        Thread.sleep(300)
        for ((sub, topic) in listOf("player", "position", "queue").withIndex()) brain.call("""{"watch":"$topic","sub":${sub + 1}}""")
    }

    private fun songs(tracks: List<Track>) = wireJson.encodeToString(ListSerializer(Track.serializer()), tracks)

    private fun play(
        names: String,
        index: Int = 0,
    ) = brain.call("""{"do":"play","tracks":${songs(testTracks(names))},"index":$index}""")

    private fun doIt(
        name: String,
        more: String = "",
    ) = brain.call("""{"do":"$name"$more}""")

    private val engine: FakeEngine get() = brain.engines.first()

    private val latest = HashMap<Int, JsonObject>()

    /** The value of the topic watched as [sub], as soon as it satisfies [wanted]. */
    private fun topic(
        sub: Int,
        wanted: (JsonObject) -> Boolean,
    ): JsonObject {
        latest[sub]?.takeIf(wanted)?.let { return it }
        brain.await { message ->
            val from = message["sub"]?.jsonPrimitive?.int ?: return@await false
            val value = message["v"]!!.jsonObject
            latest[from] = value
            from == sub && wanted(value)
        }
        return latest.getValue(sub)
    }

    private fun player(wanted: (JsonObject) -> Boolean) = topic(1, wanted)

    private fun position(wanted: (JsonObject) -> Boolean) = topic(2, wanted)

    private fun queue(wanted: (JsonObject) -> Boolean) = topic(3, wanted)

    private fun JsonObject.text(key: String) = this[key]!!.jsonPrimitive.content

    private fun JsonObject.ids() = this["entries"]!!.jsonArray.map { it.jsonObject["track"]!!.jsonObject.text("id") }

    private fun JsonObject.keyOf(id: String) =
        this["entries"]!!.jsonArray.first { it.jsonObject["track"]!!.jsonObject.text("id") == id }.jsonObject["key"]!!.jsonPrimitive.long

    private fun JsonObject.current() = this["currentIndex"]!!.jsonPrimitive.int

    private fun JsonObject.track() = (this["track"] as? JsonObject)?.text("id")

    @Test
    fun playsPausesAndSeeks() {
        start()
        play("abc")
        player { it.text("status") == "playing" && it.track() == "a" }
        queue { it.ids() == listOf("a", "b", "c") && it.current() == 0 }

        doIt("seek", ""","ms":90000""")
        position { it["positionMs"]!!.jsonPrimitive.long == 90_000L && it.text("playing") == "true" }
        doIt("play_pause")
        player { it.text("status") == "paused" && it.text("showsPause") == "false" }
        position { it.text("playing") == "false" }
        // A seek while paused is told at once.
        doIt("seek", ""","ms":10000""")
        position { it["positionMs"]!!.jsonPrimitive.long == 10_000L }
        doIt("speed", ""","speed":2.0""")
        position { it["speed"]!!.jsonPrimitive.content.toFloat() == 2f }
        doIt("volume", ""","volume":0.25""")
        player { it["volume"]!!.jsonPrimitive.content.toFloat() == 0.25f }
        doIt("mute")
        player { it["volume"]!!.jsonPrimitive.content.toFloat() == 0f }
        doIt("previous") // only just begun: the song before, and there is none, so the start
        position { it["positionMs"]!!.jsonPrimitive.long == 0L }
    }

    @Test
    fun positionIsSentAtMostOnceASecondUnlessItJumps() {
        start()
        play("ab")
        position { it.text("playing") == "true" }
        brain.drain()
        latest.clear()
        // The pretend player moves only when told: in step with the clock, in small steps.
        val began = System.currentTimeMillis()
        var last = 0L
        repeat(20) {
            Thread.sleep(100)
            last = System.currentTimeMillis() - began + 200
            engine.positionMs.value = last
        }
        val sent = brain.drain().filter { it["sub"]?.jsonPrimitive?.int == 2 }
        assertTrue("${sent.size} messages in 2 s", sent.size <= 4)
        // A part is skipped, as SponsorBlock does.
        engine.positionMs.value = last + 30_000
        position { it["positionMs"]!!.jsonPrimitive.long == last + 30_000 }
    }

    @Test
    fun theClockIsWorkedOutTheSameWay() {
        val value = PositionValue(1_000, 100_000, 5_000, 2f, true)
        assertEquals(2_000L, expectedPosition(value, 5_500))
        assertEquals(1_000L, expectedPosition(value.copy(playing = false), 5_500))
    }

    @Test
    fun nextAtTheEndAndRepeat() {
        start()
        play("ab", 1)
        queue { it.current() == 1 && it.text("hasNext") == "false" }
        doIt("next")
        assertTrue(brain.drain().none { it["sub"]?.jsonPrimitive?.int == 3 })
        doIt("repeat") // all
        queue { it.text("repeat") == "ALL" && it.text("hasNext") == "true" }
        doIt("next")
        queue { it.current() == 0 }
        doIt("repeat") // one
        queue { it.text("repeat") == "ONE" }
        player { it.track() == "a" && it.text("status") == "playing" }
        val loads = engine.loads.size
        engine.finish()
        waitFor("the same song again") { engine.loads.size > loads && engine.loads.last().id == "a" }
    }

    @Test
    fun shuffleThereAndBackMoveAndRemove() {
        start()
        play("abcdef", 2)
        queue { it.current() == 2 }
        doIt("shuffle")
        val shuffled = queue { it.text("shuffled") == "true" }
        assertEquals("c", shuffled.ids().first())
        assertEquals("abcdef".map { it.toString() }.toSet(), shuffled.ids().toSet())
        doIt("shuffle")
        val back = queue { it.text("shuffled") == "false" }
        assertEquals(listOf("a", "b", "c", "d", "e", "f"), back.ids())
        assertEquals(2, back.current())

        val key = back.keyOf("e")
        doIt("queue_move", ""","key":$key,"overKey":${back.keyOf("a")}""")
        val moved = queue { it.ids().first() == "e" }
        assertEquals("a key stays with its song", key, moved.keyOf("e"))
        assertEquals("the playing song stays the playing one", 3, moved.current())
        doIt("queue_move_next", ""","key":$key""")
        queue { it.ids() == listOf("a", "b", "c", "e", "d", "f") }

        doIt("queue_remove", ""","key":${moved.keyOf("c")}""") // the playing one
        val removed = queue { "c" !in it.ids() }
        player { it.track() == "e" && it.text("status") == "playing" }
        doIt("queue_select", ""","key":${removed.keyOf("f")}""")
        player { it.track() == "f" }
        doIt("play_next", ""","tracks":${songs(testTracks("x"))}""")
        queue { it.ids().last() == "x" }
        doIt("add_to_queue", ""","tracks":${songs(testTracks("y"))}""")
        queue { it.ids().takeLast(2) == listOf("x", "y") }
    }

    @Test
    fun sleepTimerAtTheEndOfTheSong() {
        start()
        play("abc")
        player { it.text("status") == "playing" }
        doIt("sleep_in", ""","minutes":30""")
        player { it["sleep"]!!.jsonObject.text("mode") == "counting" }
        doIt("sleep_off")
        player { it["sleep"]!!.jsonObject.text("mode") == "off" }
        doIt("sleep_at_song_end")
        player { it["sleep"]!!.jsonObject.text("mode") == "song_end" }
        engine.finish()
        player { it.track() == "b" && it.text("showsPause") == "false" && it["sleep"]!!.jsonObject.text("mode") == "off" }
    }

    @Test
    fun neverEndingPlayAddsSongs() {
        start(endless = true)
        play("a")
        val longer = queue { it.ids().size > 1 }
        assertEquals("a", longer.ids().first())
        assertNotEquals("a", longer.ids().last())
        assertTrue(api.calls.any { it.startsWith("queue ") })
    }

    @Test
    fun likedDislikedAndProblemsShow() {
        start()
        brain.streams.failures["a"] = app.yumadesktop.stream.StreamResolveException.Reason.entries.first()
        doIt("set", ""","key":"autoSkipNextOnError","value":false""")
        brain.drain()
        play("a")
        val failed = player { it["problem"].toString() != "null" }
        assertEquals("a", failed.track())
        val library = brain.core.app!!.koin.get<Library>()
        library.likes.like(testTracks("a").first())
        player { it.text("liked") == "true" }
        library.dislikes.toggle(testTracks("a").first())
        player { it.text("disliked") == "true" && it.text("liked") == "false" }
    }
}
