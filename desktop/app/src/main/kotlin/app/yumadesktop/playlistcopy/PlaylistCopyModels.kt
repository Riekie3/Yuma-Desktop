/*
 * YumaPlayer (2026) | Modified work by MuwMix
 * ArchiveTune (2026) | Original work by © Rukamori
 * GPL-3.0 License | Contributors: see git history
 *
 * Ported from app/src/main/kotlin/moe/rukamori/archivetune/playlistcopy/PlaylistCopyModels.kt
 * @ 525b6cf. Only what the desktop uses: a Spotify playlist is the source; the copy goes to a
 * new YouTube Music playlist, to a new playlist on this computer, or into one made before.
 */
package app.yumadesktop.playlistcopy

/** The Spotify playlist to copy. */
data class PlaylistCopySource(
    val playlistId: String,
    val name: String,
    val thumbnailUrl: String? = null,
)

sealed interface PlaylistCopyDestination {
    /** A new playlist in the signed-in YouTube Music account (it is saved here too). */
    data class NewYouTube(
        val name: String,
    ) : PlaylistCopyDestination

    /** A new playlist on this computer only. */
    data class NewLocal(
        val name: String,
    ) : PlaylistCopyDestination

    /** A playlist made before (a retry adds what was missing). */
    data class Existing(
        val playlistId: String,
    ) : PlaylistCopyDestination
}

data class PlaylistCopyRequest(
    val source: PlaylistCopySource,
    val destination: PlaylistCopyDestination,
)

enum class CopyFailureReason {
    /** YouTube Music has nothing that looks like the song. */
    NO_MATCH,

    /** The search could not be made (offline, or YouTube refused). */
    SEARCH_FAILED,
}

/** A song that was not copied: what the match report lists. */
data class CopyFailure(
    val title: String,
    val artist: String,
    val reason: CopyFailureReason,
)

enum class PlaylistCopyStage {
    READING,
    MATCHING,
    WRITING,
}

data class PlaylistCopyProgress(
    val stage: PlaylistCopyStage,
    val completed: Int = 0,
    val total: Int = 0,
)

/** What a finished copy tells: how many songs went in and which did not. */
data class PlaylistCopyResult(
    val playlistId: String,
    val name: String,
    /** The songs of the Spotify playlist. */
    val total: Int,
    val added: Int,
    val failed: List<CopyFailure>,
)

sealed interface PlaylistCopyState {
    data object Idle : PlaylistCopyState

    data class Running(
        val progress: PlaylistCopyProgress,
    ) : PlaylistCopyState

    data class Success(
        val result: PlaylistCopyResult,
    ) : PlaylistCopyState

    data class Failure(
        val failed: List<CopyFailure> = emptyList(),
    ) : PlaylistCopyState
}
