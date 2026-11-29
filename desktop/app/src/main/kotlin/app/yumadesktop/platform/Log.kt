/*
 * Yuma Desktop: unofficial desktop port of YumaPlayer.
 * GPL-3.0 License | Contributors: see git history
 */
package app.yumadesktop.platform

import java.io.File
import java.io.PrintWriter
import java.io.StringWriter
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/**
 * Appends lines to `<dir>/yuma.log` on a background thread (never on the UI thread).
 * When the file would grow past [maxBytes] it is renamed to `yuma.log.1` (replacing the old one).
 */
class RotatingFileLog(
    private val dir: File,
    private val maxBytes: Long = 5L * 1024 * 1024,
) {
    val file = File(dir, "yuma.log")
    private val backup = File(dir, "yuma.log.1")
    private val executor =
        Executors.newSingleThreadExecutor { task -> Thread(task, "yuma-log").apply { isDaemon = true } }

    fun write(line: String) {
        if (executor.isShutdown) return
        executor.execute {
            runCatching {
                val bytes = (line + System.lineSeparator()).toByteArray(Charsets.UTF_8)
                dir.mkdirs()
                if (file.length() > 0 && file.length() + bytes.size > maxBytes) rotate()
                file.appendBytes(bytes)
            }.onFailure { System.err.println("Log write failed: $it") }
        }
    }

    private fun rotate() {
        backup.delete()
        if (!file.renameTo(backup)) file.writeBytes(ByteArray(0))
    }

    /** Blocks until everything queued so far is on disk. */
    fun flush() {
        if (!executor.isShutdown) executor.submit {}.get(5, TimeUnit.SECONDS)
    }

    fun close() {
        executor.shutdown()
        executor.awaitTermination(5, TimeUnit.SECONDS)
    }
}

/**
 * App-wide logger. Never pass cookies, tokens or passwords to it.
 */
object Log {
    private val timeFormat = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss.SSS")

    @Volatile
    private var sink: RotatingFileLog? = null

    fun install(log: RotatingFileLog) {
        sink = log
    }

    fun d(tag: String, message: String) = emit("DEBUG", tag, message, null)
    fun i(tag: String, message: String) = emit("INFO", tag, message, null)
    fun w(tag: String, message: String, error: Throwable? = null) = emit("WARN", tag, message, error)
    fun e(tag: String, message: String, error: Throwable? = null) = emit("ERROR", tag, message, error)

    fun flush() {
        sink?.flush()
    }

    fun close() {
        sink?.close()
        sink = null
    }

    private fun emit(level: String, tag: String, message: String, error: Throwable?) {
        val line =
            buildString {
                append(LocalDateTime.now().format(timeFormat))
                append(' ').append(level).append(" [").append(tag).append("] ").append(message)
                if (error != null) {
                    val trace = StringWriter().also { error.printStackTrace(PrintWriter(it)) }
                    append(System.lineSeparator()).append(trace.toString().trimEnd())
                }
            }
        println(line)
        sink?.write(line)
    }
}
