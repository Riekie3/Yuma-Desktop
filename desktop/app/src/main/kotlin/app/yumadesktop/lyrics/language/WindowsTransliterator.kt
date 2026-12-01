/*
 * Yuma Desktop: unofficial desktop port of YumaPlayer.
 * GPL-3.0 License | Contributors: see git history
 */
package app.yumadesktop.lyrics.language

import app.yumadesktop.platform.Log
import com.sun.jna.Library
import com.sun.jna.Native
import com.sun.jna.Pointer
import com.sun.jna.ptr.IntByReference
import java.io.File

private const val TAG = "lyrics"

/**
 * Writes other scripts in Latin letters, with the text library that is part of Windows (`icu.dll`,
 * Windows 10 of 2019 and later). Android has the same library built in, so nothing is added to the
 * app for it. Where it is missing, [toLatin] answers null.
 */
object WindowsTransliterator {
    private const val RULES = "Any-Latin; Latin-ASCII"
    private const val FORWARD = 0
    private const val BUFFER_TOO_SMALL = 15

    /** The C functions used; the names are ICU's. UChar is 16 bits, as `wchar_t` on Windows. */
    @Suppress("FunctionName", "ktlint:standard:function-naming")
    internal interface Icu : Library {
        fun utrans_openU(
            id: CharArray,
            idLength: Int,
            direction: Int,
            rules: Pointer?,
            rulesLength: Int,
            parseError: Pointer?,
            status: IntByReference,
        ): Pointer?

        fun utrans_transUChars(
            transliterator: Pointer,
            text: CharArray,
            textLength: IntByReference,
            textCapacity: Int,
            start: Int,
            limit: IntByReference,
            status: IntByReference,
        )
    }

    private class Opened(
        val icu: Icu,
        val transliterator: Pointer,
    )

    /** Opened at the first use and kept; null where this computer cannot do it. */
    private val opened: Opened? by lazy {
        try {
            // The full path: a file of that name next to the app must not be loaded instead.
            val library = File(System.getenv("SystemRoot") ?: "C:\\Windows", "System32\\icu.dll")
            val icu = Native.load(library.absolutePath, Icu::class.java)
            val status = IntByReference(0)
            val transliterator = icu.utrans_openU(RULES.toCharArray(), RULES.length, FORWARD, null, 0, null, status)
            if (transliterator == null || status.value > 0) error("ICU error ${status.value}")
            Opened(icu, transliterator)
        } catch (e: Throwable) {
            // UnsatisfiedLinkError is not an Exception.
            Log.w(TAG, "Windows cannot write other scripts in Latin letters here (${e.javaClass.simpleName})")
            null
        }
    }

    /** [text] in Latin letters, or null if that is not possible. */
    fun toLatin(text: String): String? {
        if (text.isEmpty()) return text
        val library = opened ?: return null
        // One transliterator must not be used by two threads at once.
        synchronized(this) {
            var capacity = text.length * 8 + 32
            repeat(2) {
                val buffer = CharArray(capacity)
                text.toCharArray(buffer)
                val length = IntByReference(text.length)
                val status = IntByReference(0)
                library.icu.utrans_transUChars(
                    library.transliterator,
                    buffer,
                    length,
                    capacity,
                    0,
                    IntByReference(text.length),
                    status,
                )
                if (status.value <= 0) return String(buffer, 0, length.value.coerceIn(0, capacity))
                if (status.value != BUFFER_TOO_SMALL) return null
                capacity = maxOf(length.value + 32, capacity * 2)
            }
            return null
        }
    }
}
