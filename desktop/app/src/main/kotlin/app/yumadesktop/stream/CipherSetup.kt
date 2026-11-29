/*
 * ArchiveTune (2026)
 * © Rukamori — github.com/rukamori
 * GPL-3.0 License | Contributors: see git history
 * Do not remove or alter this notice. - Per GPL-3.0 Section 4 & Section 5
 *
 * Ported from app/src/main/kotlin/moe/rukamori/archivetune/cipher/CipherBootstrap.kt @ 525b6cf
 * Desktop: Rhino engine only (task 0.7 found QuickJS unnecessary); no Android context.
 */
package app.yumadesktop.stream

import moe.rukamori.archivetune.cipher.CipherBridge
import moe.rukamori.archivetune.cipher.CipherEngineType
import moe.rukamori.archivetune.innertube.YouTube
import moe.rukamori.archivetune.obfuscator.MoriCipherConfig
import moe.rukamori.archivetune.obfuscator.MoriCipherRuntime
import moe.rukamori.archivetune.obfuscator.MoriRhinoCipherAdapter
import java.io.File

/** Connects the stream deciphering code to its JavaScript engine. Safe to call more than once. */
object CipherSetup {
    private var installed = false

    @Synchronized
    fun install(cacheFolder: File) {
        if (installed) return
        val folder = File(cacheFolder, "mori_cipher")
        CipherBridge.registerFactory(CipherEngineType.RHINO) {
            MoriCipherRuntime.initialize(
                MoriCipherConfig(
                    cacheDirectory = folder,
                    proxyProvider = { YouTube.streamProxy },
                ),
            )
            MoriRhinoCipherAdapter()
        }
        CipherBridge.selectEngine(CipherEngineType.RHINO)
        installed = true
    }
}
