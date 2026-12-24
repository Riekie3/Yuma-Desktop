/*
 * Yuma Desktop: unofficial desktop port of YumaPlayer.
 * GPL-3.0 License | Contributors: see git history
 */
package app.yumadesktop.potoken
import java.net.URLDecoder
import okhttp3.OkHttpClient
interface BotGuard { val expiresAtMs: Long; suspend fun mint(identifier: String): String; fun close() }
class BotGuardEngine private constructor() {
    companion object {
        // Copied word for word from potoken/BotGuardEngine.kt, so that their tests run here too.
        const val BRIDGE_URL = "https://www.youtube.com/yuma-desktop-bridge?m="

        /**
         * The scripts of the page ported from upstream's assets (resources/potoken/po_token.html),
         * in order, as one script that is run into the empty page.
         */
        fun loadPageScript(): String {
            val html =
                BotGuardEngine::class.java.getResourceAsStream("/potoken/po_token.html")?.use { it.readBytes().decodeToString() }
                    ?: throw PoTokenException("BotGuard page missing from the app")
            return pageScripts(html)
        }

        internal fun pageScripts(html: String): String =
            Regex("<script>(.*?)</script>", RegexOption.DOT_MATCHES_ALL)
                .findAll(html)
                .joinToString("\n;\n") { it.groupValues[1] }
                .ifBlank { throw PoTokenException("No scripts in the BotGuard page") }

        /** The message in a bridge address, or null. */
        internal fun bridgeMessage(url: String): String? =
            url
                .takeIf { it.startsWith(BRIDGE_URL) }
                ?.substring(BRIDGE_URL.length)
                ?.let { runCatching { URLDecoder.decode(it, Charsets.UTF_8) }.getOrNull() }

        suspend fun start(client: Unit, keys: BotGuardKeys, http: OkHttpClient, script: String): BotGuard = TODO()
    }
}
