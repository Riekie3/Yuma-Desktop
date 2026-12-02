/*
 * Yuma Desktop: unofficial desktop port of YumaPlayer.
 * GPL-3.0 License | Contributors: see git history
 */
package app.yumadesktop.account

import app.yumadesktop.settings.SettingsStore
import app.yumadesktop.youtube.AccountApi
import app.yumadesktop.youtube.AccountState
import app.yumadesktop.youtube.YouTubeSession
import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import moe.rukamori.archivetune.innertube.YouTube
import moe.rukamori.archivetune.innertube.models.AccountInfo
import moe.rukamori.archivetune.innertube.network.PlaybackAuthState
import okhttp3.OkHttpClient
import org.apache.commons.compress.archivers.tar.TarArchiveEntry
import org.apache.commons.compress.archivers.tar.TarArchiveOutputStream
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayOutputStream
import java.io.File
import java.net.InetSocketAddress
import java.security.MessageDigest
import java.util.Locale
import java.util.zip.GZIPOutputStream

class SignInTest {
    @get:Rule
    val temp = TemporaryFolder()

    private var server: HttpServer? = null

    @After
    fun cleanUp() {
        server?.stop(0)
        YouTube.authState = PlaybackAuthState()
    }

    /** A tiny stand-in for the browser package, served from this PC. */
    private fun servePackage(entries: Map<String, String>): Pair<String, ByteArray> {
        val bytes = ByteArrayOutputStream()
        TarArchiveOutputStream(GZIPOutputStream(bytes)).use { tar ->
            entries.forEach { (name, content) ->
                val data = content.toByteArray()
                tar.putArchiveEntry(TarArchiveEntry(name).apply { size = data.size.toLong() })
                tar.write(data)
                tar.closeArchiveEntry()
            }
        }
        val archive = bytes.toByteArray()
        val http =
            HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
                createContext("/") { exchange ->
                    exchange.sendResponseHeaders(200, archive.size.toLong())
                    exchange.responseBody.use { it.write(archive) }
                }
                start()
            }
        server = http
        return "http://127.0.0.1:${http.address.port}/jbr_jcef-test.tar.gz" to archive
    }

    private fun sha512(bytes: ByteArray) = MessageDigest.getInstance("SHA-512").digest(bytes).joinToString("") { "%02x".format(it) }

    private val goodPackage =
        mapOf(
            "jbr/bin/jcef_helper.exe" to "helper",
            "jbr/bin/libcef.dll" to "cef",
            "jbr/bin/locales/en-US.pak" to "strings",
            "jbr/bin/server/jvm.dll" to "a whole Java runtime",
            "jbr/lib/modules" to "more of it",
            "jbr/lib/fonts/font.ttf" to "font",
            "jbr/legal/notice.txt" to "left out",
        )

    @Test
    fun installsTheCheckedPackageInKcefsLayout() =
        runBlocking {
            val (url, archive) = servePackage(goodPackage)
            val install = File(temp.root, "kcef")
            val runtime =
                BrowserRuntime(install, File(temp.root, "profile"), { OkHttpClient() }, BrowserPackage(url, archive.size.toLong(), sha512(archive), 1))
            assertFalse(runtime.isInstalled)
            var lastDone = 0L
            var unpacked = false
            runtime.install(onDownload = { done, _ -> lastDone = done }, onUnpack = { unpacked = true })

            assertTrue(runtime.isInstalled)
            assertTrue(unpacked)
            assertEquals(archive.size.toLong(), lastDone)
            assertEquals("helper", File(install, "jcef_helper.exe").readText())
            assertTrue(File(install, "libcef.dll").isFile)
            assertTrue(File(install, "locales/en-US.pak").isFile)
            assertTrue(File(install, "fonts/font.ttf").isFile)
            // The unused Java runtime parts and anything outside bin and lib are not unpacked.
            listOf("server", "modules", "legal", "notice.txt", "jbr").forEach { assertFalse(it, File(install, it).exists()) }
            assertFalse(File(temp.root, "kcef-download").exists())
        }

    @Test
    fun refusesADifferentFileAndUnsafePaths() =
        runBlocking {
            val (url, archive) = servePackage(goodPackage)
            val install = File(temp.root, "kcef")
            val wrongSum = BrowserPackage(url, archive.size.toLong(), "0".repeat(128), 1)
            val badDownload = runCatching { BrowserRuntime(install, File(temp.root, "p"), { OkHttpClient() }, wrongSum).install({ _, _ -> }, {}) }
            assertEquals(BrowserInstallException.Reason.BAD_DOWNLOAD, (badDownload.exceptionOrNull() as BrowserInstallException).reason)
            assertFalse(File(install, "install.lock").exists())

            server?.stop(0)
            val (evilUrl, evil) = servePackage(mapOf("jbr/bin/jcef_helper.exe" to "x", "jbr/bin/../../../escaped.txt" to "evil"))
            val unsafe =
                runCatching {
                    BrowserRuntime(install, File(temp.root, "p"), { OkHttpClient() }, BrowserPackage(evilUrl, evil.size.toLong(), sha512(evil), 1))
                        .install({ _, _ -> }, {})
                }
            assertTrue(unsafe.isFailure)
            assertFalse(File(install, "install.lock").exists())
            assertFalse(File(temp.root, "escaped.txt").exists())
        }

    @Test
    fun asksBeforeDownloadingAndSignsInWithAPastedCookie() =
        runBlocking {
            val settings = SettingsStore(File(temp.root, "s.preferences_pb"))
            val api =
                object : AccountApi {
                    override suspend fun dataSyncId() = Result.success("fake-channel")

                    override suspend fun accountInfo() = Result.success(AccountInfo("Test Listener", null, null, null))
                }
            val session = YouTubeSession(settings, Locale.US, AccountStore(File(temp.root, "accounts")), api) { Result.success("visitor") }
            val runtime = BrowserRuntime(File(temp.root, "kcef"), File(temp.root, "profile"), { OkHttpClient() })
            val signIn = SignInController(session, runtime) { error("no browser in this test") }

            signIn.signInWithBrowser()
            val ask = signIn.state.value as SignInController.State.ConfirmDownload
            assertEquals(BrowserRuntime.PINNED.downloadBytes, ask.downloadBytes)
            signIn.cancel()
            assertEquals(SignInController.State.Idle, signIn.state.value)

            signIn.signInWithCookie("SID=only; YSC=x")
            assertEquals(SignInController.State.Failed(SignInProblem.NO_LOGIN_COOKIE), signIn.state.value)
            signIn.cancel()

            signIn.signInWithCookie("Cookie: SAPISID=fake-sapisid; SID=fake-sid")
            // The controller is Idle before it starts too (after the cancel above): wait for the
            // signed-in state itself.
            withTimeout(10_000) { session.accountState.first { it is AccountState.SignedIn } }
            withTimeout(10_000) { signIn.state.first { it == SignInController.State.Idle } }
            val state = session.accountState.value as AccountState.SignedIn
            assertEquals("Test Listener", state.profile.name)
            assertEquals(SignInMethod.PASTED_COOKIE, state.profile.method)
            assertEquals("SAPISID=fake-sapisid; SID=fake-sid", YouTube.authState.cookie)
            signIn.close()
            settings.close()
        }
}
