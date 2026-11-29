/*
 * YumaPlayer (2026) | Modified work by MuwMix
 * ArchiveTune (2026) | Original work by © Rukamori
 * GPL-3.0 License | Contributors: see git history
 *
 * Ported from app/src/main/kotlin/moe/rukamori/archivetune/utils/StreamClientUtils.kt @ 525b6cf
 */
package app.yumadesktop.stream

import moe.rukamori.archivetune.innertube.models.YouTubeClient
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import java.util.Locale

/**
 * YouTube's media servers check that a stream is fetched by the same kind of app that asked for
 * it. The URL says which (`c` and `cver`); this picks the matching User-Agent, Origin and Referer.
 */
object StreamRequestHeaders {
    fun forUrl(url: String): Map<String, String> {
        val parsed = url.toHttpUrlOrNull()
        val client = clientFor(parsed?.queryParameter("c").orEmpty(), parsed?.queryParameter("cver").orEmpty())
        return buildMap {
            put("User-Agent", client.userAgent)
            when {
                isTv(client) -> {
                    put("Origin", YouTubeClient.ORIGIN_YOUTUBE)
                    put("Referer", YouTubeClient.REFERER_YOUTUBE_TV)
                }
                isWebMusic(client) -> {
                    put("Origin", YouTubeClient.ORIGIN_YOUTUBE_MUSIC)
                    put("Referer", YouTubeClient.REFERER_YOUTUBE_MUSIC)
                }
            }
        }
    }

    /** Sets `cver` in a stream URL to the client version that was really used (avoids 403s). */
    fun patchClientVersion(
        url: String,
        clientVersion: String,
    ): String = if (!url.contains("cver=")) url else url.replace(Regex("cver=[^&]+"), "cver=$clientVersion")

    fun clientKey(client: YouTubeClient): String = "${client.clientName}@${client.clientVersion}".uppercase(Locale.US)

    internal fun clientFor(
        name: String,
        version: String,
    ): YouTubeClient {
        val clientName = name.trim().uppercase(Locale.US)
        return when {
            clientName == "WEB_REMIX" -> YouTubeClient.WEB_REMIX
            clientName == "WEB" -> YouTubeClient.WEB
            clientName == "WEB_CREATOR" -> YouTubeClient.WEB_CREATOR
            clientName == "MWEB" -> YouTubeClient.MWEB
            clientName == "WEB_EMBEDDED_PLAYER" || clientName == "WEB_EMBEDDED" -> YouTubeClient.WEB_EMBEDDED
            clientName == "TVHTML5" -> YouTubeClient.TVHTML5
            clientName == "TVHTML5_SIMPLY_EMBEDDED_PLAYER" || clientName == "TVHTML5_SIMPLY" ->
                YouTubeClient.TVHTML5_SIMPLY_EMBEDDED_PLAYER
            clientName == "IOS_MUSIC" -> YouTubeClient.IOS_MUSIC
            clientName.startsWith("IOS") ->
                if (version == YouTubeClient.IPADOS.clientVersion) YouTubeClient.IPADOS else YouTubeClient.IOS
            clientName == "ANDROID_MUSIC" -> YouTubeClient.ANDROID_MUSIC
            clientName == "ANDROID_TESTSUITE" -> YouTubeClient.ANDROID_TESTSUITE
            clientName == "ANDROID_UNPLUGGED" -> YouTubeClient.ANDROID_UNPLUGGED
            clientName.startsWith("ANDROID_CREATOR") -> YouTubeClient.ANDROID_CREATOR
            clientName.startsWith("ANDROID_VR") ->
                when (version) {
                    YouTubeClient.ANDROID_VR_1_61_48.clientVersion -> YouTubeClient.ANDROID_VR_1_61_48
                    YouTubeClient.ANDROID_VR_1_43_32.clientVersion -> YouTubeClient.ANDROID_VR_1_43_32
                    else -> YouTubeClient.ANDROID_VR_NO_AUTH
                }
            clientName.startsWith("ANDROID") -> YouTubeClient.MOBILE
            clientName.startsWith("VISIONOS") -> YouTubeClient.VISIONOS
            else -> YouTubeClient.ANDROID_VR_NO_AUTH
        }
    }

    private fun isTv(client: YouTubeClient) =
        client.clientName.uppercase(Locale.US) in setOf("TVHTML5", "TVHTML5_SIMPLY_EMBEDDED_PLAYER", "TVHTML5_SIMPLY")

    private fun isWebMusic(client: YouTubeClient) =
        client.clientName.uppercase(Locale.US) in setOf("WEB", "WEB_REMIX", "WEB_CREATOR", "MWEB", "WEB_EMBEDDED_PLAYER")
}
