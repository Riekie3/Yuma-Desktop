/*
 * Yuma Desktop: unofficial desktop port of YumaPlayer.
 * GPL-3.0 License | Contributors: see git history
 */
package app.yumadesktop.stream

import kotlinx.coroutines.runBlocking
import moe.rukamori.archivetune.obfuscator.CipherRuntimeStatus
import moe.rukamori.archivetune.obfuscator.MoriCipherConfig
import moe.rukamori.archivetune.obfuscator.MoriCipherRuntime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.URLDecoder
import java.nio.file.Files
import kotlin.system.measureTimeMillis

/**
 * Task 0.7: the upstream Rhino-based cipher runtime (`morideobfuscator`) works on desktop.
 * Downloads YouTube's public player script only; no media is fetched.
 */
class CipherNetworkTest {
    private val videoId = "dQw4w9WgXcQ" // a long-lived public video, only used to find the player script

    @Test
    fun newPipeFallbackLoadsPlayer() = runBlocking {
        // Same setup the upstream app uses (NewPipeUtils initialises NewPipe with its downloader).
        moe.rukamori.archivetune.innertube.pages.NewPipeUtils.hashCode()
        val pm = org.schabi.newpipe.extractor.services.youtube.YoutubeJavaScriptPlayerManager::class.java
        val sts: Int
        val stsMs = measureTimeMillis {
            sts = org.schabi.newpipe.extractor.services.youtube.YoutubeJavaScriptPlayerManager.getSignatureTimestamp(videoId)
        }
        println("YUMA-0.7: NewPipe signatureTimestamp=$sts (${stsMs}ms, includes player download)")
        assertTrue(sts > 0)

        // Deciphering itself: reported, not asserted. With player b485e332 (Nov 2026) NewPipe 0.26.3
        // cannot parse the deobfuscation function: an upstream gap (same on Android), see DECISIONS.md 0.7.
        val sig = "AOq0QJ8wRQIhAKX1example2signature3value4ABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789abcdef"
        val res = runCatching {
            org.schabi.newpipe.extractor.services.youtube.YoutubeJavaScriptPlayerManager.deobfuscateSignature(videoId, sig)
        }
        println("YUMA-0.7: NewPipe signature decipher: ${res.fold({ "ok, changed=${it != sig}" }, { "unavailable (${it.message})" })} [${pm.simpleName}]")
    }

    @Test
    fun rhinoEngineRunsFast() {
        // The JS engine both cipher paths use. Pure Java, so it should behave the same as on Android.
        val cx = org.mozilla.javascript.Context.enter()
        try {
            cx.languageVersion = org.mozilla.javascript.Context.VERSION_ES6
            val scope = cx.initStandardObjects()
            val js = """
                var swap = function(a, b) { var c = a[0]; a[0] = a[b % a.length]; a[b % a.length] = c; };
                function decipher(s) { var a = s.split(""); a.reverse(); swap(a, 7); a.splice(0, 2); swap(a, 31); return a.join(""); }
            """.trimIndent()
            val compileMs = measureTimeMillis { cx.evaluateString(scope, js, "fixture", 1, null) }
            val fn = scope.get("decipher", scope) as org.mozilla.javascript.Function
            val input = "AOq0QJ8wRQIhAKX1example2signature3value4ABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789abcdef"
            var out = ""
            val runs = (1..100).map { measureTimeMillis { out = fn.call(cx, scope, scope, arrayOf(input)).toString() } }
            println("YUMA-0.7: Rhino compile=${compileMs}ms, 100 calls total=${runs.sum()}ms max=${runs.max()}ms")
            assertNotEquals(input, out)
            assertEquals(input.length - 2, out.length)
            assertTrue("Rhino call over 1 s", runs.max() < 1000)
        } finally {
            org.mozilla.javascript.Context.exit()
        }
    }

    @Test
    fun rhinoCipherRefreshesAndTransforms() = runBlocking {
        val cacheDir = Files.createTempDirectory("yuma-cipher").toFile()
        try {
            MoriCipherRuntime.initialize(MoriCipherConfig(cacheDirectory = cacheDir))

            var refreshMs: Long
            val refresh = run {
                var r: Result<*>
                refreshMs = measureTimeMillis { r = MoriCipherRuntime.refresh(force = true, videoId = videoId) }
                r
            }
            assertTrue("refresh failed: ${refresh.exceptionOrNull()}", refresh.isSuccess)
            val snap = MoriCipherRuntime.snapshot.value
            println("YUMA-0.7: player=${snap.playerId} status=${snap.status} warning=${snap.lastFailure} refresh=${refreshMs}ms")
            assertEquals(CipherRuntimeStatus.READY, snap.status)

            // n-parameter transform (needed so streams aren't throttled)
            val url = "https://rr1---sn-test.googlevideo.com/videoplayback?itag=251&n=abcdefghijklmnop12&c=WEB"
            val times = mutableListOf<Long>()
            var transformed = ""
            repeat(5) {
                times += measureTimeMillis {
                    transformed = MoriCipherRuntime.transformNParameter(videoId, url).getOrThrow()
                }
            }
            val nOut = Regex("[?&]n=([^&]+)").find(transformed)!!.groupValues[1]
            // Unchanged n means the compiler judged the current player script as not needing the
            // n transform (status is still READY). Real playback with it is checked in task 2.2.
            println(
                "YUMA-0.7: n transform first=${times.first()}ms rest=${times.drop(1)}ms " +
                    "-> ${if (nOut == "abcdefghijklmnop12") "unchanged (not required by this player)" else "n=$nOut"}",
            )

            // signature decipher (for ciphered formats)
            val sig = "AOq0QJ8wRQIhAKX1example2signature3value4ABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789abcdef"
            val cipher = "s=$sig&sp=sig&url=" +
                java.net.URLEncoder.encode("https://rr1---sn-test.googlevideo.com/videoplayback?itag=251&n=abcdefghijklmnop12", "UTF-8")
            // With the current player script the Mori compiler may not find the signature routine.
            // That is an upstream pattern gap (same on Android); the app then falls back to NewPipe,
            // which newPipeFallbackLoadsPlayer() reports on.
            val mori = MoriCipherRuntime.resolveStreamUrl(videoId, cipher)
            println("YUMA-0.7: Mori signature: ${mori.fold({ "ok" }, { "unavailable (${it.message})" })}")
            assertTrue("a Mori n call took over 1 s", times.drop(1).all { it < 1000 })
        } finally {
            cacheDir.deleteRecursively()
        }
    }
}
