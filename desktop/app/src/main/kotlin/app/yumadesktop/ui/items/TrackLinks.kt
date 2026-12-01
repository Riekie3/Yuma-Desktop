/*
 * Yuma Desktop: unofficial desktop port of YumaPlayer.
 * GPL-3.0 License | Contributors: see git history
 */
package app.yumadesktop.ui.items

import app.yumadesktop.player.Track
import app.yumadesktop.player.TrackArtist
import app.yumadesktop.ui.shell.Screen

/** Ids this app makes up for artists YouTube does not know (see ArtistEntity.generateArtistId). */
private const val LocalArtistPrefix = "LA"

/** Albums with this prefix have a page on YouTube Music. */
private const val YouTubeAlbumPrefix = "MPRE"

/** "Go to artist": YouTube Music's page, or the library's list for an artist only known here. */
fun TrackArtist.screen(): Screen? {
    val id = id?.takeIf(String::isNotBlank) ?: return null
    return if (id.startsWith(LocalArtistPrefix)) Screen.LibraryArtist(id, name) else Screen.Artist(id, name)
}

/** "Go to album": YouTube Music's page, or the library's list. Null when the song names no album. */
fun Track.albumScreen(): Screen? {
    val id = albumId?.takeIf(String::isNotBlank) ?: return null
    val name = albumName?.takeIf(String::isNotBlank) ?: title
    return if (id.startsWith(YouTubeAlbumPrefix)) Screen.Album(id, name) else Screen.LibraryAlbum(id, name)
}
