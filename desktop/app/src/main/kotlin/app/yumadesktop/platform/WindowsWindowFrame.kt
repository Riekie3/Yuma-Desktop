/*
 * Yuma Desktop: unofficial desktop port of YumaPlayer.
 * GPL-3.0 License | Contributors: see git history
 */
package app.yumadesktop.platform

import app.yumadesktop.ui.shell.WindowFrame
import com.sun.jna.CallbackReference
import com.sun.jna.Memory
import com.sun.jna.Native
import com.sun.jna.Pointer
import com.sun.jna.win32.StdCallLibrary

/*
 * Takes away the title bar of an ordinary window, and only that: it stays a normal Windows
 * window, so its shadow, rounded corners, side and bottom resize edges, snapping and
 * minimise animation are Windows' own.
 */

private interface FrameUser32 : StdCallLibrary {
    fun SetWindowLongPtrW(
        window: Pointer,
        index: Int,
        value: Pointer,
    ): Pointer?

    fun CallWindowProcW(
        previous: Pointer,
        window: Pointer,
        message: Int,
        wParam: Long,
        lParam: Long,
    ): Long

    fun PostMessageW(
        window: Pointer,
        message: Int,
        wParam: Long,
        lParam: Long,
    ): Boolean

    fun ReleaseCapture(): Boolean

    fun GetCapture(): Pointer?

    fun GetCursorPos(point: Pointer): Boolean

    fun IsZoomed(window: Pointer): Boolean

    fun SetWindowPos(
        window: Pointer,
        after: Pointer?,
        x: Int,
        y: Int,
        width: Int,
        height: Int,
        flags: Int,
    ): Boolean

    fun GetDpiForWindow(window: Pointer): Int

    fun GetSystemMetricsForDpi(
        index: Int,
        dpi: Int,
    ): Int
}

private fun interface WindowProcedure : StdCallLibrary.StdCallCallback {
    fun callback(
        window: Pointer,
        message: Int,
        wParam: Long,
        lParam: Long,
    ): Long
}

private const val TAG = "window"
private const val GWLP_WNDPROC = -4
private const val WM_NCCALCSIZE = 0x0083
private const val WM_NCLBUTTONDOWN = 0x00A1
private const val WM_SYSCOMMAND = 0x0112
private const val WM_LBUTTONUP = 0x0202

/** Our own message, so that a move or resize starts on the thread the window belongs to. */
private const val WM_START_DRAG = 0x8000 + 0x51

/** Our own message for minimise, maximise and close, for the same reason. */
private const val WM_OWN_COMMAND = 0x8000 + 0x52
private const val SC_MINIMIZE = 0xF020L
private const val SC_MAXIMIZE = 0xF030L
private const val SC_CLOSE = 0xF060L
private const val SC_RESTORE = 0xF120L
private const val HTCAPTION = 2L
private const val HTTOP = 12L
private const val SM_CYSIZEFRAME = 33
private const val SM_CXPADDEDBORDER = 92

/** No size, place, order or focus change, only "work out the frame again", without waiting. */
private const val SWP_REFRAME = 0x0001 or 0x0002 or 0x0004 or 0x0010 or 0x0020 or 0x4000

class WindowsWindowFrame private constructor(
    private val user32: FrameUser32,
    private val window: Pointer,
) : WindowFrame,
    AutoCloseable {
    private var original: Pointer? = null

    // Held here for as long as Windows may call it.
    private val procedure =
        WindowProcedure { handle, message, wParam, lParam ->
            val previous = original ?: return@WindowProcedure 0L
            try {
                handle(previous, handle, message, wParam, lParam)
            } catch (error: Throwable) {
                Log.w(TAG, "Window message $message failed", error)
                user32.CallWindowProcW(previous, handle, message, wParam, lParam)
            }
        }

    private fun handle(
        previous: Pointer,
        handle: Pointer,
        message: Int,
        wParam: Long,
        lParam: Long,
    ): Long =
        when {
            message == WM_NCCALCSIZE && wParam != 0L -> {
                // The first rectangle is the whole window going in and the app's area coming out.
                val area = Pointer(lParam)
                val top = area.getInt(4)
                user32.CallWindowProcW(previous, handle, message, wParam, lParam)
                // A maximised window reaches past the screen by the width of its frame.
                area.setInt(4, if (user32.IsZoomed(handle)) top + frameThickness() else top)
                0L
            }
            message == WM_START_DRAG -> {
                drag(previous, handle, wParam)
                0L
            }
            message == WM_OWN_COMMAND -> {
                // Windows ignores these commands while something still holds the mouse.
                user32.ReleaseCapture()
                user32.CallWindowProcW(previous, handle, WM_SYSCOMMAND, wParam, 0L)
            }
            else -> user32.CallWindowProcW(previous, handle, message, wParam, lParam)
        }

    private fun frameThickness(): Int {
        val dpi = user32.GetDpiForWindow(window)
        return user32.GetSystemMetricsForDpi(SM_CYSIZEFRAME, dpi) + user32.GetSystemMetricsForDpi(SM_CXPADDEDBORDER, dpi)
    }

    /** Runs Windows' own move or resize, which returns when the mouse button comes up. */
    private fun drag(
        previous: Pointer,
        handle: Pointer,
        part: Long,
    ) {
        if (part == HTTOP && user32.IsZoomed(handle)) return
        val pressed = user32.GetCapture()
        user32.ReleaseCapture()
        val point = Memory(8)
        user32.GetCursorPos(point)
        val at = ((point.getInt(4).toLong() and 0xFFFF) shl 16) or (point.getInt(0).toLong() and 0xFFFF)
        user32.CallWindowProcW(previous, handle, WM_NCLBUTTONDOWN, part, at)
        // Windows kept the button's release to itself; without this the app thinks it is still down.
        pressed?.let { user32.PostMessageW(it, WM_LBUTTONUP, 0L, 0L) }
    }

    private fun command(value: Long) {
        user32.PostMessageW(window, WM_OWN_COMMAND, value, 0L)
    }

    override fun minimize() = command(SC_MINIMIZE)

    override fun toggleMaximize() = command(if (user32.IsZoomed(window)) SC_RESTORE else SC_MAXIMIZE)

    override fun close() = command(SC_CLOSE)

    override fun startMove() {
        user32.PostMessageW(window, WM_START_DRAG, HTCAPTION, 0L)
    }

    override fun startTopResize() {
        user32.PostMessageW(window, WM_START_DRAG, HTTOP, 0L)
    }

    /** Gives the window its title bar back. */
    fun remove() {
        val previous = original ?: return
        user32.SetWindowLongPtrW(window, GWLP_WNDPROC, previous)
        original = null
    }

    companion object {
        /**
         * Takes the title bar off the window [handle] (from `Native.getWindowPointer`).
         * Null off Windows or when it does not work; the title bar then stays.
         */
        fun install(handle: Pointer): WindowsWindowFrame? {
            if (!System.getProperty("os.name").orEmpty().startsWith("Windows")) return null
            return try {
                val user32 = Native.load("user32", FrameUser32::class.java)
                val frame = WindowsWindowFrame(user32, handle)
                // Asked first, so that the procedure always has somewhere to pass messages on to.
                frame.original = user32.SetWindowLongPtrW(handle, GWLP_WNDPROC, CallbackReference.getFunctionPointer(frame.procedure))
                if (frame.original == null) return null
                user32.SetWindowPos(handle, null, 0, 0, 0, 0, SWP_REFRAME)
                frame
            } catch (error: Throwable) {
                Log.w(TAG, "Keeping the Windows title bar", error)
                null
            }
        }
    }
}
