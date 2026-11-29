/*
 * Yuma Desktop: unofficial desktop port of YumaPlayer.
 * GPL-3.0 License | Contributors: see git history
 */
package app.yumadesktop.media

import app.yumadesktop.platform.Log
import com.sun.jna.Callback
import com.sun.jna.CallbackReference
import com.sun.jna.Memory
import com.sun.jna.Native
import com.sun.jna.Pointer
import com.sun.jna.ptr.IntByReference
import com.sun.jna.ptr.LongByReference
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/**
 * Windows' System Media Transport Controls for one window: the media keys reach the app even
 * while it is minimised, and the volume overlay / lock screen show the song with its cover.
 *
 * Every Windows call runs on one thread of its own, so nothing here waits on the UI thread.
 * Create it with [forWindow].
 */
class WindowsMediaControls private constructor(
    private val thread: ExecutorService,
    private val smtc: Pointer,
    private val updater: Pointer,
    private val music: Pointer,
    private val handler: ButtonHandler,
    private val token: Long,
) : SystemMediaControls {
    private var shown = MediaInfo()
    private var shownThumbnail: String? = null

    @Volatile
    private var closed = false

    override fun update(info: MediaInfo) {
        if (closed) return
        runCatching { thread.execute { if (!closed) apply(info) } }
    }

    private fun apply(info: MediaInfo) {
        try {
            val enabled = info.status != MediaStatus.CLOSED
            if (enabled != (shown.status != MediaStatus.CLOSED) || shown == MediaInfo()) {
                check(smtc.call(SMTC_PUT_IS_ENABLED, flag(enabled)), "put_IsEnabled")
                check(smtc.call(SMTC_PUT_IS_PLAY_ENABLED, flag(enabled)), "put_IsPlayEnabled")
                check(smtc.call(SMTC_PUT_IS_PAUSE_ENABLED, flag(enabled)), "put_IsPauseEnabled")
                check(smtc.call(SMTC_PUT_IS_STOP_ENABLED, flag(enabled)), "put_IsStopEnabled")
            }
            check(smtc.call(SMTC_PUT_IS_PREVIOUS_ENABLED, flag(info.canPrevious)), "put_IsPreviousEnabled")
            check(smtc.call(SMTC_PUT_IS_NEXT_ENABLED, flag(info.canNext)), "put_IsNextEnabled")

            if (info.title != shown.title || info.artist != shown.artist || info.thumbnailUrl != shownThumbnail) {
                if (info.title == null) {
                    check(updater.call(UPDATER_CLEAR_ALL), "ClearAll")
                } else {
                    check(updater.call(UPDATER_PUT_TYPE, PLAYBACK_TYPE_MUSIC), "put_Type")
                    withHString(info.title) { check(music.call(MUSIC_PUT_TITLE, it), "put_Title") }
                    withHString(info.artist.orEmpty()) { check(music.call(MUSIC_PUT_ARTIST, it), "put_Artist") }
                    setThumbnail(info.thumbnailUrl)
                }
                shownThumbnail = info.thumbnailUrl
                check(updater.call(UPDATER_UPDATE), "Update")
            }
            check(smtc.call(SMTC_PUT_PLAYBACK_STATUS, status(info.status)), "put_PlaybackStatus")
            shown = info
        } catch (error: Exception) {
            Log.w(TAG, "Could not update the Windows media controls", error)
        }
    }

    /** Windows downloads the cover itself from [url]. */
    private fun setThumbnail(url: String?) {
        if (url == null) {
            check(updater.call(UPDATER_PUT_THUMBNAIL, null as Pointer?), "put_Thumbnail")
            return
        }
        val uriFactory = activationFactory("Windows.Foundation.Uri", IID_URI_FACTORY)
        val streams = activationFactory("Windows.Storage.Streams.RandomAccessStreamReference", IID_STREAM_REFERENCE_STATICS)
        try {
            val uri = withHString(url) { uriFactory.callForPointer(URI_FACTORY_CREATE_URI, "CreateUri", it) }
            try {
                val reference = streams.callForPointer(STREAM_REFERENCE_CREATE_FROM_URI, "CreateFromUri", uri)
                try {
                    check(updater.call(UPDATER_PUT_THUMBNAIL, reference), "put_Thumbnail")
                } finally {
                    reference.release()
                }
            } finally {
                uri.release()
            }
        } finally {
            uriFactory.release()
            streams.release()
        }
    }

    override fun close() {
        if (closed) return
        closed = true
        runCatching {
            thread.execute {
                runCatching {
                    smtc.call(SMTC_PUT_PLAYBACK_STATUS, status(MediaStatus.CLOSED))
                    smtc.call(SMTC_PUT_IS_ENABLED, 0)
                    smtc.call(SMTC_REMOVE_BUTTON_PRESSED, token)
                    music.release()
                    updater.release()
                    smtc.release()
                }
            }
        }
        thread.shutdown()
        thread.awaitTermination(2, TimeUnit.SECONDS)
    }

    /**
     * A small COM object that Windows calls when a button is pressed. The controls keep a
     * reference to it, so its memory and callbacks stay alive while it is registered.
     */
    internal class ButtonHandler(
        private val onButton: (Int) -> Unit,
    ) {
        fun interface QueryInterface : Callback {
            fun invoke(
                self: Pointer,
                iid: Pointer,
                out: Pointer,
            ): Int
        }

        fun interface RefCount : Callback {
            fun invoke(self: Pointer): Int
        }

        fun interface Invoke : Callback {
            fun invoke(
                self: Pointer,
                sender: Pointer?,
                args: Pointer?,
            ): Int
        }

        private val queryInterface =
            QueryInterface { self, iid, out ->
                if (iid.sameGuid(IID_IUNKNOWN) || iid.sameGuid(IID_IAGILE_OBJECT) || iid.sameGuid(IID_BUTTON_HANDLER)) {
                    out.setPointer(0, self)
                    S_OK
                } else {
                    out.setPointer(0, null)
                    E_NOINTERFACE
                }
            }

        // Lives as long as this object, so counting references is not needed.
        private val addRef = RefCount { 2 }
        private val release = RefCount { 1 }
        private val invoke =
            Invoke { _, _, args ->
                try {
                    if (args != null) {
                        val button = IntByReference()
                        if (args.call(ARGS_GET_BUTTON, button) >= 0) onButton(button.value)
                    }
                } catch (error: Throwable) {
                    Log.w(TAG, "Media button failed", error)
                }
                S_OK
            }

        private val vtable =
            Memory(4L * Native.POINTER_SIZE).apply {
                listOf(queryInterface, addRef, release, invoke).forEachIndexed { index, callback ->
                    setPointer(index.toLong() * Native.POINTER_SIZE, CallbackReference.getFunctionPointer(callback))
                }
            }

        val pointer: Pointer = Memory(Native.POINTER_SIZE.toLong()).apply { setPointer(0, vtable) }
    }

    companion object {
        private const val TAG = "media"

        /**
         * Connects to the media controls of the window [hwnd] (from `Native.getWindowPointer`).
         * Throws when Windows refuses; callers fall back to [MediaHotkeys].
         */
        fun forWindow(
            hwnd: Pointer,
            onButton: (MediaButton) -> Unit,
        ): WindowsMediaControls {
            val thread = Executors.newSingleThreadExecutor { Thread(it, "media-controls").apply { isDaemon = true } }
            try {
                return thread.submit<WindowsMediaControls> { connect(thread, hwnd, onButton) }.get(10, TimeUnit.SECONDS)
            } catch (error: Exception) {
                thread.shutdownNow()
                throw (error.cause as? Exception) ?: error
            }
        }

        private fun connect(
            thread: ExecutorService,
            hwnd: Pointer,
            onButton: (MediaButton) -> Unit,
        ): WindowsMediaControls {
            val init = Combase.instance.RoInitialize(Combase.RO_INIT_MULTITHREADED)
            if (init != Combase.RPC_E_CHANGED_MODE) check(init, "RoInitialize")
            val interop = activationFactory("Windows.Media.SystemMediaTransportControls", IID_SMTC_INTEROP)
            val smtc =
                try {
                    interop.callForPointer(INTEROP_GET_FOR_WINDOW, "GetForWindow", hwnd, IID_SMTC)
                } finally {
                    interop.release()
                }
            val updater = smtc.callForPointer(SMTC_GET_DISPLAY_UPDATER, "get_DisplayUpdater")
            // The music details exist only once the type is "music" (otherwise ERROR_NOT_SUPPORTED).
            check(updater.call(UPDATER_PUT_TYPE, PLAYBACK_TYPE_MUSIC), "put_Type")
            val music = updater.callForPointer(UPDATER_GET_MUSIC_PROPERTIES, "get_MusicProperties")
            val handler =
                ButtonHandler { code ->
                    buttonFor(code)?.let(onButton)
                }
            val token = LongByReference()
            check(smtc.call(SMTC_ADD_BUTTON_PRESSED, handler.pointer, token), "add_ButtonPressed")
            Log.i(TAG, "Windows media controls connected")
            return WindowsMediaControls(thread, smtc, updater, music, handler, token.value)
        }

        internal fun buttonFor(code: Int): MediaButton? =
            when (code) {
                0 -> MediaButton.PLAY
                1 -> MediaButton.PAUSE
                2 -> MediaButton.STOP
                6 -> MediaButton.NEXT
                7 -> MediaButton.PREVIOUS
                else -> null
            }

        private fun status(status: MediaStatus) =
            when (status) {
                MediaStatus.CLOSED -> 0
                MediaStatus.STOPPED -> 2
                MediaStatus.PLAYING -> 3
                MediaStatus.PAUSED -> 4
            }

        private fun flag(value: Boolean) = if (value) 1 else 0

        // Interface ids (Windows SDK 10.0.26100).
        private val IID_IUNKNOWN = guid("00000000-0000-0000-c000-000000000046")
        private val IID_IAGILE_OBJECT = guid("94ea2b94-e9cc-49e0-c0ff-ee64ca8f5b90")
        private val IID_SMTC_INTEROP = guid("ddb0472d-c911-4a1f-86d9-dc3d71a95f5a")
        private val IID_SMTC = guid("99fa3ff4-1742-42a6-902e-087d41f965ec")

        /** TypedEventHandler<SystemMediaTransportControls, SystemMediaTransportControlsButtonPressedEventArgs>. */
        private val IID_BUTTON_HANDLER = guid("0557e996-7b23-5bae-aa81-ea0d671143a4")
        private val IID_URI_FACTORY = guid("44a9796f-723e-4fdf-a218-033e75b0c084")
        private val IID_STREAM_REFERENCE_STATICS = guid("857309dc-3fbf-4e7d-986f-ef3b1a07a964")

        // Method positions: IUnknown (3) + IInspectable (3) come first in every interface.
        private const val INTEROP_GET_FOR_WINDOW = 6
        private const val SMTC_PUT_PLAYBACK_STATUS = 7
        private const val SMTC_GET_DISPLAY_UPDATER = 8
        private const val SMTC_PUT_IS_ENABLED = 11
        private const val SMTC_PUT_IS_PLAY_ENABLED = 13
        private const val SMTC_PUT_IS_STOP_ENABLED = 15
        private const val SMTC_PUT_IS_PAUSE_ENABLED = 17
        private const val SMTC_PUT_IS_PREVIOUS_ENABLED = 25
        private const val SMTC_PUT_IS_NEXT_ENABLED = 27
        private const val SMTC_ADD_BUTTON_PRESSED = 32
        private const val SMTC_REMOVE_BUTTON_PRESSED = 33
        private const val UPDATER_PUT_TYPE = 7
        private const val UPDATER_PUT_THUMBNAIL = 11
        private const val UPDATER_GET_MUSIC_PROPERTIES = 12
        private const val UPDATER_CLEAR_ALL = 16
        private const val UPDATER_UPDATE = 17
        private const val MUSIC_PUT_TITLE = 7
        private const val MUSIC_PUT_ARTIST = 11
        private const val ARGS_GET_BUTTON = 6
        private const val URI_FACTORY_CREATE_URI = 6
        private const val STREAM_REFERENCE_CREATE_FROM_URI = 7
        private const val PLAYBACK_TYPE_MUSIC = 1
    }
}
