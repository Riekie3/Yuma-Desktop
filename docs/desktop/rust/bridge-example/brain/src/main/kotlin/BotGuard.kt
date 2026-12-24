/*
 * Yuma Desktop: unofficial desktop port of YumaPlayer.
 * GPL-3.0 License | Contributors: see git history
 */
package app.yumadesktop.potoken
import okhttp3.OkHttpClient
interface BotGuard { val expiresAtMs: Long; suspend fun mint(identifier: String): String; fun close() }
class BotGuardEngine private constructor() {
    companion object {
        fun loadPageScript() = ""
        suspend fun start(client: Unit, keys: BotGuardKeys, http: OkHttpClient, script: String): BotGuard = TODO()
    }
}
