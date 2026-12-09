/*
 * Yuma Desktop: unofficial desktop port of YumaPlayer.
 * GPL-3.0 License | Contributors: see git history
 */
package app.yumadesktop.player

import com.sun.jna.Library
import com.sun.jna.Native
import com.sun.jna.NativeLibrary
import com.sun.jna.Pointer
import java.io.File

/**
 * The parts of libmpv's C API (`mpv/client.h`) the engine uses, called through JNA.
 * Struct fields are read by offset; offsets are for 64-bit Windows, the only target.
 */
internal interface MpvLibrary : Library {
    fun mpv_create(): Pointer?

    fun mpv_initialize(ctx: Pointer): Int

    fun mpv_terminate_destroy(ctx: Pointer)

    fun mpv_set_option_string(
        ctx: Pointer,
        name: String,
        value: String,
    ): Int

    fun mpv_set_property_string(
        ctx: Pointer,
        name: String,
        value: String,
    ): Int

    fun mpv_get_property_string(
        ctx: Pointer,
        name: String,
    ): Pointer?

    fun mpv_free(data: Pointer)

    /** [args] must end with null. */
    fun mpv_command(
        ctx: Pointer,
        args: Array<String?>,
    ): Int

    fun mpv_observe_property(
        ctx: Pointer,
        replyUserdata: Long,
        name: String,
        format: Int,
    ): Int

    fun mpv_request_log_messages(
        ctx: Pointer,
        minLevel: String,
    ): Int

    fun mpv_wait_event(
        ctx: Pointer,
        timeout: Double,
    ): Pointer

    fun mpv_wakeup(ctx: Pointer)

    fun mpv_error_string(error: Int): String

    companion object {
        const val FORMAT_NONE = 0
        const val FORMAT_FLAG = 3
        const val FORMAT_DOUBLE = 5

        const val EVENT_NONE = 0
        const val EVENT_SHUTDOWN = 1
        const val EVENT_LOG_MESSAGE = 2
        const val EVENT_START_FILE = 6
        const val EVENT_END_FILE = 7
        const val EVENT_FILE_LOADED = 8
        const val EVENT_PROPERTY_CHANGE = 22

        const val END_REASON_EOF = 0
        const val END_REASON_ERROR = 4

        // struct mpv_event { int event_id; int error; uint64_t reply_userdata; void *data; }
        const val EVENT_ID_OFFSET = 0L
        const val EVENT_DATA_OFFSET = 16L

        // struct mpv_event_end_file { int reason; int error; ... }
        const val END_FILE_REASON_OFFSET = 0L
        const val END_FILE_ERROR_OFFSET = 4L

        // struct mpv_event_property { const char *name; mpv_format format; void *data; }
        const val PROPERTY_FORMAT_OFFSET = 8L
        const val PROPERTY_DATA_OFFSET = 16L

        // struct mpv_event_log_message { const char *prefix; const char *level; const char *text; ... }
        const val LOG_PREFIX_OFFSET = 0L
        const val LOG_LEVEL_OFFSET = 8L
        const val LOG_TEXT_OFFSET = 16L

        const val LIBRARY_NAME = "libmpv-2"
        const val DLL_NAME = "$LIBRARY_NAME.dll"

        /**
         * The folder that should hold `libmpv-2.dll`: `-Dyuma.libmpvDir` (tests), else the app's
         * resources folder (packaged app and `gradlew :app:run`). Null means "let Windows search".
         */
        fun folder(): File? =
            (System.getProperty("yuma.libmpvDir") ?: System.getProperty("compose.application.resources.dir"))
                ?.let(::File)

        fun load(): MpvLibrary {
            folder()?.let { NativeLibrary.addSearchPath(LIBRARY_NAME, it.absolutePath) }
            // libmpv takes UTF-8; JNA's own choice on Windows would garble a file path with
            // letters outside the system code page, such as in a user name.
            return Native.load(LIBRARY_NAME, MpvLibrary::class.java, mapOf(Library.OPTION_STRING_ENCODING to "UTF-8"))
        }
    }
}
