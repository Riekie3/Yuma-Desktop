_Write what is new in {{TAG}} here before publishing: this draft was made by the release workflow._

Yuma Desktop is an unofficial Windows port, by Rie, of the Android app [YumaPlayer](https://github.com/MuwMx/YumaPlayer). It is not affiliated with YouTube, Google or Spotify.

### How to install
1. Download **`YumaDesktop-{{VERSION}}-windows-x64.exe`** (or the `.msi`, the same program) below and open it.
2. The installer is not code-signed, so Windows may say "Windows protected your PC": choose **More info**, then **Run anyway**.
3. Start **Yuma Desktop** from the Start menu. It installs for your user only; no administrator is needed.

64-bit Windows 10 or 11. No separate Java is needed. The first sign-in downloads a browser (about 268 MB); the app asks first. Settings, library, sign-ins, logs and songs kept for offline listening are in `%APPDATA%\YumaDesktop` and are kept when you uninstall or update; delete that folder to remove them too.

### Licence and credits
GPL-3.0. Built on YumaPlayer (MuwMix), which builds on ArchiveTune (Rukamori), Metrolist and SimpMusic.
Source of this build: https://github.com/Riekie3/Yuma-Desktop/tree/{{TAG}}
Includes libmpv ([mpv source](https://github.com/mpv-player/mpv/tree/bcde6b93cc), [FFmpeg source](https://github.com/FFmpeg/FFmpeg), [build and scripts](https://github.com/shinchiro/mpv-winbuild-cmake/releases/tag/20261111)) and the Eclipse Temurin Java runtime (see `runtime\legal` in the install folder). Icons include Google's Material Icons (Apache-2.0). Other libraries are listed in the app under Settings, About.
