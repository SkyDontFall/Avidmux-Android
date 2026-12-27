# Building FFmpeg

`build.sh` downloads FFmpeg 9.1, dav1d 1.5.5, Opus 1.6.1, LAME 4.1, libwebp 1.6.0, x264, x265 4.2, SVT-AV1 4.3.0, libvpx 1.17.0
and the four libraries for text below
from their official sites, checks the pinned SHA-256
sums (and FFmpeg's release signature when `gpg` is available), cross-compiles for arm64-v8a, checks
that every requested component is present and that the libraries are aligned for 16 KB pages.

dav1d is needed because FFmpeg's own AV1 decoder only drives hardware, while exact frame grabs need
software decoding. Opus and LAME encode sound, libwebp encodes animated WebP, and x264, x265, SVT-AV1 and libvpx encode video.
All of them are static libraries inside libavcodec.

| Library | Its size in libavcodec, about |
|---|---|
| x264, 8 bits | 0.6 MB |
| x265, 8 and 10 bits | 6.6 MB |
| SVT-AV1, 8 and 10 bits | 3.4 MB |
| libvpx, only the VP9 encoder, 8 and 10 bits | 1.8 MB |

All FFmpeg libraries together have 24.5 MB.

For text in the picture, `build.sh` also makes FreeType 2.15.0, FriBidi 1.0.18, HarfBuzz 15.2.0 and libass 0.17.5, the same
versions as MSYS2 has for the desktop tests. They are static libraries in `out/lib` that the engine links, not FFmpeg: the engine
draws libass's pictures itself, with the depth of the output. FreeType is built without zlib, PNG, Brotli and HarfBuzz, HarfBuzz
with only what libass needs, and libass without font search, as the app brings its one font (Noto Sans in
`engine/src/main/assets/fonts`) and gives it to libass. libass also leaves out libunibreak, so long lines break only at spaces.

For the stabilizer, `build.sh` also makes vid.stab 1.1.2 (GPL-2.0-or-later), from the archive of its tag on GitHub, as a static
library that the engine links. It finds and smooths how the camera moves; the engine moves the frames itself, so that 10 bits stay
10 bits. It is built without OpenMP, and its SSE2 code is for x86 only. MSYS2 makes its desktop library from a commit near this tag.

x264 has no releases, so `build.sh` names a commit of its stable branch.

`patches/` has four changes to FFmpeg: `0001` reads how the phone's encoder wants its pictures laid out, `0002` lets the phone's
AV1 encoder take 10 bits, `0003` keeps the distance of keyframes that was asked for, and `0004` lets the phone's decoders
give 10 bits.

## Linux or WSL2

    sudo apt install build-essential patch perl meson ninja-build pkg-config curl xz-utils gnupg
    ANDROID_NDK=/path/to/linux/ndk engine/ffmpeg/build.sh

## Windows with MSYS2 (the setup used so far)

In an "MSYS" shell:

    pacman -S make diffutils patch perl pkgconf gcc meson ninja
    ANDROID_NDK="/c/path/to/ndk" engine/ffmpeg/build.sh

The patches need `patch`, or `git` on the PATH of that shell. `perl` must be the one of MSYS2: that of Git for Windows does not know
its folders.

On both, x265 and SVT-AV1 need CMake with ninja next to it. The script takes the newest one in the Android SDK that the NDK belongs to;
set `CMAKE` to use another one.

The Linux path of the script has not been run yet.

Output: `engine/src/main/jniLibs/arm64-v8a/*.so`, `engine/ffmpeg/out/include` and `engine/ffmpeg/out/lib` (all git-ignored).
