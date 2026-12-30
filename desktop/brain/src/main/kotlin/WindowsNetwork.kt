/*
 * Yuma Desktop: unofficial desktop port of YumaPlayer.
 * GPL-3.0 License | Contributors: see git history
 */
package app.yumadesktop.brain

import com.sun.jna.Library
import com.sun.jna.Native
import com.sun.jna.ptr.IntByReference

private interface WinInet : Library {
    fun InternetGetConnectedState(
        flags: IntByReference,
        reserved: Int,
    ): Boolean
}

/** Whether Windows says it has a network. Yes when it cannot be asked. */
internal fun windowsIsConnected(): Boolean =
    runCatching { Native.load("wininet", WinInet::class.java).InternetGetConnectedState(IntByReference(), 0) }
        .getOrDefault(true)
