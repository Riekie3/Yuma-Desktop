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
so the playing checks are run on the owner's PC instead.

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

## Using it

`gradlew :brain:fetchSmallLibmpv` (in `desktop/`, needs `gh` signed in) downloads the artifact once,
checks the SHA-256 and puts it in `desktop/rust/target/libmpv/` (not in git). Nothing runs this task
by itself. Once the folder holds the DLL, the tests, the bridge scenarios and the Rust program use it
in place of 1.5.0's; delete the folder to go back.

## To decide at release time (owner)

The artifact expires on 2027-03-30, and a release or tag was not allowed here. The installer (R8.5)
and the release workflow need a place to get the file from:

1. The release workflow builds it again with this workflow and packs that result (nothing to store;
   the checksum is that build's own, and a release takes about as long again).
2. The file is attached to the 2.0.0 release itself, and later builds take it from there.
3. The owner keeps a copy somewhere else and the workflow downloads it from there.
