/*
 * Yuma Desktop: unofficial desktop port of YumaPlayer.
 * GPL-3.0 License | Contributors: see git history
 */
package app.yumadesktop.settings

import androidx.datastore.core.handlers.ReplaceFileCorruptionHandler
import androidx.datastore.preferences.core.MutablePreferences
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import app.yumadesktop.platform.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.retryWhen
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.File
import java.io.IOException

/**
 * Settings saved with DataStore in [file] (`settings.preferences_pb`). All reads and writes
 * happen off the UI thread. Only one instance may use a file at a time.
 */
class SettingsStore(file: File) {
    private val job = SupervisorJob()
    private val scope = CoroutineScope(job + Dispatchers.IO)
    private val dataStore =
        PreferenceDataStoreFactory.create(
            corruptionHandler =
                ReplaceFileCorruptionHandler { error ->
                    Log.e("settings", "Settings file was damaged; starting with defaults", error)
                    emptyPreferences()
                },
            scope = scope,
            produceFile = { file },
        )

    /**
     * The saved settings, and every change to them. Windows can refuse a read for a moment (the
     * file is being replaced), so that is tried a few times before it counts as an error.
     */
    val data: Flow<Preferences> =
        flow {
            var failures = 0
            emitAll(
                dataStore.data
                    .onEach { failures = 0 }
                    .retryWhen { error, _ ->
                        val wait = RETRY_AFTER_MS.getOrNull(failures++)
                        if (error !is IOException || wait == null) return@retryWhen false
                        Log.w("settings", "Could not read, trying again: ${error.javaClass.simpleName}")
                        delay(wait)
                        true
                    },
            )
        }

    /** One save at a time, in the order they were asked for. */
    private val writing = Mutex()

    suspend fun <T> get(key: Preferences.Key<T>): T? = data.first()[key]

    fun <T> observe(
        key: Preferences.Key<T>,
        default: T,
    ): Flow<T> = data.map { it[key] ?: default }.distinctUntilChanged()

    /** Saves [value]; `null` removes the setting. Returns false when it could not be saved. */
    suspend fun <T> set(
        key: Preferences.Key<T>,
        value: T?,
    ): Boolean = edit { if (value == null) it.remove(key) else it[key] = value }

    /**
     * Saves the changes [block] makes. Windows can refuse to replace the file for a moment (for
     * example while a virus scanner reads it), so it is tried a few times. If it still fails,
     * that is logged and false returned: a setting that cannot be saved must not stop the app.
     * Later saves wait meanwhile, so an older one tried again never replaces a newer one.
     */
    suspend fun edit(block: (MutablePreferences) -> Unit): Boolean =
        // Takes its place in the line at once, then carries on away from the caller's thread: a
        // caller that is busy (even one waiting for another save) cannot hold up the line.
        scope.async(start = CoroutineStart.UNDISPATCHED) { writing.withLock { save(block) } }.await()

    private suspend fun save(block: (MutablePreferences) -> Unit): Boolean {
        for (wait in RETRY_AFTER_MS) {
            try {
                dataStore.edit { block(it) }
                return true
            } catch (error: IOException) {
                Log.w("settings", "Could not save, trying again: ${error.javaClass.simpleName}")
                delay(wait)
            }
        }
        return try {
            dataStore.edit { block(it) }
            true
        } catch (error: IOException) {
            Log.e("settings", "Could not save a setting", error)
            false
        }
    }

    private companion object {
        val RETRY_AFTER_MS = listOf(50L, 200L, 600L)
    }

    /** Releases the file so another instance can open it. */
    suspend fun close() {
        (job as Job).cancelAndJoin()
    }
}
