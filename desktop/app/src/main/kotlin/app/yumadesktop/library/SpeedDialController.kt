/*
 * YumaPlayer (2026) | Modified work by MuwMix
 * ArchiveTune (2026) | Original work by © Rukamori
 * GPL-3.0 License | Contributors: see git history
 */
// The rules for showing the pins are ported from
// app/src/main/kotlin/moe/rukamori/archivetune/home/recommendations/HomeLocalRecommendationsUseCase.kt @ 525b6cf
package app.yumadesktop.library

import app.yumadesktop.data.db.MusicDatabase
import app.yumadesktop.data.db.entities.Artist
import app.yumadesktop.data.db.entities.LibraryAlbum
import app.yumadesktop.data.db.entities.Playlist
import app.yumadesktop.data.db.entities.Song
import app.yumadesktop.notice.Notice
import app.yumadesktop.notice.Notices
import app.yumadesktop.player.Track
import app.yumadesktop.settings.SettingsStore
import app.yumadesktop.settings.SpeedDialSongIdsKey
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn

/** One tile of speed dial. */
sealed interface SpeedDialItem {
    val pin: SpeedDialPin

    data class OfSong(
        override val pin: SpeedDialPin,
        val song: Song,
    ) : SpeedDialItem

    data class OfAlbum(
        override val pin: SpeedDialPin,
        val album: LibraryAlbum,
    ) : SpeedDialItem

    data class OfArtist(
        override val pin: SpeedDialPin,
        val artist: Artist,
    ) : SpeedDialItem

    data class OfPlaylist(
        override val pin: SpeedDialPin,
        val playlist: Playlist,
    ) : SpeedDialItem
}

/** The things pinned to speed dial, saved as Android saves them (`speedDialSongIds`). */
@OptIn(ExperimentalCoroutinesApi::class)
class SpeedDialController(
    private val database: MusicDatabase,
    private val settings: SettingsStore,
    private val jobs: LibraryJobs,
    private val filters: Flow<ContentFilter>,
    private val notices: Notices? = null,
) {
    val pins: Flow<List<SpeedDialPin>> =
        settings.data.map { parseSpeedDialPins(it[SpeedDialSongIdsKey].orEmpty()) }.distinctUntilChanged()

    /** The same, for the menus. Only read while something shows them. */
    val current: StateFlow<List<SpeedDialPin>> by lazy {
        pins.stateIn(jobs.scope, SharingStarted.WhileSubscribed(STOP_AFTER_MS), emptyList())
    }

    /** What is pinned, in the order it was pinned. Deleted things and blocked artists are left out. */
    val items: Flow<List<SpeedDialItem>> =
        pins.flatMapLatest { pins ->
            if (pins.isEmpty()) {
                flowOf(emptyList())
            } else {
                combine(pins.map(::find)) { found -> found.filterNotNull() }
                    .combine(filters) { items, filter -> items.filter { filter.shows(it) } }
            }
        }

    /** Pins it, or unpins it. */
    fun toggle(pin: SpeedDialPin): Job = jobs.launch("change speed dial") { save(pin) }

    /** Pins or unpins a song, saving it first so it can be shown after a restart. */
    fun toggle(track: Track): Job =
        jobs.launch("pin a song to speed dial") {
            database.withTransaction {
                if (getSongById(track.id) == null) insert(track.toMediaMetadata())
            }
            save(SpeedDialPin(SpeedDialPinType.SONG, track.id))
        }

    /** Unpins it, if it is pinned. */
    fun remove(pin: SpeedDialPin): Job =
        jobs.launch("remove from speed dial") {
            settings.edit { values ->
                val pins = parseSpeedDialPins(values[SpeedDialSongIdsKey].orEmpty())
                values[SpeedDialSongIdsKey] = serializeSpeedDialPins(pins - pin)
            }
        }

    private suspend fun save(pin: SpeedDialPin) {
        var full = false
        val saved =
            settings.edit { values ->
                val pins = parseSpeedDialPins(values[SpeedDialSongIdsKey].orEmpty())
                full = pin !in pins && pins.size >= MaxSpeedDialPins
                values[SpeedDialSongIdsKey] = serializeSpeedDialPins(toggleSpeedDialPin(pins, pin))
            }
        if (!saved) notices?.show(Notice.SaveFailed) else if (full) notices?.show(Notice.SpeedDialFull)
    }

    private fun find(pin: SpeedDialPin): Flow<SpeedDialItem?> =
        when (pin.type) {
            SpeedDialPinType.SONG -> database.song(pin.id).map { song -> song?.let { SpeedDialItem.OfSong(pin, it) } }
            SpeedDialPinType.ALBUM ->
                database.albumsOfLibrarySongs().map { albums ->
                    albums.firstOrNull { it.id == pin.id }?.let { SpeedDialItem.OfAlbum(pin, it) }
                }
            SpeedDialPinType.ARTIST ->
                database.artist(pin.id).map { artist -> artist?.let { SpeedDialItem.OfArtist(pin, it) } }
            SpeedDialPinType.PLAYLIST ->
                database.playlist(pin.id).map { list -> list?.let { SpeedDialItem.OfPlaylist(pin, it) } }
        }

    private fun ContentFilter.shows(item: SpeedDialItem): Boolean =
        when (item) {
            is SpeedDialItem.OfSong -> allows(item.song)
            is SpeedDialItem.OfArtist -> item.artist.artist.blockedAt == null
            // Albums of blocked artists are not listed at all; playlists are the user's own.
            is SpeedDialItem.OfAlbum, is SpeedDialItem.OfPlaylist -> true
        }

    private companion object {
        const val STOP_AFTER_MS = 5_000L
    }
}
