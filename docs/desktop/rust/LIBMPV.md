# The small libmpv (R8.4)

`libmpv-2.dll` is the part that plays the sound. The one 1.5.0 uses is a full media player with
video, subtitles and hundreds of formats. This one is built from the same player source with only
what Yuma plays.

## The file

| | 1.5.0's file | Sound only |
|---|---|---|
| Size | 121,789,952 bytes | 14,711,296 bytes |
| SHA-256 | `88504ee5…` (checked by `fetchLibmpv` in `app/`) | `67881d5282de32322466552b91d4b0bea242794cc05ff5c3638ec767c9c66d36` |
| Needs | Windows | Windows only (every DLL it asks for is part of Windows) |

Built by [libmpv-audio.yml](../../../.github/workflows/libmpv-audio.yml), GitHub Actions run
[52690462226](https://github.com/Riekie3/Yuma-Desktop/actions/runs/52690462226), artifact
`libmpv-audio` (6.1 MB zipped, **expires 2027-03-30**).

**That run shows red.** The DLL built and was saved; the step after it, which plays test sounds,
stopped on all five checks with `option load-scripts: option not found`. The test script demanded an
option the player itself only warns about. The script is fixed; the build's three tries are used up,
so the playing checks were run on the owner's PC instead (the owner allowed the download).

## What was tried (2026-12-30, silent, `tools/libmpv_check.py`)

- **All passed:** eight formats (WebM and Ogg Opus, AAC, Vorbis, MP3, FLAC, ALAC, WAV) played to the
  end, then seek, double speed and the volume filters; two 4-minute songs (WebM/Opus, MP4/AAC) to the
  end; skip silence (9.0 s with a 3 s gap played in 6.2 s); `http` on this PC with a request header
  and a byte range; `https` from the internet (a 3-second test tone); a bad certificate is refused.
- **Not tried:** YouTube (this network blocks it), a real sound device, a connection that drops.
- The player logs three warnings at start (`load-scripts`, `ytdl`, `osc`: "option not found"): there
  is no scripting in this library, so there is nothing for them to switch off.
- A proxy or private DNS setting does not reach the library: the app relays the song through this PC
  then (`network/StreamRelay.kt`), as before.

## Exact sources and licences

| Part | Version | Commit | Licence |
|---|---|---|---|
| [mpv](https://github.com/mpv-player/mpv) | 0.42.0 (the same commit as 1.5.0's file) | `bcde6b93cca4d128d84e1a60d1a6db2cd81c889e` | GPL-2.0-or-later |
| [FFmpeg](https://github.com/FFmpeg/FFmpeg) | 9.1, built without `--enable-gpl` | `74e4393595cf2b5857f0da925c4e0dd74ea306e5` | LGPL-2.1-or-later |
| [libplacebo](https://github.com/haasn/libplacebo) | 7.387.0 | `275f7dea27924cdd34ab2e6c20e448b6bc4fab65` | LGPL-2.1-or-later |
| [libass](https://github.com/libass/libass) | 0.17.5 | `4a05d8127f525943ebf45fdc6497c9e665947f0d` | ISC |
| [FreeType](https://github.com/freetype/freetype) | 2.15.0 | `37515cf56ba3349656049edbed89ffc6f6466f2d` | FreeType License or GPL-2.0 |
| [FriBidi](https://github.com/fribidi/fribidi) | 1.0.18 | `15393e4937aa95bcf865d92143735746aeb654fa` | LGPL-2.1-or-later |
| [HarfBuzz](https://github.com/harfbuzz/harfbuzz) | 15.2.0 | `ed51d202cfd0c29372d3ee056eb0dc715688a410` | Old MIT |
| [zlib](https://github.com/madler/zlib) | 1.3.2 | `da607da739fa6047df13e66a2af6b8bec7c2a498` | zlib |

mpv cannot be built without libplacebo and libass, even for sound only; FreeType, FriBidi and
HarfBuzz come with libass. Compiler: MSYS2 UCRT64, gcc 16.2.0 (its runtime is inside the DLL).

The artifact holds the DLL, `SOURCES.txt` (the list above), `SHA256SUMS.txt`, the workflow file and
the licence texts. The About page names the parts and their licences. Whoever gets the program must
be able to get the sources: the commits above and the workflow file are public in this repository.

## What is in it

- **Formats:** Opus, AAC, Vorbis, MP3, FLAC, ALAC and plain WAV sound, in WebM/Matroska, MP4/M4A,
  Ogg, MP3, FLAC, WAV and AAC files.
- **Addresses:** files, `http`, `https` (Windows' own secure connection), through an HTTP proxy.
- **Sound filters:** volume, limiter, skip silence, `dynaudnorm`, resampling.
- **Output:** Windows sound (WASAPI).
- **Left out:** video, subtitles on screen, scripts, discs, devices, every other format.

**One difference from 1.5.0's file:** that one fetches web addresses with libcurl; this one with
FFmpeg's own `http` and Windows' secure connection, as the plan says. It has not been tried against
YouTube.

## Before and after

The library alone, a 4-minute song looping for 120 s, two rounds each:

| | 1.5.0's | Sound only |
|---|---|---|
| Memory added, private working set | 6.3 to 7.4 MB | 1.6 to 2.9 MB |
| Memory added, private bytes | 18.2 to 19.1 MB | 3.6 to 4.9 MB |
| Processor, WebM/Opus, share of one core | 1.20 and 1.40 % | 1.49 and 1.38 % |
| Processor, MP4/AAC | 0.94 and 0.94 % | 1.38 and 0.70 % |

The whole program (`measure.ps1 -Files`, hidden window, local Opus files):

| | 1.5.0's | Sound only |
|---|---|---|
| Memory playing, private working set | 133 to 138 MB | 128 to 132 MB |
| Private bytes playing | 213 to 221 MB | 197 to 206 MB |
| Memory minimised | 136 to 139 MB | 131 to 132 MB |
| Processor playing, 5-minute runs | 1.46 and 1.87 % | 2.11 and 1.77 % |
| Processor minimised, 5-minute runs | 1.01 % (one run) | 1.23 % (one run) |
| Processor playing / minimised, 60 s holds | 1.97 / 1.29 % | 1.73 / 1.34 % |

- **Memory:** a real saving, about 5 MB of private working set and 15 MB of private bytes.
- **Processor:** no difference that can be told apart; runs of the same library differ by more.
- **The processor targets (2.5 % playing, 1.5 % minimised) are not shown to be met.** Every run today
  was under them, **also with 1.5.0's library**, while session 23 measured 3.8 % and 2.6 to 3.0 % the
  same way with that library. Why the days differ is not explained.

## Using it

`gradlew :brain:fetchSmallLibmpv` (in `desktop/`, needs `gh` signed in) downloads the artifact once,
checks the SHA-256 and puts it in `desktop/rust/target/libmpv/` (not in git). Nothing runs this task
by itself. Once the folder holds the DLL, the tests, the bridge scenarios and the Rust program use it
in place of 1.5.0's; delete the folder to go back.

## Where releases get it

The artifact expires on 2027-03-30. Since 2.0.0 the file is attached to the release
(`libmpv-audio.zip`), and the release workflow takes it from there (choice 2 below). The choices
were:

1. The release workflow builds it again with this workflow and packs that result (nothing to store;
   the checksum is that build's own, and a release takes about as long again).
2. The file is attached to the 2.0.0 release itself, and later builds take it from there.
3. The owner keeps a copy somewhere else and the workflow downloads it from there.
