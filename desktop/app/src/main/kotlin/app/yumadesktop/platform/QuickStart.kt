/*
 * Yuma Desktop: unofficial desktop port of YumaPlayer.
 * GPL-3.0 License | Contributors: see git history
 */
package app.yumadesktop.platform

import com.sun.jna.Library
import com.sun.jna.Native
import com.sun.jna.Pointer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.nio.file.Files
import java.util.concurrent.TimeUnit

/**
 * The quick-start file (task 8.2): a Java class archive that lets the app start about a second
 * sooner, because the ~12,000 classes it needs at start are then read ready-made instead of from
 * its jars.
 *
 * Java 21 only accepts an archive made for the exact folder the app is in, so it cannot ship ready
 * made. The app ships the list of classes it loads at start ([CLASS_LIST], written by the build)
 * and, after its window has shown, builds the archive once in the background: it runs its own
 * launcher again in Java's "dump" mode, which only reads the listed classes and writes the file
 * (about a minute, at low priority, nothing of the app's runs). The launcher's options name the
 * file ([ARCHIVE], in the app's resources folder), so every later start uses it.
 *
 * The installer ships [ARCHIVE] and the marker as empty files. That way Windows Installer owns
 * them and removes them again when the app is uninstalled, whatever they hold by then; Java
 * simply ignores an empty archive.
 *
 * Nothing happens when the app is not the packaged one, the folder cannot be written (an install
 * for all users in Program Files), the archive is already in use, or this version tried before.
 */
class QuickStart(
    /** The app's resources folder (`appesources` inside the install folder). */
    private val folder: File,
    /** The app's own launcher, `Yuma Desktop.exe`. */
    private val launcher: File,
    /** The class list the build shipped. */
    private val classList: File,
    private val version: String,
    /** Whether Java is using a class archive in this run. */
    private val sharing: Boolean = javaUsesArchive(),
) {
    val archive = File(folder, ARCHIVE)
    private val marker = File(folder, MARKER)

    /** Why nothing is to be done, or null when the archive should be built. */
    fun reasonToSkip(): String? =
        when {
            sharing -> "in use"
            !classList.isFile -> "no class list"
            !launcher.isFile -> "no launcher"
            !Files.isWritable(folder.toPath()) -> "folder is read-only"
            marker.isFile && runCatching { marker.readText().trim() }.getOrNull() == version -> "already tried for $version"
            else -> null
        }

    /** Builds the archive if needed. Runs for about a minute; call it off the UI thread. */
    suspend fun buildIfNeeded() =
        withContext(Dispatchers.IO) {
            val skip = reasonToSkip()
            if (skip != null) {
                Log.i(TAG, "Start-up archive: nothing to do ($skip)")
                return@withContext
            }
            // Tried once per version: a failure is not repeated at every start.
            runCatching { marker.writeText(version) }
            // An archive left by an older version: Java refused it, so it may go.
            if (archive.exists() && !archive.delete()) {
                Log.w(TAG, "Start-up archive: the old file could not be removed")
                return@withContext
            }
            val started = System.nanoTime()
            val process =
                try {
                    ProcessBuilder(launcher.absolutePath)
                        .directory(folder)
                        .redirectOutput(ProcessBuilder.Redirect.DISCARD)
                        .redirectError(ProcessBuilder.Redirect.DISCARD)
                        .apply { environment()["JAVA_TOOL_OPTIONS"] = dumpOptions(classList) }
                        .start()
                } catch (error: Exception) {
                    Log.w(TAG, "Start-up archive: could not start the build (${error.javaClass.simpleName})")
                    return@withContext
                }
            lowerPriority(process.pid())
            val finished = process.waitFor(BUILD_LIMIT_MINUTES, TimeUnit.MINUTES)
            if (!finished) process.destroyForcibly()
            val seconds = (System.nanoTime() - started) / 1_000_000_000
            if (finished && process.exitValue() == 0 && archive.length() > 0) {
                Log.i(TAG, "Start-up archive built in $seconds s (${archive.length() / 1_048_576} MB); used from the next start")
            } else {
                archive.delete()
                Log.w(TAG, "Start-up archive could not be built (exit ${if (finished) process.exitValue() else "timeout"}, $seconds s)")
            }
        }

    private interface Kernel32 : Library {
        fun OpenProcess(
            access: Int,
            inherit: Boolean,
            pid: Int,
        ): Pointer?

        fun SetPriorityClass(
            process: Pointer,
            priority: Int,
        ): Boolean

        fun CloseHandle(handle: Pointer): Boolean
    }

    /** "Below normal", so music and the app keep the processor first. */
    private fun lowerPriority(pid: Long) {
        runCatching {
            val kernel = Native.load("kernel32", Kernel32::class.java)
            val handle = kernel.OpenProcess(PROCESS_SET_INFORMATION, false, pid.toInt()) ?: return
            try {
                kernel.SetPriorityClass(handle, BELOW_NORMAL_PRIORITY_CLASS)
            } finally {
                kernel.CloseHandle(handle)
            }
        }
    }

    companion object {
        const val ARCHIVE = "yuma.jsa"
        const val CLASS_LIST = "yuma-classes.lst"
        private const val MARKER = "yuma.jsa.tried"
        private const val TAG = "quickstart"
        private const val BUILD_LIMIT_MINUTES = 10L
        private const val PROCESS_SET_INFORMATION = 0x0200
        private const val BELOW_NORMAL_PRIORITY_CLASS = 0x4000

        /** Java prints "sharing" in its own description when it uses a class archive. */
        fun javaUsesArchive(): Boolean = System.getProperty("java.vm.info")?.contains("sharing") == true

        /**
         * The options of the build run: Java's dump mode with the class list. The archive's name
         * comes from the launcher's own options, the same as at every start. Quoted, as the
         * install folder ("Yuma Desktop") has a space.
         */
        fun dumpOptions(classList: File): String = "-Xshare:dump \"-XX:SharedClassListFile=${classList.absolutePath}\" -Xlog:cds=off"

        /** The packaged app's quick start, or null when this is not the packaged app (a dev run or tests). */
        fun ofThisApp(version: String?): QuickStart? {
            val exe = System.getProperty("jpackage.app-path")?.let(::File) ?: return null
            val resources = System.getProperty("compose.application.resources.dir")?.let(::File) ?: return null
            return QuickStart(resources, exe, File(resources, CLASS_LIST), version ?: return null)
        }
    }
}
