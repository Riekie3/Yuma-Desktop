/*
 * Yuma Desktop: unofficial desktop port of YumaPlayer.
 * GPL-3.0 License | Contributors: see git history
 */
package app.yumadesktop.account

import app.yumadesktop.platform.Log
import dev.datlag.kcef.KCEF
import dev.datlag.kcef.KCEFBuilder
import dev.datlag.kcef.KCEFClient
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import org.apache.commons.compress.archivers.tar.TarArchiveInputStream
import org.cef.network.CefCookieManager
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.security.MessageDigest
import java.util.Collections
import java.util.zip.GZIPInputStream
import kotlin.coroutines.coroutineContext

/** One exact build of the browser, so what is downloaded is always what was checked. */
data class BrowserPackage(
    val url: String,
    val downloadBytes: Long,
    val sha512: String,
    /** About how much it takes on disk once unpacked (shown before downloading). */
    val installedBytes: Long,
)

class BrowserInstallException(
    val reason: Reason,
    message: String,
    cause: Throwable? = null,
) : Exception(message, cause) {
    enum class Reason { NO_SPACE, NETWORK, BAD_DOWNLOAD, START_FAILED, RESTART_NEEDED }
}

/**
 * The built-in browser for signing in (task 4.1) and PoTokens (task 4.2): Chromium through KCEF,
 * downloaded the first time it is needed so the installer stays small. It goes to
 * [installDir] (`%APPDATA%\YumaDesktop\kcef`). Once started it stays until the app closes:
 * Chromium can't be started twice in one run.
 *
 * Its own sign-ins live in [profileDir], which is emptied at every start and close, and the
 * cookies are deleted after each sign-in ([clearCookies]): the app keeps only its own encrypted
 * copy of the YouTube cookie.
 */
class BrowserRuntime(
    private val installDir: File,
    private val profileDir: File,
    private val http: () -> OkHttpClient,
    val pkg: BrowserPackage = PINNED,
) {
    private val mutex = Mutex()

    @Volatile
    private var started = false

    val isInstalled: Boolean
        get() = File(installDir, INSTALL_LOCK).isFile

    /**
     * Downloads, checks and unpacks [pkg]. [onDownload] gets the bytes done so far and the total;
     * [onUnpack] is called once the download is checked. Can be cancelled at any point; what was
     * half done is removed.
     */
    suspend fun install(
        onDownload: (done: Long, total: Long) -> Unit,
        onUnpack: () -> Unit,
    ) = mutex.withLock {
        withContext(Dispatchers.IO) {
            if (isInstalled) return@withContext
            val downloadDir = File(installDir.parentFile, "kcef-download").apply { mkdirs() }
            val free = downloadDir.usableSpace
            val needed = pkg.downloadBytes + pkg.installedBytes
            if (free in 1 until needed) {
                throw BrowserInstallException(
                    BrowserInstallException.Reason.NO_SPACE,
                    "Not enough free space: ${needed / MB} MB needed, ${free / MB} MB free",
                )
            }
            val archive = File(downloadDir, pkg.url.substringAfterLast('/') + ".part")
            try {
                download(archive, onDownload)
                onUnpack()
                unpack(archive)
            } finally {
                archive.delete()
                downloadDir.delete()
            }
        }
    }

    private suspend fun download(
        target: File,
        onDownload: (Long, Long) -> Unit,
    ) {
        Log.i(TAG, "Downloading the sign-in browser (${pkg.downloadBytes / MB} MB)")
        val started = System.nanoTime()
        val digest = MessageDigest.getInstance("SHA-512")
        val request = Request.Builder().url(pkg.url).build()
        try {
            http().newCall(request).execute().use { response ->
                if (!response.isSuccessful) throw IOException("Server answered ${response.code}")
                val body = response.body ?: throw IOException("Empty answer")
                val total = body.contentLength().takeIf { it > 0 } ?: pkg.downloadBytes
                var done = 0L
                var reported = 0L
                body.byteStream().use { input ->
                    target.outputStream().buffered(1 shl 16).use { output ->
                        val buffer = ByteArray(1 shl 16)
                        while (true) {
                            coroutineContext.ensureActive()
                            val read = input.read(buffer)
                            if (read < 0) break
                            output.write(buffer, 0, read)
                            digest.update(buffer, 0, read)
                            done += read
                            if (done - reported >= REPORT_EVERY_BYTES || done == total) {
                                reported = done
                                onDownload(done, total)
                            }
                        }
                    }
                }
                onDownload(done, total)
            }
        } catch (error: IOException) {
            throw BrowserInstallException(BrowserInstallException.Reason.NETWORK, "Download failed: ${error.message}", error)
        }
        val actual = digest.digest().joinToString("") { "%02x".format(it) }
        if (actual != pkg.sha512) {
            throw BrowserInstallException(
                BrowserInstallException.Reason.BAD_DOWNLOAD,
                "The download is not the expected file (checksum differs); nothing was installed",
            )
        }
        Log.i(TAG, "Download checked in ${(System.nanoTime() - started) / 1_000_000_000} s")
    }

    /**
     * Unpacks the checked archive into the layout KCEF's own installer makes (the contents of
     * the runtime's `bin` and `lib` folders side by side), then marks it installed.
     */
    private suspend fun unpack(archive: File) {
        installDir.deleteRecursively()
        if (!installDir.mkdirs()) throw IOException("Could not create folder: $installDir")
        try {
            unpackTarGz(archive, installDir)
            if (!File(installDir, HELPER).isFile) throw IOException("$HELPER is missing from the download")
            File(installDir, INSTALL_LOCK).writeText("${pkg.url}\n")
            Log.i(TAG, "Sign-in browser installed (${installDir.walkTopDown().filter { it.isFile }.sumOf { it.length() } / MB} MB)")
        } catch (error: Throwable) {
            installDir.deleteRecursively()
            throw error
        }
    }

    private suspend fun unpackTarGz(
        archive: File,
        target: File,
    ) {
        val root = target.canonicalFile.toPath()
        TarArchiveInputStream(GZIPInputStream(archive.inputStream(), 1 shl 16)).use { tar ->
            while (true) {
                val entry = tar.nextEntry ?: break
                coroutineContext.ensureActive()
                // "<top folder>/bin/x" -> "x"; everything outside bin and lib is left out.
                val parts = entry.name.replace('\\', '/').split('/').filter { it.isNotEmpty() }
                if (parts.size < 3 || parts[1] !in UNPACKED_FOLDERS) continue
                val inside = parts.drop(2)
                // A whole Java runtime comes with Chromium; the app has its own, so its biggest
                // parts are left out.
                if (inside.first() in LEFT_OUT) continue
                val out = File(target, inside.joinToString(File.separator)).canonicalFile
                if (!out.toPath().startsWith(root)) throw IOException("Unsafe path in the download")
                when {
                    entry.isDirectory -> out.mkdirs()
                    entry.isFile && !out.exists() -> {
                        out.parentFile.mkdirs()
                        Files.copy(tar, out.toPath())
                    }
                }
            }
        }
    }

    /** Starts Chromium (installed first). Quick after the first time in a run. */
    suspend fun start() =
        mutex.withLock {
            if (started) return@withLock
            check(isInstalled) { "The sign-in browser is not installed" }
            withContext(Dispatchers.IO) {
                profileDir.deleteRecursively()
                profileDir.mkdirs()
                val restart = CompletableDeferred<Boolean>()
                // Chromium finishes its own start-up after init returns; its cookie store and
                // pages cannot be used before this fires (found in the 8.6 sign-in check, when
                // the faster start-up of 8.2 made the gap show).
                val initialized = CompletableDeferred<Unit>()
                var failure: Throwable? = null
                KCEF.init(
                    builder = {
                        installDir(installDir)
                        // Never used (the folder is installed already); pinned all the same.
                        download { custom(pkg.url) }
                        progress { onInitialized { initialized.complete(Unit) } }
                        settings {
                            cachePath = profileDir.absolutePath
                            persistSessionCookies = false
                            // Hidden pages (the PoToken BotGuard page, task 4.2) draw off-screen.
                            windowlessRenderingEnabled = true
                            logSeverity = KCEFBuilder.Settings.LogSeverity.Disable
                            // Otherwise KCEF looks next to the running Java, not in its folder (task 0.8).
                            browserSubProcessPath = File(installDir, HELPER).absolutePath
                            resourcesDirPath = installDir.absolutePath
                            localesDirPath = File(installDir, "locales").absolutePath
                        }
                    },
                    onError = { error ->
                        failure = error
                        restart.complete(false)
                    },
                    onRestartRequired = { restart.complete(true) },
                )
                if (restart.isCompleted && restart.getCompleted()) {
                    throw BrowserInstallException(BrowserInstallException.Reason.RESTART_NEEDED, "Restart the app to finish")
                }
                failure?.let { throw BrowserInstallException(BrowserInstallException.Reason.START_FAILED, "Browser did not start", it) }
                if (withTimeoutOrNull(INIT_WAIT_MS) { initialized.await() } == null) {
                    throw BrowserInstallException(BrowserInstallException.Reason.START_FAILED, "Browser did not finish starting")
                }
                started = true
                Log.i(TAG, "Sign-in browser started")
            }
        }

    suspend fun newClient(): KCEFClient = KCEF.newClient()

    /** Every cookie the YouTube addresses get, as one header; null if none. */
    suspend fun youTubeCookie(currentUrl: String?): String? =
        mergeYouTubeCookies(youTubeCookieUrls(currentUrl).map { cookiesFor(it) })

    /** Every cookie [url] gets, as one header; null if none (the Spotify sign-in, task 4.6). */
    suspend fun cookiesAt(url: String): String? = cookiesFor(url)

    private suspend fun cookiesFor(url: String): String? {
        val parts = Collections.synchronizedList(mutableListOf<String>())
        val done = CompletableDeferred<Unit>()
        val visiting =
            CefCookieManager.getGlobalManager().visitUrlCookies(url, true) { cookie, count, total, _ ->
                parts += "${cookie.name}=${cookie.value}"
                if (count >= total - 1) done.complete(Unit)
                true
            }
        if (!visiting) return null
        // Nothing is called back when there are no cookies at all.
        withTimeoutOrNull(COOKIE_WAIT_MS) { done.await() }
        return synchronized(parts) { parts.joinToString("; ") }.ifEmpty { null }
    }

    /** Deletes every cookie the browser holds (after a sign-in, or when signing out). */
    suspend fun clearCookies() {
        if (!started) return
        withContext(Dispatchers.IO) {
            val manager = CefCookieManager.getGlobalManager()
            manager.deleteCookies("", "")
            manager.flushStore(null)
        }
    }

    /** A profile left by a run that ended badly; nothing in it is needed. */
    suspend fun removeLeftovers() =
        mutex.withLock {
            if (!started && profileDir.exists()) withContext(Dispatchers.IO) { profileDir.deleteRecursively() }
        }

    /** At app exit: stops Chromium and empties its profile. */
    fun close() {
        if (started) {
            runCatching { KCEF.disposeBlocking() }.onFailure { Log.w(TAG, "Browser did not close cleanly", it) }
            started = false
        }
        // Chromium keeps some of these files open until the app has ended; what is left
        // (without cookies, see clearCookies) goes at the next start (removeLeftovers).
        if (profileDir.exists() && !profileDir.deleteRecursively()) {
            Log.i(TAG, "Browser profile is removed at the next start")
        }
    }

    companion object {
        private const val TAG = "browser"
        private const val MB = 1024L * 1024
        private const val INSTALL_LOCK = "install.lock" // KCEF's own "installed" mark
        private const val HELPER = "jcef_helper.exe"
        private const val REPORT_EVERY_BYTES = 512L * 1024
        private const val COOKIE_WAIT_MS = 1_500L

        /** How long Chromium may take to finish starting after it was started. */
        private const val INIT_WAIT_MS = 30_000L
        private val UNPACKED_FOLDERS = setOf("bin", "lib")
        private val LEFT_OUT = setOf("modules", "server")

        /**
         * JetBrains Runtime 25.0.5.1 b508.47 with JCEF (Chromium 147), runtime-only package:
         * 281 MB instead of the 605 MB developer kit KCEF would pick. Checksum from the release's
         * `.sha512` file on cache-redirector.jetbrains.com.
         */
        val PINNED =
            BrowserPackage(
                url = "https://cache-redirector.jetbrains.com/intellij-jbr/jbr_jcef-25.0.5.1-windows-x64-b508.47.tar.gz",
                downloadBytes = 281_437_790,
                sha512 =
                    "376c70b243820eff6e680823a5fe8315d4785320791ff1678038d6e280f3106f" +
                        "54c184d64410c52daa7a3b7f5ad14e53e27a757893310ac38866d7a26b333039",
                installedBytes = 420L * 1024 * 1024, // 415 MB measured
            )
    }
}
