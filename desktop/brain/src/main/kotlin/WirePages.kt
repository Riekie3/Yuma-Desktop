/*
 * Yuma Desktop: unofficial desktop port of YumaPlayer.
 * GPL-3.0 License | Contributors: see git history
 */
// Home, search and the online pages (R1.5). The other half is yd-bridge/src/messages_pages.rs.
package app.yumadesktop.brain

import app.yumadesktop.player.Track
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/**
 * What the pages can ask for. A `page` is named as "album:ID", "artist:ID", "items:ID|params",
 * "playlist:ID", "spotify:ID", "explore", "new_releases", "charts", "browse:ID|params", "news"
 * or "article:ID".
 */
@Serializable
sealed interface PageCommand : Command {
    @Serializable
    @SerialName("home_refresh")
    data object HomeRefresh : PageCommand

    /** Picks the chip with this title; the chosen one again removes it. */
    @Serializable
    @SerialName("home_chip")
    data class HomeChip(
        val title: String,
    ) : PageCommand

    @Serializable
    @SerialName("home_more")
    data object HomeMore : PageCommand

    /** The user typed in the search box. */
    @Serializable
    @SerialName("search_input")
    data class SearchInput(
        val text: String,
    ) : PageCommand

    /** Puts [text] in the box without searching. */
    @Serializable
    @SerialName("search_fill")
    data class SearchFill(
        val text: String,
    ) : PageCommand

    /** Searches for [text]; null: for what is in the box. */
    @Serializable
    @SerialName("search_submit")
    data class SearchSubmit(
        val text: String?,
    ) : PageCommand

    /** "songs", "albums", "artists" or "playlists". */
    @Serializable
    @SerialName("search_tab")
    data class SearchTabChosen(
        val tab: String,
    ) : PageCommand

    @Serializable
    @SerialName("search_retry")
    data object SearchRetry : PageCommand

    @Serializable
    @SerialName("search_more")
    data object SearchMore : PageCommand

    @Serializable
    @SerialName("search_forget")
    data class SearchForget(
        val query: String,
    ) : PageCommand

    @Serializable
    @SerialName("search_forget_all")
    data object SearchForgetAll : PageCommand

    @Serializable
    @SerialName("page_retry")
    data class PageRetry(
        val page: String,
    ) : PageCommand

    /** The list was scrolled to its end. */
    @Serializable
    @SerialName("page_more")
    data class PageMore(
        val page: String,
    ) : PageCommand

    /**
     * Plays what a page's buttons play, so that a long list is not sent back and forth.
     * [source] is "album:ID", "artist:ID", "artist_radio:ID", "playlist:ID", "playlist_radio:ID",
     * "items:ID|params" or "spotify:ID"; [index] is the row clicked, or -1 for the start.
     */
    @Serializable
    @SerialName("play_source")
    data class PlaySource(
        val source: String,
        val index: Int,
        val shuffle: Boolean,
    ) : PageCommand

    /** The save or subscribe button of an album, artist or playlist page: saves, or takes back. */
    @Serializable
    @SerialName("page_save")
    data class PageSave(
        val page: String,
    ) : PageCommand

    /** The announcements have been looked at. */
    @Serializable
    @SerialName("news_read")
    data object NewsRead : PageCommand
}

@Serializable
sealed interface PageWatch : Watch {
    @Serializable
    @SerialName("home")
    data class Home(
        override val sub: Int,
    ) : PageWatch

    @Serializable
    @SerialName("search")
    data class Search(
        override val sub: Int,
    ) : PageWatch

    @Serializable
    @SerialName("album")
    data class Album(
        override val sub: Int,
        val id: String,
    ) : PageWatch

    @Serializable
    @SerialName("artist")
    data class Artist(
        override val sub: Int,
        val id: String,
    ) : PageWatch

    /** The full list behind a row of an artist's page. */
    @Serializable
    @SerialName("artist_items")
    data class ArtistItems(
        override val sub: Int,
        val id: String,
        val params: String?,
    ) : PageWatch

    @Serializable
    @SerialName("online_playlist")
    data class OnlinePlaylist(
        override val sub: Int,
        val id: String,
    ) : PageWatch

    @Serializable
    @SerialName("spotify_playlist")
    data class SpotifyPlaylist(
        override val sub: Int,
        val id: String,
    ) : PageWatch

    @Serializable
    @SerialName("explore")
    data class Explore(
        override val sub: Int,
    ) : PageWatch

    @Serializable
    @SerialName("new_releases")
    data class NewReleases(
        override val sub: Int,
    ) : PageWatch

    @Serializable
    @SerialName("charts")
    data class Charts(
        override val sub: Int,
    ) : PageWatch

    /** A mood, a genre or the "more" of a row. [title] heads rows YouTube gives no title. */
    @Serializable
    @SerialName("browse")
    data class Browse(
        override val sub: Int,
        val id: String,
        val params: String?,
        val title: String,
    ) : PageWatch

    @Serializable
    @SerialName("news")
    data class News(
        override val sub: Int,
    ) : PageWatch

    @Serializable
    @SerialName("news_article")
    data class NewsArticle(
        override val sub: Int,
        val id: String,
    ) : PageWatch
}

/** Every song of a page, reading what is not read yet (to queue or download them all). */
@Serializable
@SerialName("all_songs")
data class AllSongs(
    override val req: Int,
    val page: String,
) : Ask

@Serializable
data class PageSongsValue(
    val songs: List<Track>,
)

/** Saves all songs of an editable online playlist to the library and returns its local id & title. */
@Serializable
@SerialName("edit_online_playlist")
data class EditOnlinePlaylist(
    override val req: Int,
    val id: String,
) : Ask

@Serializable
data class SavedPlaylistValue(
    val id: String,
    val title: String,
)

// The values. Every page topic is a PageValue.

@Serializable
data class PageValue<T>(
    val loading: Boolean,
    val failed: Boolean,
    val loadingMore: Boolean,
    val value: T?,
)

/** A page to open: "album", "artist", "artist_items", "online_playlist" or "browse". */
@Serializable
data class Target(
    val page: String,
    val id: String,
    val params: String?,
    val title: String,
)

/** A titled row of cards. */
@Serializable
data class RowValue(
    val title: LinePart,
    /** Small text above the title. */
    val label: String?,
    val picture: String?,
    val round: Boolean,
    /** Shown as a list of songs rather than as cards. */
    val asSongs: Boolean,
    val items: List<Card>,
    /** Where the title leads ("see all"). */
    val more: Target?,
)

@Serializable
data class ChipValue(
    val title: String,
    val selected: Boolean,
)

/** While a chip is chosen, only [sections] is filled. */
@Serializable
data class HomeValue(
    val chips: List<ChipValue>,
    val quickPicks: List<Card>,
    val keepListening: List<Card>,
    val accountPlaylists: List<Card>,
    val forgotten: List<Card>,
    /** "Similar to …". */
    val similar: List<RowValue>,
    val sections: List<RowValue>,
    val hasMore: Boolean,
)

@Serializable
data class SearchValue(
    val input: String,
    /** Goes up when the brain changed [input]: the box then takes it over. */
    val inputRevision: Int,
    val query: String,
    val tab: String,
    val showResults: Boolean,
    val suggestions: List<String>,
    val recent: List<String>,
    val items: List<Card>,
    val moreFailed: Boolean,
    val hasMore: Boolean,
)

@Serializable
data class ArtistName(
    val id: String?,
    val name: String,
)

@Serializable
data class AlbumValue(
    val title: String,
    val picture: String?,
    val artists: List<ArtistName>,
    /** The name of the text for album, single or EP. */
    val kind: String,
    val year: Int?,
    val songs: List<Card>,
    val seconds: Int,
    val otherVersions: List<Card>,
    val saved: Boolean,
    val link: String,
)

@Serializable
data class ArtistValue(
    val title: String,
    val picture: String?,
    /** Subscribers and listeners, as YouTube writes them. */
    val numbers: List<String>,
    val description: String?,
    val subscribed: Boolean,
    val link: String,
    val canPlay: Boolean,
    val canShuffle: Boolean,
    val hasRadio: Boolean,
    /** Play was pressed and the songs are on their way. */
    val busy: Boolean,
    /** The artist's songs saved on this computer. */
    val library: List<Card>,
    val sections: List<RowValue>,
)

@Serializable
data class ItemsValue(
    val items: List<Card>,
    /** All songs: shown as a list with play buttons; else a grid. */
    val songs: Boolean,
    val hasMore: Boolean,
)

@Serializable
data class OnlinePlaylistValue(
    val title: String,
    val picture: String?,
    /** Who made it and how many songs, as YouTube writes them. */
    val about: List<String>,
    val description: String?,
    val songs: List<Card>,
    val hasMore: Boolean,
    /** The account's own: the button is "Edit" (R4.5), not "Save". */
    val editable: Boolean,
    val saved: Boolean,
    val hasRadio: Boolean,
    /** The whole list is being read for a button. */
    val busy: Boolean,
    val link: String,
)

@Serializable
data class SpotifyRow(
    val id: String,
    val title: String,
    val artists: String,
    val picture: String?,
    val explicit: Boolean,
    val durationMs: Int,
)

@Serializable
data class SpotifyPlaylistValue(
    val songs: List<SpotifyRow>,
    /** None of them was found on YouTube Music. */
    val nothingFound: Boolean,
)

@Serializable
data class MoodValue(
    val title: String,
    /** `#AARRGGBB`, the stripe YouTube gives it. */
    val color: String,
    val target: Target,
)

@Serializable
data class MoodGroupValue(
    val title: LinePart,
    val moods: List<MoodValue>,
)

@Serializable
data class ExploreValue(
    val groups: List<MoodGroupValue>,
)

@Serializable
data class ReleaseValue(
    /** "album", "single" or "ep". */
    val type: String,
    val card: Card,
)

@Serializable
data class ReleasesValue(
    val albums: List<ReleaseValue>,
)

@Serializable
data class RowsValue(
    val rows: List<RowValue>,
    val hasMore: Boolean,
)

@Serializable
data class NewsItemValue(
    val id: String,
    val title: String,
    val description: String,
    val pictures: List<String>,
    val important: Boolean,
    val author: String,
    /** Seconds, Unix time. */
    val timestamp: Long,
)

@Serializable
data class NewsValue(
    val items: List<NewsItemValue>,
    val unread: Boolean,
)

@Serializable
data class ArticleValue(
    /** Markdown. */
    val text: String,
)
