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
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import java.io.File

/**
 * Settings saved with DataStore in [file] (`settings.preferences_pb`). All reads and writes
 * happen off the UI thread. Only one instance may use a file at a time.
 */
class SettingsStore(file: File) {
    private val job = SupervisorJob()
    private val dataStore =
        PreferenceDataStoreFactory.create(
            corruptionHandler =
                ReplaceFileCorruptionHandler { error ->
                    Log.e("settings", "Settings file was damaged; starting with defaults", error)
                    emptyPreferences()
                },
            scope = CoroutineScope(job + Dispatchers.IO),
            produceFile = { file },
        )

    val data: Flow<Preferences> = dataStore.data

    suspend fun <T> get(key: Preferences.Key<T>): T? = data.first()[key]

    fun <T> observe(
        key: Preferences.Key<T>,
        default: T,
    ): Flow<T> = data.map { it[key] ?: default }.distinctUntilChanged()

    /** Saves [value]; `null` removes the setting. */
    suspend fun <T> set(
        key: Preferences.Key<T>,
        value: T?,
    ) {
        edit { if (value == null) it.remove(key) else it[key] = value }
    }

    suspend fun edit(block: (MutablePreferences) -> Unit) {
        dataStore.edit { block(it) }
    }

    /** Releases the file so another instance can open it. */
    suspend fun close() {
        (job as Job).cancelAndJoin()
    }
}
