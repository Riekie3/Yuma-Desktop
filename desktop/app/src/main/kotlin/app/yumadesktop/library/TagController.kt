/*
 * YumaPlayer (2026) | Modified work by MuwMix
 * ArchiveTune (2026) | Original work by © Rukamori
 * GPL-3.0 License | Contributors: see git history
 */
// Ported from app/src/main/kotlin/moe/rukamori/archivetune/repository/PlaylistTagsRepository.kt
// and playlisttags/PlaylistTagsUseCases.kt @ 525b6cf
package app.yumadesktop.library

import app.yumadesktop.data.db.MusicDatabase
import app.yumadesktop.data.db.entities.TagEntity
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map

/** Tags for grouping playlists. */
class TagController(
    private val database: MusicDatabase,
    private val jobs: LibraryJobs,
) {
    /** Every tag, by name. */
    val tags: Flow<List<TagEntity>> get() = database.allTags()

    fun tagsOf(playlistId: String): Flow<List<TagEntity>> = database.playlistTags(playlistId)

    /** The ids of the playlists that have at least one of [tagIds]. */
    fun playlistsWithAny(tagIds: Collection<String>): Flow<Set<String>> =
        if (tagIds.isEmpty()) flowOf(emptySet()) else database.playlistIdsByTags(tagIds.toList()).map { it.toSet() }

    /** Makes a tag, and gives it to [playlistId] when one is named. Does nothing when the name is blank. */
    fun create(
        name: String,
        color: String,
        playlistId: String? = null,
    ): Job =
        jobs.launch("create a tag") {
            val title = name.trim()
            if (title.isEmpty()) return@launch
            val tag = TagEntity(name = title, color = color)
            database.withTransaction {
                insert(tag)
                if (playlistId != null) addTagToPlaylist(playlistId, tag.id)
            }
        }

    fun update(
        tag: TagEntity,
        name: String,
        color: String,
    ): Job =
        jobs.launch("change a tag") {
            val title = name.trim()
            if (title.isEmpty()) return@launch
            database.withTransaction { update(tag.copy(name = title, color = color)) }
        }

    /** Deletes the tag; the playlists that had it stay. */
    fun delete(tag: TagEntity): Job = jobs.launch("delete a tag") { database.withTransaction { deleteTag(tag) } }

    fun setTagged(
        playlistId: String,
        tagId: String,
        tagged: Boolean,
    ): Job =
        jobs.launch("tag a playlist") {
            database.withTransaction {
                if (tagged) addTagToPlaylist(playlistId, tagId) else removePlaylistTag(playlistId, tagId)
            }
        }
}
