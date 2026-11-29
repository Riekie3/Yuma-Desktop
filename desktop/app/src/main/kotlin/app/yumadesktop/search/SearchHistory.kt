/*
 * Yuma Desktop: unofficial desktop port of YumaPlayer.
 * GPL-3.0 License | Contributors: see git history
 */
package app.yumadesktop.search

import app.yumadesktop.settings.DesktopSearchHistoryKey
import app.yumadesktop.settings.PauseSearchHistoryKey
import app.yumadesktop.settings.SettingsStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json

/**
 * Recent searches, newest first. Kept in the settings file until the database exists
 * (Phase 3 can move it).
 */
class SearchHistory(
    private val settings: SettingsStore,
    private val limit: Int = 30,
) {
    val entries: Flow<List<String>> =
        settings.data.map { decode(it[DesktopSearchHistoryKey]) }.distinctUntilChanged()

    /** Does nothing while the user has search history paused. */
    suspend fun add(query: String) {
        settings.edit { preferences ->
            if (preferences[PauseSearchHistoryKey] == true) return@edit
            val older = decode(preferences[DesktopSearchHistoryKey]).filterNot { it.equals(query, ignoreCase = true) }
            preferences[DesktopSearchHistoryKey] = encode((listOf(query) + older).take(limit))
        }
    }

    suspend fun remove(query: String) {
        settings.edit { preferences ->
            val rest = decode(preferences[DesktopSearchHistoryKey]) - query
            preferences[DesktopSearchHistoryKey] = encode(rest)
        }
    }

    suspend fun clear() = settings.set(DesktopSearchHistoryKey, null)

    private fun decode(text: String?): List<String> =
        text?.let { runCatching { Json.decodeFromString(serializer, it) }.getOrNull() }.orEmpty()

    private fun encode(entries: List<String>): String = Json.encodeToString(serializer, entries)

    private val serializer = ListSerializer(String.serializer())
}
