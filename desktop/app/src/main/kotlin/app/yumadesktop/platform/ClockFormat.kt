/*
 * Yuma Desktop: unofficial desktop port of YumaPlayer.
 * GPL-3.0 License | Contributors: see git history
 */
package app.yumadesktop.platform

import com.sun.jna.Native
import com.sun.jna.WString
import com.sun.jna.win32.StdCallLibrary

private interface Locales : StdCallLibrary {
    fun GetLocaleInfoEx(
        locale: WString?,
        type: Int,
        data: CharArray,
        size: Int,
    ): Int
}

/** LOCALE_SSHORTTIME: the pattern of the taskbar clock, the user's own choice included. */
private const val SHORT_TIME_PATTERN = 0x79

private fun windowsShortTime(): String? =
    try {
        val buffer = CharArray(80)
        val written = Native.load("kernel32", Locales::class.java).GetLocaleInfoEx(null, SHORT_TIME_PATTERN, buffer, buffer.size)
        // The count includes the closing zero.
        if (written > 1) String(buffer, 0, written - 1) else null
    } catch (error: Throwable) {
        Log.w("clock", "Could not read the clock setting: ${error.javaClass.simpleName}")
        null
    }

/** Whether Windows shows the time on a 24-hour clock ("HH:mm" rather than "h:mm tt"). */
fun uses24HourClock(pattern: String? = windowsShortTime()): Boolean = pattern != null && 'H' in pattern
