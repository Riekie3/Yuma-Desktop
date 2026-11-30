/*
 * YumaPlayer (2026) | Modified work by MuwMix
 * ArchiveTune (2026) | Original work by © Rukamori
 * GPL-3.0 License | Contributors: see git history
 *
 * Ported from app/src/main/kotlin/moe/rukamori/archivetune/utils/potoken/BotGuardTokenGenerator.kt
 * @ 525b6cf (the caching, time limits and "broken" rule). Desktop changes: no pre-warm at start
 * (the browser starts only when a token is first needed, rule 5); the page is let go after a few
 * idle minutes instead of when the app goes to the background; the engine comes from a factory
 * so this logic is tested without a browser.
 */
package app.yumadesktop.potoken

import app.yumadesktop.platform.Log
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeout

/** Makes a started [BotGuard]; [isAvailable] is false while the browser isn't downloaded. */
interface BotGuardFactory {
    val isAvailable: Boolean

    suspend fun create(): BotGuard
}

/**
 * Mints PoTokens: a session token bound to the visitor or account ([mintToken]'s `sessionId`),
 * made once per BotGuard, and a player token per video, kept in a small cache. Returns null
 * (and the song is asked for without a token) when the browser isn't there, BotGuard fails or
 * takes too long.
 */
class PoTokenGenerator(
    private val factory: BotGuardFactory,
    private val clock: () -> Long = System::currentTimeMillis,
    private val coldTimeoutMs: Long = COLD_START_TIMEOUT_MS,
    private val warmTimeoutMs: Long = WARM_TIMEOUT_MS,
    private val idleReleaseMs: Long = IDLE_RELEASE_MS,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val mutex = Mutex()
    private var engine: BotGuard? = null
    private var engineSessionId: String? = null
    private var sessionToken: String? = null
    private var idleRelease: Job? = null

    @Volatile
    private var permanentlyBroken = false

    private val playerTokens =
        object : LinkedHashMap<String, String>(16, 0.75f, true) {
            override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, String>) = size > PLAYER_TOKEN_CACHE_SIZE
        }

    /** False when tokens can't be made in this run (no browser, or it can't run BotGuard). */
    val isAvailable: Boolean
        get() = factory.isAvailable && !permanentlyBroken

    /** Whether a started BotGuard is kept right now (it costs memory). */
    val isRunning: Boolean
        get() = engine != null

    suspend fun mintToken(
        videoId: String,
        sessionId: String,
    ): PoTokenResult? {
        if (!isAvailable || sessionId.isBlank()) return null
        idleRelease?.cancel()
        try {
            mutex.withLock {
                if (isReadyFor(sessionId)) {
                    val player = playerTokens[videoId]
                    val session = sessionToken
                    if (player != null && session != null) return PoTokenResult(player, session)
                }
            }
            val cold = mutex.withLock { !isReadyFor(sessionId) }
            val timeout = if (cold) coldTimeoutMs else warmTimeoutMs
            return try {
                withTimeout(timeout) {
                    val started = clock()
                    val result = mint(videoId, sessionId, forceNew = false)
                    mutex.withLock { playerTokens[videoId] = result.playerToken }
                    Log.i(TAG, "$videoId: tokens ready in ${clock() - started} ms (${if (cold) "cold" else "warm"})")
                    result
                }
            } catch (expired: TimeoutCancellationException) {
                Log.w(TAG, "$videoId: no token after $timeout ms, asking without one")
                mutex.withLock { destroyEngine() }
                null
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (broken: BrokenBrowserException) {
                Log.w(TAG, "The browser can't run BotGuard; no tokens in this run: ${broken.message?.take(200)}")
                permanentlyBroken = true
                mutex.withLock { destroyEngine() }
                null
            } catch (error: Exception) {
                Log.w(TAG, "$videoId: token failed: ${error.message?.take(200)}")
                null
            }
        } finally {
            scheduleIdleRelease()
        }
    }

    /** Lets go of the page (frees its memory); the next token starts a new one. */
    suspend fun release() =
        mutex.withLock {
            if (engine != null) Log.i(TAG, "BotGuard page closed")
            destroyEngine()
        }

    /** Forgets every token (sign-in or sign-out). */
    suspend fun invalidateAll() =
        mutex.withLock {
            playerTokens.clear()
            destroyEngine()
        }

    /** At app exit. */
    fun close() {
        scope.cancel()
        engine?.close()
        engine = null
    }

    private suspend fun mint(
        videoId: String,
        sessionId: String,
        forceNew: Boolean,
    ): PoTokenResult {
        val (current, session, isNew) = engineFor(sessionId, forceNew)
        val player =
            try {
                current.mint(videoId)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                if (isNew || error is BrokenBrowserException) throw error
                Log.i(TAG, "Mint failed (${error.message?.take(120)}), trying a new BotGuard")
                return mint(videoId, sessionId, forceNew = true)
            }
        return PoTokenResult(playerToken = player, sessionToken = session)
    }

    private suspend fun engineFor(
        sessionId: String,
        forceNew: Boolean,
    ): Triple<BotGuard, String, Boolean> =
        mutex.withLock {
            val needsNew = forceNew || !isReadyFor(sessionId)
            if (needsNew) {
                destroyEngine()
                playerTokens.clear()
                val created = factory.create()
                val session =
                    try {
                        created.mint(sessionId)
                    } catch (error: Throwable) {
                        created.close()
                        throw error
                    }
                engine = created
                engineSessionId = sessionId
                sessionToken = session
            }
            Triple(requireNotNull(engine), requireNotNull(sessionToken), needsNew)
        }

    private fun isReadyFor(sessionId: String): Boolean {
        val current = engine ?: return false
        return engineSessionId == sessionId && sessionToken != null && clock() < current.expiresAtMs
    }

    private fun destroyEngine() {
        engine?.close()
        engine = null
        engineSessionId = null
        sessionToken = null
    }

    private fun scheduleIdleRelease() {
        idleRelease?.cancel()
        idleRelease =
            scope.launch {
                delay(idleReleaseMs)
                if (engine != null) release()
            }
    }

    private companion object {
        const val TAG = "potoken"

        /** First token: start the browser page and run BotGuard. */
        const val COLD_START_TIMEOUT_MS = 45_000L

        /** Later tokens: only minting. */
        const val WARM_TIMEOUT_MS = 5_000L
        const val PLAYER_TOKEN_CACHE_SIZE = 200

        /** Android lets go when the app goes to the background; the desktop after 5 quiet minutes. */
        const val IDLE_RELEASE_MS = 5 * 60 * 1000L
    }
}
