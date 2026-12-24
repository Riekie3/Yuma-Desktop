<p align="center"><img src="../desktop/app/icons/yuma.png" width="112" alt="Yuma Desktop icon"></p>

# Yuma Desktop

An **unofficial Windows desktop port** of [YumaPlayer](https://github.com/MuwMx/YumaPlayer), the Android music app.
It is **not affiliated with YouTube, Google or Spotify**, and not with the YumaPlayer authors.
The Windows version is by **Rie**.

It is written in Kotlin with Compose Multiplatform, and plays through libmpv. Everything for the desktop is in the [`desktop/`](../desktop) folder.

> **Version 1.5.** Music that does not stop: similar songs are added when the queue is nearly over. New in 1.4 too: dislike a song, and window buttons inside the app. It works, but is young. See [Known limits](#known-limits) before you rely on it.

## What it looks like

![Home while a song is playing, with its cover and name in the player bar](../desktop/screenshots/home-live.png)

| The queue at the side | Light look |
|---|---|
| ![Home with the queue open](../desktop/screenshots/queue-live.png) | ![The light look with the queue open](../desktop/screenshots/light-live.png) |

![The full player: cover and controls, synced lyrics with the current line highlighted, and the queue](../desktop/screenshots/lyrics-live.png)

The full player, with synced lyrics beside the queue. The song shown, Jingle Bells, is in the public domain.

These are pictures of the app in real use; album covers belong to their owners.

## What it does

- Search and play music from YouTube Music, signed in or not. Signing in (optional, several accounts) syncs liked songs, the library and playlists, and sends likes and playlist changes back.
- Home feed, albums, artists, playlists, Explore, new releases, charts and news; quick picks with a roll button.
- A full player with queue, shuffle, repeat, speed, volume levelling, silence skipping, sleep timer, media keys and Windows media controls.
- Lyrics: time-synced from several providers, romanised, preloaded for the next songs, with a two-line karaoke strip above the song name for word-timed lyrics.
- When the queue is nearly over, songs like the last one are added, so the music carries on (**Settings, Keep playing similar songs** turns it off).
- Crossfade between songs, 3 to 12 seconds (off until you turn it on).
- Your own library: likes, local playlists, tags, history, stats and "Year in Music".
- Dislike a song and it is skipped from then on; **Library, Playlists, Disliked songs** lists them, and each can be brought back. Signed in with sync on, the dislike is sent to your account too.
- Offline listening: keep songs, albums and playlists in the app and play them, with covers and lyrics, without internet.
- Spotify: sign in, see your playlists, copy one into a new YouTube Music or local playlist.
- Last.fm and ListenBrainz scrobbling (you enter your own key or token).
- A glass look that takes its colour from the cover (**Settings, Appearance, Disable blur effects** gives flat panels).
- No Windows title bar: the minimise, enlarge and close buttons sit in the app, and dragging the top moves the window. Snapping and edge resizing work as usual.
- Stats show hours the way your Windows clock is set (12 or 24 hour).
- Many languages, light and dark looks, proxy and DNS-over-HTTPS settings, and an update notice (it only tells you; it never installs by itself).

No lossless sources. Songs kept for offline listening stay inside the app: there is no export and no "save as MP3".

## Download

Get the installer from [Releases](https://github.com/Riekie3/Yuma-Desktop/releases): `YumaDesktop-<version>-windows-x64.exe` (or the same program as `.msi`). Check it against `SHA256SUMS.txt` on the release if you like.

1. Open the installer. It installs **for your user only**; no administrator is needed.
2. The installer is **not code-signed** (a certificate costs money), so Windows SmartScreen may say "Windows protected your PC". Choose **More info**, then **Run anyway**.
3. Start **Yuma Desktop** from the Start menu.

Needs 64-bit Windows 10 or 11. No separate Java is needed. The first sign-in downloads a browser component (about 268 MB); the app asks first. The download itself is about 150 MB.

**Your data** (settings, library, history, sign-ins, logs, songs kept for offline listening) is in `%APPDATA%\YumaDesktop`. Uninstalling keeps it; delete that folder to remove it too.

## Known limits

- Playing depends on YouTube's access methods; if YouTube changes them, playback can stop until an update.
- Some songs may not play even when signed in (for example age-restricted ones).
- On networks that block `music.youtube.com`, search finds nothing and songs cannot play.
- Last.fm, ListenBrainz, Spotify, playlist copy and sending dislikes to your account have so far only been tried against stand-ins in tests.
- Dislikes made on your phone or on the website are not brought into the app.
- Start-up memory and the installer size are over the targets (see [docs/desktop/PERFORMANCE.md](../docs/desktop/PERFORMANCE.md)).
- Songs kept for offline listening can only be played in Yuma Desktop. If YouTube refuses or asks to confirm you are not a bot, the download queue stops and says so.
- No local music files, mini-player or tray icon yet.

## Build from source

You need Windows 64-bit, **JDK 21** (for example Eclipse Temurin) and **7-Zip** (the build unpacks libmpv with it). Git is only needed to clone.

```powershell
git clone https://github.com/Riekie3/Yuma-Desktop.git
cd Yuma-Desktop\desktop
.\gradlew.bat build                       # compiles and runs the tests
.\gradlew.bat :app:run                    # starts the app
.\gradlew.bat :app:packageReleaseMsi :app:packageReleaseExe   # the installers
```

The first build downloads libmpv (a pinned version, checked against its SHA-256) and the dependencies. The installers end up in `desktop/app/build/compose/binaries/main-release/`.

The desktop build is its own Gradle project; it uses the platform-independent modules of the parent repository (`core`, `lyrics`, `lastfm`, `spotifycore` and others) unchanged. Notes on every decision are in [docs/desktop/DECISIONS.md](../docs/desktop/DECISIONS.md), the plan in [docs/desktop/DESKTOP-PLAN.md](../docs/desktop/DESKTOP-PLAN.md) and the task list in [docs/desktop/TASKS.md](../docs/desktop/TASKS.md).

To make a release: raise `yumaVersion` in `desktop/app/build.gradle.kts`, merge, then push a tag `v<version>`. GitHub builds the installers and makes a draft release for you to check and publish.

## The Android app, for reference

This repository also holds the source of the Android app that Yuma Desktop is ported from. It is kept for reference and to take over its updates; it is not what this project releases. See [its own read-me](../README.md) or [MuwMx/YumaPlayer](https://github.com/MuwMx/YumaPlayer).

## Credits and licence

Yuma Desktop is licensed under the **GNU General Public License v3.0** (see [LICENSE](../LICENSE)). Source: https://github.com/Riekie3/Yuma-Desktop.

It is built on the work of others:

- [YumaPlayer](https://github.com/MuwMx/YumaPlayer) by MuwMix, the app this is ported from;
- [ArchiveTune](https://github.com/rukamori/ArchiveTune) by Rukamori, [Metrolist](https://github.com/MetrolistGroup/Metrolist) and [SimpMusic](https://github.com/maxrave-dev/SimpMusic), on which YumaPlayer builds (the YouTube, lyrics and Last.fm modules);
- [mpv](https://mpv.io) and FFmpeg (libmpv, build by [shinchiro](https://github.com/shinchiro/mpv-winbuild-cmake)) for playback;
- the Eclipse Temurin Java runtime, Compose Multiplatform, KCEF (Chromium), Ktor, OkHttp, Room, Koin, Coil and the other libraries listed in the app under Settings, About;
- Google's Material Icons (Apache-2.0).

The full list of people is in the app under Settings, About.
