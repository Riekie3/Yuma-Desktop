_Write what is new in {{TAG}} here before publishing: this draft was made by the release workflow._

Yuma Desktop is an unofficial Windows port, by Rie, of the Android app [YumaPlayer](https://github.com/MuwMx/YumaPlayer). It is not affiliated with YouTube, Google or Spotify.

### How to install
1. Download **`YumaDesktop-{{VERSION}}-windows-x64.exe`** below and open it.
2. The installer is not code-signed, so Windows may say "Windows protected your PC": choose **More info**, then **Run anyway**.
3. Start **Yuma Desktop** from the Start menu. It installs for your user only; no administrator is needed.

Coming from 1.x: just run it. It removes the old program and keeps your library, settings and songs. 1.x's sign-in browser in `%APPDATA%\YumaDesktop\kcef` (about 415 MB) is no longer used and may be deleted.

64-bit Windows 10 (version 2004 or newer) or 11. No separate Java is needed. Signing in uses Windows' own WebView2. Settings, library, sign-ins, logs and songs kept for offline listening are in `%APPDATA%\YumaDesktop` and are kept when you uninstall or update; delete that folder to remove them too.

### Licence and credits
GPL-3.0. Built on YumaPlayer (MuwMix), which builds on ArchiveTune (Rukamori), Metrolist and SimpMusic.
Source of this build: https://github.com/Riekie3/Yuma-Desktop/tree/{{TAG}}
Includes a sound-only libmpv ([mpv source](https://github.com/mpv-player/mpv/tree/bcde6b93cc), [FFmpeg source](https://github.com/FFmpeg/FFmpeg/tree/74e4393595), [all sources and the build file](https://github.com/Riekie3/Yuma-Desktop/blob/{{TAG}}/docs/desktop/rust/LIBMPV.md); a copy of the library is attached as `libmpv-audio.zip`) and the Eclipse Temurin Java runtime (see `brain\java\legal` in the install folder). Icons include Google's Material Icons (Apache-2.0). Other libraries are listed in the app under Settings, About.
