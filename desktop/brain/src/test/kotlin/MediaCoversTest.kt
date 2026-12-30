/*
 * Yuma Desktop: unofficial desktop port of YumaPlayer.
 * GPL-3.0 License | Contributors: see git history
 */
package app.yumadesktop.brain

import app.yumadesktop.media.MediaInfo
import app.yumadesktop.media.MediaStatus
import app.yumadesktop.media.SystemMediaControls
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.net.HttpURLConnection
import java.net.URI

class MediaCoversTest {
    @get:Rule val folder = TemporaryFolder()

    private val png = byteArrayOf(0x89.toByte(), 'P'.code.toByte(), 'N'.code.toByte(), 'G'.code.toByte(), 1, 2, 3)
    private val asked = mutableListOf<String>()
    private var file: File? = null
    private val server =
        CoverServer { url ->
            asked += url
            file
        }

    @After
    fun tearDown() = server.close()

    private fun get(address: String): HttpURLConnection = URI(address).toURL().openConnection() as HttpURLConnection

    @Test
    fun handsOutThePictureOfAnAddressOnThisComputerOnly() {
        file = folder.newFile("cover").apply { writeBytes(png) }
        val address = server.address("https://example.invalid/a")!!
        assertTrue(address, address.startsWith("http://127.0.0.1:"))
        val answer = get(address)
        assertEquals(200, answer.responseCode)
        assertEquals("image/png", answer.contentType)
        assertArrayEquals(png, answer.inputStream.readBytes())
        assertEquals(listOf("https://example.invalid/a"), asked)
        assertEquals("the same picture keeps its address", address, server.address("https://example.invalid/a"))
        assertNotEquals(address, server.address("https://example.invalid/b"))
    }

    @Test
    fun anUnknownNameOrAMissingPictureIsNotFound() {
        val address = server.address("https://example.invalid/a")!!
        assertEquals(404, get(address).responseCode) // no file
        assertEquals(404, get(address.substringBeforeLast('/') + "/nothing").responseCode)
    }

    @Test
    fun windowsGetsTheAddressAndClosingClosesBoth() {
        val shown = mutableListOf<MediaInfo>()
        var closed = false
        val controls =
            CoveredControls(
                object : SystemMediaControls {
                    override fun update(info: MediaInfo) {
                        shown += info
                    }

                    override fun close() {
                        closed = true
                    }
                },
                server,
            )
        controls.update(MediaInfo("Title", "Artist", "https://example.invalid/a", MediaStatus.PLAYING))
        controls.update(MediaInfo("Other", "Artist", null, MediaStatus.PAUSED))
        assertTrue(shown[0].thumbnailUrl!!.startsWith("http://127.0.0.1:"))
        assertEquals("Title", shown[0].title)
        assertNull(shown[1].thumbnailUrl)
        controls.close()
        assertTrue(closed)
        assertNull("nothing is offered after closing", server.address("https://example.invalid/a"))
    }
}
