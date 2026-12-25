/*
 * Yuma Desktop: unofficial desktop port of YumaPlayer.
 * GPL-3.0 License | Contributors: see git history
 */
package app.yumadesktop.brain

import com.sun.jna.Library
import com.sun.jna.Native
import com.sun.jna.Pointer
import com.sun.jna.WString
import com.sun.jna.ptr.IntByReference

private interface Registry : Library {
    fun RegGetValueW(
        key: Pointer,
        subKey: WString,
        value: WString,
        flags: Int,
        type: Pointer?,
        data: IntByReference,
        size: IntByReference,
    ): Int
}

private const val DWORD_ONLY = 0x10

/** Whether Windows asks apps to be dark ("Settings > Personalisation > Colours"). Light if unsure. */
internal fun windowsIsDark(): Boolean =
    runCatching {
        val data = IntByReference(1)
        val result =
            Native.load("advapi32", Registry::class.java).RegGetValueW(
                Pointer.createConstant(0x80000001.toInt().toLong()), // HKEY_CURRENT_USER
                WString("""Software\Microsoft\Windows\CurrentVersion\Themes\Personalize"""),
                WString("AppsUseLightTheme"),
                DWORD_ONLY,
                null,
                data,
                IntByReference(4),
            )
        result == 0 && data.value == 0
    }.getOrDefault(false)
