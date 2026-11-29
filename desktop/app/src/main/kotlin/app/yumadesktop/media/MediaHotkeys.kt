/*
 * Yuma Desktop: unofficial desktop port of YumaPlayer.
 * GPL-3.0 License | Contributors: see git history
 */
package app.yumadesktop.media

import app.yumadesktop.platform.Log
import com.sun.jna.Library
import com.sun.jna.Memory
import com.sun.jna.Native
import com.sun.jna.Pointer
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

@Suppress("FunctionName")
internal interface User32 : Library {
    fun RegisterHotKey(
        hwnd: Pointer?,
        id: Int,
        modifiers: Int,
        key: Int,
    ): Boolean

    fun UnregisterHotKey(
        hwnd: Pointer?,
        id: Int,
    ): Boolean

    fun GetMessageW(
        msg: Pointer,
        hwnd: Pointer?,
        filterMin: Int,
        filterMax: Int,
    ): Int

    fun PostThreadMessageW(
        threadId: Int,
        message: Int,
        wParam: Pointer?,
        lParam: Pointer?,
    ): Boolean

    companion object {
        val instance: User32 by lazy { Native.load("user32", User32::class.java) }
    }
}

@Suppress("FunctionName")
internal interface Kernel32 : Library {
    fun GetCurrentThreadId(): Int

    companion object {
        val instance: Kernel32 by lazy { Native.load("kernel32", Kernel32::class.java) }
    }
}

/**
 * Fallback when Windows' media controls are not available: claims the media keys directly.
 * Unlike [WindowsMediaControls] this takes them away from every other app and shows nothing
 * in the volume overlay, so it is only used when the proper way fails.
 */
class MediaHotkeys private constructor(
    private val onButton: (MediaButton) -> Unit,
) : SystemMediaControls {
    @Volatile
    private var threadId = 0
    private val ready = CountDownLatch(1)
    private var registered = 0
    private val thread = Thread(::loop, "media-hotkeys").apply { isDaemon = true }

    override fun update(info: MediaInfo) = Unit

    private fun loop() {
        val user32 = User32.instance
        threadId = Kernel32.instance.GetCurrentThreadId()
        KEYS.forEachIndexed { index, (key, _) ->
            if (user32.RegisterHotKey(null, index + 1, MOD_NOREPEAT, key)) registered++
        }
        ready.countDown()
        val message = Memory(48) // MSG on 64-bit Windows
        while (user32.GetMessageW(message, null, 0, 0) > 0) {
            if (message.getInt(8) == WM_HOTKEY) {
                val id = message.getLong(16).toInt()
                KEYS.getOrNull(id - 1)?.let { (_, button) ->
                    try {
                        onButton(button)
                    } catch (error: Exception) {
                        Log.w(TAG, "Media key failed", error)
                    }
                }
            }
        }
        KEYS.indices.forEach { user32.UnregisterHotKey(null, it + 1) }
    }

    override fun close() {
        if (threadId != 0) User32.instance.PostThreadMessageW(threadId, WM_QUIT, null, null)
        thread.join(2_000)
    }

    companion object {
        private const val TAG = "media"
        private const val WM_HOTKEY = 0x0312
        private const val WM_QUIT = 0x0012
        private const val MOD_NOREPEAT = 0x4000

        private val KEYS =
            listOf(
                0xB3 to MediaButton.PLAY_PAUSE, // VK_MEDIA_PLAY_PAUSE
                0xB0 to MediaButton.NEXT, // VK_MEDIA_NEXT_TRACK
                0xB1 to MediaButton.PREVIOUS, // VK_MEDIA_PREV_TRACK
                0xB2 to MediaButton.STOP, // VK_MEDIA_STOP
            )

        fun start(onButton: (MediaButton) -> Unit): MediaHotkeys {
            val hotkeys = MediaHotkeys(onButton)
            hotkeys.thread.start()
            hotkeys.ready.await(5, TimeUnit.SECONDS)
            Log.i(TAG, "Media keys claimed directly (${hotkeys.registered} of ${KEYS.size}); no Windows overlay")
            return hotkeys
        }
    }
}

/**
 * Windows' media controls for [hwnd], or the direct media keys when they are unavailable.
 * Returns null off Windows. Takes a moment: call it off the UI thread.
 */
fun systemMediaControls(
    hwnd: Pointer?,
    onButton: (MediaButton) -> Unit,
): SystemMediaControls? {
    if (!System.getProperty("os.name").orEmpty().startsWith("Windows")) return null
    val forced = System.getProperty("yuma.mediaKeys") == "hotkeys"
    if (hwnd != null && !forced) {
        try {
            return WindowsMediaControls.forWindow(hwnd, onButton)
        } catch (error: Exception) {
            Log.w("media", "Windows media controls unavailable; using the media keys directly", error)
        }
    }
    return MediaHotkeys.start(onButton)
}
