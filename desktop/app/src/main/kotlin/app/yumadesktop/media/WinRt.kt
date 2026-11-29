/*
 * Yuma Desktop: unofficial desktop port of YumaPlayer.
 * GPL-3.0 License | Contributors: see git history
 */
package app.yumadesktop.media

import com.sun.jna.Function
import com.sun.jna.Library
import com.sun.jna.Memory
import com.sun.jna.Native
import com.sun.jna.Pointer
import com.sun.jna.WString
import com.sun.jna.ptr.PointerByReference
import java.util.UUID

/**
 * The few Windows Runtime calls the media controls need, made directly through JNA (no extra
 * library). Interface layouts and ids are checked against the Windows SDK 10.0.26100 headers
 * (`windows.media.h`, `SystemMediaTransportControlsInterop.h`).
 */
@Suppress("FunctionName")
internal interface Combase : Library {
    fun RoInitialize(initType: Int): Int

    fun RoGetActivationFactory(
        activatableClassId: Pointer?,
        iid: Pointer,
        factory: PointerByReference,
    ): Int

    fun WindowsCreateString(
        sourceString: WString,
        length: Int,
        string: PointerByReference,
    ): Int

    fun WindowsDeleteString(string: Pointer?): Int

    companion object {
        const val RO_INIT_MULTITHREADED = 1

        /** Already initialised on this thread, in another mode. Still usable. */
        const val RPC_E_CHANGED_MODE = 0x80010106.toInt()

        val instance: Combase by lazy { Native.load("combase", Combase::class.java) }
    }
}

class WinRtException(
    val hresult: Int,
    what: String,
) : RuntimeException("$what failed (HRESULT 0x%08X)".format(hresult))

internal fun check(
    hresult: Int,
    what: String,
) {
    if (hresult < 0) throw WinRtException(hresult, what)
}

/** A GUID in native memory, laid out as Windows expects. */
internal fun guid(text: String): Memory {
    val uuid = UUID.fromString(text)
    val high = uuid.mostSignificantBits
    val low = uuid.leastSignificantBits
    return Memory(16).apply {
        setInt(0, (high ushr 32).toInt())
        setShort(4, (high ushr 16).toShort())
        setShort(6, high.toShort())
        for (i in 0 until 8) setByte(8L + i, (low ushr (56 - 8 * i)).toByte())
    }
}

internal fun Pointer.sameGuid(other: Memory): Boolean = getByteArray(0, 16).contentEquals(other.getByteArray(0, 16))

/** Calls method [index] of the COM interface this points at; returns the HRESULT. */
internal fun Pointer.call(
    index: Int,
    vararg args: Any?,
): Int {
    val method = getPointer(0).getPointer(index.toLong() * Native.POINTER_SIZE)
    return Function.getFunction(method).invokeInt(arrayOf(this, *args))
}

/** Calls a method that hands back an interface pointer. */
internal fun Pointer.callForPointer(
    index: Int,
    what: String,
    vararg args: Any?,
): Pointer {
    val out = PointerByReference()
    check(call(index, *args, out), what)
    return out.value ?: throw WinRtException(0, "$what returned nothing")
}

internal fun Pointer.release() {
    call(IUNKNOWN_RELEASE)
}

/** Runs [block] with a Windows Runtime string holding [text]. */
internal fun <T> withHString(
    text: String,
    block: (Pointer?) -> T,
): T {
    val out = PointerByReference()
    check(Combase.instance.WindowsCreateString(WString(text), text.length, out), "WindowsCreateString")
    try {
        return block(out.value)
    } finally {
        Combase.instance.WindowsDeleteString(out.value)
    }
}

internal fun activationFactory(
    className: String,
    iid: Memory,
): Pointer =
    withHString(className) { name ->
        val out = PointerByReference()
        check(Combase.instance.RoGetActivationFactory(name, iid, out), "RoGetActivationFactory($className)")
        out.value
    }

internal const val IUNKNOWN_RELEASE = 2
internal const val S_OK = 0
internal const val E_NOINTERFACE = 0x80004002.toInt()
