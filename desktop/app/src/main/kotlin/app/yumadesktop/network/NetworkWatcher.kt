/*
 * Yuma Desktop: unofficial desktop port of YumaPlayer.
 * GPL-3.0 License | Contributors: see git history
 */
package app.yumadesktop.network

import app.yumadesktop.settings.SettingsStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking

/**
 * Applies the saved network settings: once at once (before anything connects), then on every
 * change, after which [onChanged] runs.
 */
class NetworkWatcher(
    private val settings: SettingsStore,
    private val network: AppNetwork,
    private val onChanged: () -> Unit,
) : AutoCloseable {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    init {
        // A tiny file read, finished before the first request can go out the wrong way.
        runBlocking { network.apply(networkConfig(settings.data.first())) }
        scope.launch {
            settings.data
                .map(::networkConfig)
                .distinctUntilChanged()
                .collect { if (network.apply(it)) onChanged() }
        }
    }

    override fun close() = scope.cancel()
}
