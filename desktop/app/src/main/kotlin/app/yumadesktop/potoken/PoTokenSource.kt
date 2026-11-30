/*
 * Yuma Desktop: unofficial desktop port of YumaPlayer.
 * GPL-3.0 License | Contributors: see git history
 *
 * When tokens are used follows upstream (app/src/main/kotlin/moe/rukamori/archivetune/utils/
 * resolver/fetcher/PlaybackMetadataFetcher.kt and the PoToken settings screen @ 525b6cf):
 * signed in, the clients marked `useWebPoTokens` always get them, bound to the visitor data;
 * the "Web Client PO Token" switch adds every client that YouTube checks (web and TV).
 */
package app.yumadesktop.potoken

import app.yumadesktop.account.BrowserInstallException
import app.yumadesktop.account.BrowserRuntime
import app.yumadesktop.platform.Log
import app.yumadesktop.settings.SettingsStore
import app.yumadesktop.settings.UseVisitorDataKey
import app.yumadesktop.settings.WebClientPoTokenEnabledKey
import kotlinx.coroutines.flow.first
import moe.rukamori.archivetune.innertube.PlaybackAuthState
import moe.rukamori.archivetune.innertube.models.YouTubeClient
import okhttp3.OkHttpClient
import java.util.concurrent.atomic.AtomicBoolean

/** Upstream's two switches, both off unless set. */
data class PoTokenSettings(
    val webClientPoTokenEnabled: Boolean = false,
    val useVisitorData: Boolean = false,
)

/** Tokens for one player request, and whether that request is sent without the sign-in cookie. */
data class PoTokenPlan(
    val tokens: PoTokenResult,
    val withoutCookie: Boolean,
)

/** What the stream resolver asks before each player request. */
fun interface PoTokenSource {
    /** Tokens for asking for [videoId] as [client], or null to ask without. */
    suspend fun planFor(
        videoId: String,
        client: YouTubeClient,
        auth: PlaybackAuthState,
    ): PoTokenPlan?
}

/**
 * Whether a request as [client] carries tokens: only clients YouTube checks with them (web and
 * TV); signed in, the ones that use web tokens (YouTube Music's web client), as on Android; with
 * the switch on, all of them, signed in or out.
 */
fun wantsPoToken(
    client: YouTubeClient,
    signedIn: Boolean,
    settings: PoTokenSettings,
): Boolean =
    PlaybackAuthState.needsServiceIntegrity(client) &&
        (settings.webClientPoTokenEnabled || (signedIn && client.useWebPoTokens))

/** Asks [generator] when [wantsPoToken] says so; the binding is the visitor data, as on Android. */
class GeneratorPoTokenSource(
    private val generator: PoTokenGenerator,
    private val settings: suspend () -> PoTokenSettings,
) : PoTokenSource {
    private val toldUnavailable = AtomicBoolean(false)

    override suspend fun planFor(
        videoId: String,
        client: YouTubeClient,
        auth: PlaybackAuthState,
    ): PoTokenPlan? {
        val chosen = settings()
        val signedIn = auth.hasPlaybackLoginContext
        if (!wantsPoToken(client, signedIn, chosen)) return null
        if (!generator.isAvailable) {
            if (toldUnavailable.compareAndSet(false, true)) {
                Log.i(TAG, "No PoTokens: the sign-in browser isn't downloaded (or can't run BotGuard)")
            }
            return null
        }
        val visitorData = auth.visitorData ?: return null
        val tokens = generator.mintToken(videoId, visitorData) ?: return null
        // "Use visitor data": visitor tokens go with signed-out requests (Android asks to
        // remove the cookie; the desktop leaves it off these requests only).
        return PoTokenPlan(tokens, withoutCookie = chosen.useVisitorData && signedIn)
    }

    private companion object {
        const val TAG = "potoken"
    }
}

/** The switches as saved in the settings file. */
suspend fun SettingsStore.poTokenSettings(): PoTokenSettings {
    val preferences = data.first()
    return PoTokenSettings(
        webClientPoTokenEnabled = preferences[WebClientPoTokenEnabledKey] ?: false,
        useVisitorData = preferences[UseVisitorDataKey] ?: false,
    )
}

/** BotGuard pages in the sign-in browser (task 4.1), started only when a token is first needed. */
class BrowserBotGuardFactory(
    private val runtime: BrowserRuntime,
    private val keys: PoTokenKeys,
    private val http: () -> OkHttpClient,
) : BotGuardFactory {
    private val script by lazy { BotGuardEngine.loadPageScript() }

    override val isAvailable: Boolean
        get() = runtime.isInstalled

    override suspend fun create(): BotGuard {
        val botGuardKeys = keys.get()
        try {
            runtime.start()
        } catch (error: BrowserInstallException) {
            // Chromium starts once per run; if it can't, no token can be made until a restart.
            throw BrokenBrowserException("The browser did not start: ${error.message}")
        }
        return BotGuardEngine.start(runtime.newClient(), botGuardKeys, http(), script)
    }
}
