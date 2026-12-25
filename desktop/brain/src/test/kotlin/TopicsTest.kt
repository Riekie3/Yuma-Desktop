/*
 * Yuma Desktop: unofficial desktop port of YumaPlayer.
 * GPL-3.0 License | Contributors: see git history
 */
package app.yumadesktop.brain

import app.yumadesktop.player.waitFor
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class TopicsTest {
    @get:Rule
    val temp = TemporaryFolder()

    private fun JsonObject.sub() = this["sub"]?.jsonPrimitive?.int

    private fun JsonObject.field(name: String) = this["v"]!!.jsonObject[name]!!.jsonPrimitive.content

    @Test
    fun watchingAndUnwatchingAHundredTimesLeavesNoCollector() {
        Harness(temp.newFolder("data")).use { harness ->
            harness.start()
            val topics = harness.core.topics!!
            repeat(100) {
                harness.call("""{"watch":"echo","sub":$it}""")
                harness.call("""{"watch":"settings","sub":${1000 + it}}""")
            }
            waitFor("200 collectors") { topics.collectors.get() == 200 }
            repeat(100) {
                harness.call("""{"unwatch":$it}""")
                harness.call("""{"unwatch":${1000 + it}}""")
            }
            waitFor("no collector") { topics.collectors.get() == 0 }
        }
    }

    @Test
    fun quickChangesAreJoinedAndTheLastOneArrives() {
        Harness(temp.newFolder("data")).use { harness ->
            harness.start()
            harness.call("""{"watch":"clock","sub":5,"everyMs":2,"count":200}""")
            val seen = mutableListOf<Int>()
            while (seen.lastOrNull() != 200) seen += harness.await { it.sub() == 5 }.field("n").toInt()
            assertTrue("200 numbers came as ${seen.size} messages", seen.size < 60)
            assertEquals(seen.sorted(), seen)
        }
    }

    @Test
    fun aWrongMessageLeavesTheBrainWorking() {
        Harness(temp.newFolder("data")).use { harness ->
            harness.start()
            for (bad in listOf("not json", """{"do":"nonsense"}""", """{"watch":"echo"}""", """{"unwatch":"x"}""", """{"do":"test_fail"}""", "[1]")) {
                harness.call(bad)
            }
            harness.call("""{"ask":"test_fail","req":4}""")
            assertEquals("UNKNOWN", harness.await { "re" in it }["error"]!!.jsonPrimitive.content)
            harness.call("""{"ask":"echo","req":5,"text":"still here"}""")
            assertEquals("still here", harness.await { "re" in it }.field("text"))
        }
    }

    @Test
    fun aNeedIsAnsweredByAReply() {
        Harness(temp.newFolder("data")).use { harness ->
            harness.start()
            harness.call("""{"watch":"echo","sub":1}""")
            harness.call("""{"do":"test_need","text":"please"}""")
            val need = harness.await { "need" in it }
            assertEquals("please", need.field("text"))
            harness.call("""{"do":"reply","req":${need["req"]},"v":{"text":"done"}}""")
            harness.await { it.sub() == 1 && it.field("text") == "done" }
            harness.call("""{"do":"reply","req":999,"v":{}}""") // too late or unknown: dropped
        }
    }
}
