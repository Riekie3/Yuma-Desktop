/*
 * Yuma Desktop: unofficial desktop port of YumaPlayer.
 * GPL-3.0 License | Contributors: see git history
 */
package app.yumadesktop.search

import app.yumadesktop.ui.images.IMAGE_MEMORY_CACHE_BYTES
import app.yumadesktop.ui.images.createImageLoader
import app.yumadesktop.ui.images.resizeThumbnail
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class SearchFormattingTest {
    @get:Rule
    val temp = TemporaryFolder()

    @Test
    fun durations() {
        assertEquals("0:05", formatDuration(5))
        assertEquals("4:46", formatDuration(286))
        assertEquals("1:02:05", formatDuration(3725))
    }

    @Test
    fun googleCoversAreRequestedSmall() {
        assertEquals(
            "https://lh3.googleusercontent.com/abc=w96-h96-l90-rj",
            resizeThumbnail("https://lh3.googleusercontent.com/abc=w60-h60-l90-rj", 96),
        )
        assertEquals(
            "https://yt3.ggpht.com/abc=s96-c-k",
            resizeThumbnail("https://yt3.ggpht.com/abc=s576-c-k", 96),
        )
        val video = "https://i.ytimg.com/vi/xyz/hqdefault.jpg"
        assertEquals(video, resizeThumbnail(video, 96))
    }

    @Test
    fun imageMemoryCacheIsLimitedTo64MB() {
        val loader = createImageLoader(temp.root)
        assertEquals(64L * 1024 * 1024, IMAGE_MEMORY_CACHE_BYTES)
        assertEquals(IMAGE_MEMORY_CACHE_BYTES, loader.memoryCache!!.maxSize)
        loader.shutdown()
    }
}
