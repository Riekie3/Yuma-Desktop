package app.yumadesktop.youtube

import kotlinx.serialization.json.Json
import org.junit.Assert.assertNull
import org.junit.Test
import re.muwmix.yuma.innertube.models.ThumbnailRenderer

class MissingThumbnailsTest {
    private val json = Json { ignoreUnknownKeys = true; explicitNulls = false }

    /** As seen in a live search answer: a picture with no list of sizes must not fail the whole page. */
    @Test
    fun aPictureWithoutAListReadsAsNoPicture() {
        val renderer =
            json.decodeFromString<ThumbnailRenderer>(
                """{"musicThumbnailRenderer":{"thumbnail":{},"thumbnailCrop":null,"thumbnailScale":null}}""",
            )

        assertNull(renderer.musicThumbnailRenderer?.getThumbnailUrl())
    }
}
