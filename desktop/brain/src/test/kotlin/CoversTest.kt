/*
 * Yuma Desktop: unofficial desktop port of YumaPlayer.
 * GPL-3.0 License | Contributors: see git history
 */
package app.yumadesktop.brain

import app.yumadesktop.download.SavedCovers
import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.net.InetSocketAddress
import java.nio.file.Files
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Executors
import java.util.concurrent.Semaphore

/** The pictures of step R1.8, fetched from a pretend server on this computer. */
class CoversTest {
    private val folder = Files.createTempDirectory("yuma-covers").toFile()
    private val asked = CopyOnWriteArrayList<String>()

    /** A request for "/held…" is answered only when a permit is given. */
    private val held = Semaphore(0)
    private val threads = Executors.newCachedThreadPool()
    private val server =
        HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
            executor = threads
            createContext("/") { exchange ->
                val path = exchange.requestURI.path
                asked.add(path)
                if (path.startsWith("/held")) held.acquire()
                val page = path.startsWith("/page")
                exchange.responseHeaders.add("Content-Type", if (page) "text/html" else "image/jpeg")
                runCatching {
                    exchange.sendResponseHeaders(200, 1000)
                    exchange.responseBody.write(ByteArray(1000))
                }
                exchange.close()
            }
            start()
        }
    private val client = OkHttpClient()
    private val saved = SavedCovers(File(folder, "saved"), client)
    private var limit = 1_000_000L
    private val covers = Covers(File(folder, "cache"), saved, client) { limit }

    private fun url(path: String) = "http://127.0.0.1:${server.address.port}/$path"

    private suspend fun until(wanted: () -> Boolean) = withTimeout(10_000) { while (!wanted()) delay(10) }

    @After
    fun end() {
        held.release(100)
        covers.close()
        server.stop(0)
        threads.shutdownNow()
        folder.deleteRecursively()
    }

    @Test
    fun twoRequestsAtOnceMakeOneDownload() =
        runBlocking<Unit> {
            val first = async(Dispatchers.IO) { covers.cover(url("held"), 100) }
            val second = async(Dispatchers.IO) { covers.cover(url("held"), 100) }
            until { asked.isNotEmpty() }
            delay(200)
            held.release(10)
            assertEquals(first.await(), second.await())
            assertEquals(1000, first.await()!!.length())
            assertEquals(1, asked.size)
            covers.cover(url("held"), 100) // from the disk
            assertEquals(1, asked.size)
        }

    @Test
    fun theLimitHoldsAndTheOldestGoesFirst() =
        runBlocking<Unit> {
            limit = 3500
            val files = (1..3).map { covers.cover(url("p$it"), 60)!! }
            files.forEachIndexed { i, file -> file.setLastModified(1_000_000L * (i + 1)) }
            val newest = covers.cover(url("p4"), 60)!!
            assertTrue("used ${covers.used()}", covers.used() <= limit)
            assertTrue(!files[0].exists() && files[2].exists() && newest.exists())
        }

    @Test
    fun sixAtATimeTheNewestFirstAndACancelledOneFreesItsPlace() =
        runBlocking<Unit> {
            val six = (1..6).map { n -> async(Dispatchers.IO) { covers.cover(url("held$n"), 60) } }
            until { asked.size == 6 }
            val older = async(Dispatchers.IO) { covers.cover(url("older"), 60) }
            delay(100)
            val newer = async(Dispatchers.IO) { covers.cover(url("held-newer"), 60) }
            delay(200)
            assertEquals("no seventh download", 6, asked.size)
            six[0].cancelAndJoin()
            until { asked.size == 7 }
            assertEquals("/held-newer", asked[6])
            newer.cancelAndJoin()
            assertTrue(older.await() != null)
            held.release(100)
            six.drop(1).forEach { assertTrue(it.await() != null) }
            assertTrue(File(folder, "cache").list().orEmpty().none { it.endsWith(".tmp") })
        }

    @Test
    fun offlineGivesTheSavedCover() =
        runBlocking<Unit> {
            assertTrue(saved.save(url("kept")))
            server.stop(0)
            assertEquals(saved.fileFor(url("kept")), covers.cover(url("kept"), 60))
            assertNull(covers.cover(url("never"), 60))
        }

    @Test
    fun aBlockPageIsNoPictureAndSizesAreTheUsualOnes() =
        runBlocking<Unit> {
            assertNull(covers.cover(url("page"), 60))
            val google = "https://lh3.googleusercontent.com/made-up=w10-h10-l90-rj"
            for ((px, size) in listOf(1 to 60, 61 to 120, 200 to 226, 300 to 544, 900 to 544)) {
                assertTrue("w$size-h$size" in Covers.address(google, px))
            }
            assertEquals(128L * 1024 * 1024, pictureLimit(128))
            assertEquals(256L * 1024 * 1024, pictureLimit(7))
        }

    @Test
    fun theWindowIsAnsweredAndCanCancel() {
        Harness(File(folder, "data")).use { brain ->
            brain.start()
            brain.call("""{"ask":"cover","req":1,"url":"${url("one")}","px":60}""")
            val path = brain.await { it["re"]?.jsonPrimitive?.int == 1 }["v"]!!.jsonObject["path"]!!.jsonPrimitive.content
            assertEquals(1000, File(path).length())
            brain.call("""{"ask":"cover","req":2,"url":"${url("held")}","px":60}""")
            brain.call("""{"do":"cover_cancel","req":2}""")
            assertEquals("CANCELLED", brain.await { it["re"]?.jsonPrimitive?.int == 2 }["error"]!!.jsonPrimitive.content)
            brain.call("""{"watch":"storage","sub":3}""")
            brain.await { it["sub"]?.jsonPrimitive?.int == 3 && it["v"]!!.jsonObject["pictureBytes"]!!.jsonPrimitive.int == 1000 }
            brain.call("""{"do":"clear_pictures"}""")
            brain.await { it["sub"]?.jsonPrimitive?.int == 3 && it["v"]!!.jsonObject["pictureBytes"]!!.jsonPrimitive.int == 0 }
        }
    }
}
