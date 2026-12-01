Yuma Desktop 0.3.0 (preview)
============================

An unofficial Windows port of the Android music app YumaPlayer.
It is not affiliated with YouTube, Google or Spotify.

THIS IS AN EARLY PREVIEW. Expect bugs and missing features.

New in 0.3.0:
- Sign in to YouTube Music (optional), with several accounts. Your liked songs,
  library and playlists can be synced; likes and playlist changes are sent back.
- Sign in to Spotify and see your playlists.
- A Home feed, album, artist and playlist pages, Explore, new releases, charts
  and news.
- A full player (Ctrl+L), right-click menus, and a fuller Library.
- Stats and Year in Music from your listening history.
- A new look, full Settings, an app language setting, a short first-run setup
  and an About page.

Lyrics are not built yet.

The first start shows the short setup, also if you used an earlier preview.
"Skip setup" closes it.

How to run
----------
1. Unzip the whole folder somewhere (do not run it from inside the zip).
2. Open "Yuma Desktop.exe".
3. The app is not code-signed. If Windows says "Windows protected your PC",
   choose "More info", then "Run anyway".

Needs 64-bit Windows 10 or 11. No installer and no separate Java needed.
The first sign-in downloads a browser (about 268 MB); the app asks first.
Your settings, library, sign-ins and logs are kept in %APPDATA%\YumaDesktop.
A newer version can be unzipped anywhere; it finds them there.
To remove the app, delete this folder and that one.

Known limits
------------
- Playing depends on a single YouTube access method, signed in or not; if
  YouTube changes it, playback stops until the app is updated.
- Some songs may not play even when signed in (for example age-restricted ones).
- Creating and deleting playlists stays on this computer.
- Saving albums, subscribing to artists, and renaming or reordering a synced
  playlist are sent to your account, but have only been tested with stand-in
  accounts, not real ones. The same goes for playing Spotify playlists and
  showing Spotify liked songs.
- Syncing runs after signing in and with "Sync now", not by itself at start.
- No downloads, local music files, Last.fm or Android backup import yet.
- Other languages are only partly translated.
- "Hide music videos" does not apply to songs already saved.
- Opening the window takes a few seconds.
- On a network that blocks music.youtube.com (some offices and schools do),
  search finds nothing and songs cannot play.

Credits and licences
--------------------
Built on YumaPlayer (MuwMix), which builds on ArchiveTune (Rukamori),
Metrolist and SimpMusic.

Yuma Desktop is free software under the GNU General Public License v3.0
(see the LICENSE file). Source code of this version:
https://github.com/Riekie3/Yuma-Desktop/tree/v0.3.0

Icons include Google's Material Icons (Apache License 2.0). Libraries the app
uses are listed in the app under Settings, About.

Included third-party programs:
- libmpv (mpv with FFmpeg), the audio player, GPL.
  mpv source:    https://github.com/mpv-player/mpv/tree/bcde6b93cc
  FFmpeg source: https://github.com/FFmpeg/FFmpeg
  Build used (with its build scripts):
  https://github.com/shinchiro/mpv-winbuild-cmake/releases/tag/20261111
- Eclipse Temurin Java runtime, GPL v2 with Classpath Exception
  (see the runtime\legal folder).

Downloaded only when you first sign in: JetBrains Runtime with the Chromium
Embedded Framework, from JetBrains.
