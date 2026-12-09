/*
 * Yuma Desktop: unofficial desktop port of YumaPlayer.
 * GPL-3.0 License | Contributors: see git history
 */
package app.yumadesktop.download

import app.yumadesktop.data.db.entities.LyricsEntity
import app.yumadesktop.library.TestLibrary
import app.yumadesktop.library.savedTrack
import app.yumadesktop.player.Track
import app.yumadesktop.ui.images.createImageLoader
import coil3.PlatformContext
import coil3.request.ImageRequest
import coil3.request.SuccessResult
import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import java.io.File
import java.net.InetAddress
import java.net.InetSocketAddress
import java.util.concurrent.atomic.AtomicInteger
import javax.imageio.ImageIO

/** Task 9.7: the cover and the lyrics are kept with a download. */
class DownloadExtrasTest {
    @get:Rule
    val temp = TemporaryFolder()

    private val asked = AtomicInteger()
    private val picture =
        ByteArrayOutputStream().also { ImageIO.write(BufferedImage(8, 8, BufferedImage.TYPE_INT_RGB), "png", it) }.toByteArray()
    private val server =
        HttpServer.create(InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0).apply {
            createContext("/") { exchange ->
                exchange.use {
                    asked.incrementAndGet()
                    exchange.sendResponseHeaders(200, picture.size.toLong())
                    exchange.responseBody.write(picture)
                }
            }
            start()
        }
    private val saved by lazy { TestLibrary(temp.root) }
    private val covers by lazy { SavedCovers(File(temp.root, "covers"), OkHttpClient()) }
    private val lyricsAsked = mutableListOf<String>()
    private val extras by lazy {
        DownloadExtras(saved.database, covers, { track ->
            lyricsAsked += track.id
            saved.database.replaceLyrics(track.id, "[00:01.00]words", LyricsEntity.Source.REMOTE.value)
        })
    }

    private val address get() = "http://127.0.0.1:${server.address.port}/cover.png"

    private fun song(
        id: String,
        cover: String = address,
    ): Track = savedTrack(id, id).copy(thumbnailUrl = cover)

    @After
    fun tearDown() {
        extras.close()
        saved.close()
        server.stop(0)
    }

    @Test
    fun aDownloadGetsItsCoverAndLyrics() =
        runBlocking {
            extras.fetch(song("one")).join()

            assertNotNull(covers.fileFor(address))
            assertEquals("[00:01.00]words", saved.database.getLyricsById("one")?.lyrics)
        }

    @Test
    fun theSavedCoverIsShownWithoutTheInternet() =
        runBlocking {
            assertTrue(covers.save(address))
            server.stop(0)

            val loader = createImageLoader(File(temp.root, "cache"), OkHttpClient(), first = covers)
            val result = loader.execute(ImageRequest.Builder(PlatformContext.INSTANCE).data(address).build())

            assertTrue("$result", result is SuccessResult)
            loader.shutdown()
        }

    @Test
    fun googlesPicturesAreOneFileInEverySize() =
        runBlocking {
            // A pretend Google picture server: the real address is answered here.
            val client =
                OkHttpClient
                    .Builder()
                    .addInterceptor { chain ->
                        val real = chain.request()
                        chain.proceed(real.newBuilder().url(address).build())
                    }.build()
            val google = SavedCovers(File(temp.root, "google"), client)

            assertTrue(google.save("https://lh3.googleusercontent.com/abc=w60-h60-l90-rj"))

            assertNotNull(google.fileFor("https://lh3.googleusercontent.com/abc=w1200-h1200-l90-rj"))
            assertNull(google.fileFor("https://lh3.googleusercontent.com/other=w60-h60-l90-rj"))
        }

    @Test
    fun withoutTheInternetNothingIsRecorded() =
        runBlocking {
            server.stop(0)

            extras.fetch(song("one")).join()

            assertTrue(lyricsAsked.isEmpty())
            assertNull(saved.database.getLyricsById("one"))
        }

    @Test
    fun theStartCatchesUpAndDropsCoversNobodyNeeds() =
        runBlocking {
            val fixture = DownloadFixture(temp.root, saved)
            fixture.engine.start().join()
            fixture.downloads.download(listOf(song("one")))
            withTimeout(10_000) { fixture.downloads.done.first { "one" in it } }
            val old = "http://127.0.0.1:${server.address.port}/old.png"
            covers.save(old)

            extras.catchUp().join()

            assertNotNull(covers.fileFor(address))
            assertNull(covers.fileFor(old))
            assertEquals(listOf("one"), lyricsAsked)
            fixture.close()
        }
}
