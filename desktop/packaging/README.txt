Yuma Desktop 0.2.0 (preview)
============================

An unofficial Windows port of the Android music app YumaPlayer.
It is not affiliated with YouTube, Google or Spotify.

THIS IS AN EARLY PREVIEW. Search, playing, the queue and playback settings work.

New in 0.2.0:
- Liked songs and a listening history.
- Your own playlists, with tags to filter them.
- A Library page: songs, albums, artists and playlists, with sorting.
- Speed dial on the Home page, and pinned playlists in the sidebar.
- Block artists (right-click), hide explicit songs or music videos (Settings).
- The queue and your place in the song come back at the next start.
Likes and playlists are saved on this computer only.

The Home feed, lyrics, album and artist pages and signing in are not built yet.

How to run
----------
1. Unzip the whole folder somewhere (do not run it from inside the zip).
2. Open "Yuma Desktop.exe".
3. The app is not code-signed. If Windows says "Windows protected your PC",
   choose "More info", then "Run anyway".

Needs 64-bit Windows 10 or 11. No installer and no separate Java needed.
Your settings, library and logs are kept in %APPDATA%\YumaDesktop. A newer
version can be unzipped anywhere; it finds them there.
To remove the app, delete this folder and that one.

Known limits
------------
- No sign-in yet, so songs that need an account cannot play.
- Playing signed out currently depends on a single YouTube access method;
  if YouTube changes it, playback stops until the app is updated.
- Opening the window takes a few seconds.
- On a network that blocks music.youtube.com (some offices and schools do),
  search finds nothing and songs cannot play.

Credits and licences
--------------------
Built on YumaPlayer (MuwMix), which builds on ArchiveTune (Rukamori),
Metrolist and SimpMusic.

Yuma Desktop is free software under the GNU General Public License v3.0
(see the LICENSE file). Source code of this version:
https://github.com/Riekie3/Yuma-Desktop/tree/v0.2.0

The label and pin icons are Google's Material Icons (Apache License 2.0).

Included third-party programs:
- libmpv (mpv with FFmpeg), the audio player, GPL.
  mpv source:    https://github.com/mpv-player/mpv/tree/bcde6b93cc
  FFmpeg source: https://github.com/FFmpeg/FFmpeg
  Build used (with its build scripts):
  https://github.com/shinchiro/mpv-winbuild-cmake/releases/tag/20261111
- Eclipse Temurin Java runtime, GPL v2 with Classpath Exception
  (see the runtime\legal folder).
