/*
 * Yuma Desktop: unofficial desktop port of YumaPlayer.
 * GPL-3.0 License | Contributors: see git history
 */
package app.yumadesktop.platform

import com.sun.jna.Library
import com.sun.jna.Memory
import com.sun.jna.Native
import com.sun.jna.Pointer
import com.sun.jna.Structure
import com.sun.jna.WString
import java.io.IOException

/**
 * Windows' own encryption for secrets (DPAPI, `CryptProtectData`): the key belongs to the
 * signed-in Windows user, so the data opens only for that user on this computer. Nothing to
 * remember or store; copying the file to another PC or user leaves it unreadable.
 */
object Dpapi {
    /** Encrypts [data]. [entropy] is a fixed, app-specific extra that must match when opening. */
    fun protect(
        data: ByteArray,
        entropy: ByteArray,
    ): ByteArray = call(data, entropy, protect = true)

    /** Opens what [protect] made; throws [IOException] if it can't (other user, damaged file). */
    fun unprotect(
        data: ByteArray,
        entropy: ByteArray,
    ): ByteArray = call(data, entropy, protect = false)

    private fun call(
        data: ByteArray,
        entropy: ByteArray,
        protect: Boolean,
    ): ByteArray {
        val input = Blob.of(data)
        val extra = Blob.of(entropy)
        val output = Blob()
        try {
            val ok =
                if (protect) {
                    Crypt32.INSTANCE.CryptProtectData(input, DESCRIPTION, extra, null, null, UI_FORBIDDEN, output)
                } else {
                    Crypt32.INSTANCE.CryptUnprotectData(input, null, extra, null, null, UI_FORBIDDEN, output)
                }
            if (!ok) {
                val code = Native.getLastError()
                throw IOException("Windows could not ${if (protect) "encrypt" else "decrypt"} the data (error $code)")
            }
            val pointer = output.pbData ?: throw IOException("Windows returned no data")
            val result = pointer.getByteArray(0, output.cbData)
            pointer.clear(output.cbData.toLong()) // the plain copy Windows made
            Kernel32.INSTANCE.LocalFree(pointer)
            return result
        } finally {
            input.wipe()
            extra.wipe()
        }
    }

    /** Win32 `DATA_BLOB`. */
    @Structure.FieldOrder("cbData", "pbData")
    class Blob : Structure() {
        @JvmField var cbData: Int = 0

        @JvmField var pbData: Pointer? = null

        private var memory: Memory? = null

        fun wipe() {
            memory?.clear()
        }

        companion object {
            fun of(bytes: ByteArray): Blob =
                Blob().apply {
                    // JNA can't allocate 0 bytes; one spare byte keeps the pointer valid.
                    val block = Memory(maxOf(1, bytes.size).toLong())
                    block.write(0, bytes, 0, bytes.size)
                    memory = block
                    cbData = bytes.size
                    pbData = block
                }
        }
    }

    @Suppress("FunctionName")
    private interface Crypt32 : Library {
        fun CryptProtectData(
            dataIn: Blob,
            description: WString?,
            entropy: Blob?,
            reserved: Pointer?,
            prompt: Pointer?,
            flags: Int,
            dataOut: Blob,
        ): Boolean

        fun CryptUnprotectData(
            dataIn: Blob,
            description: Pointer?,
            entropy: Blob?,
            reserved: Pointer?,
            prompt: Pointer?,
            flags: Int,
            dataOut: Blob,
        ): Boolean

        companion object {
            val INSTANCE: Crypt32 = Native.load("Crypt32", Crypt32::class.java)
        }
    }

    @Suppress("FunctionName")
    private interface Kernel32 : Library {
        fun LocalFree(memory: Pointer?): Pointer?

        companion object {
            val INSTANCE: Kernel32 = Native.load("Kernel32", Kernel32::class.java)
        }
    }

    /** Never show a Windows prompt; fail instead. */
    private const val UI_FORBIDDEN = 0x1
    private val DESCRIPTION = WString("Yuma Desktop")
}
