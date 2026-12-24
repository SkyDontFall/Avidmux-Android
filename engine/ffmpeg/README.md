# Building FFmpeg

`build.sh` downloads FFmpeg 9.1, dav1d 1.5.5, Opus 1.6.1, LAME 4.1 and libwebp 1.6.0 from their official sites, checks the pinned SHA-256
sums (and FFmpeg's release signature when `gpg` is available), cross-compiles for arm64-v8a, checks
that every requested component is present and that the libraries are aligned for 16 KB pages.

dav1d is needed because FFmpeg's own AV1 decoder only drives hardware, while exact frame grabs need
software decoding. Opus and LAME encode sound, libwebp encodes animated WebP. All four are static libraries inside libavcodec.

## Linux or WSL2

    sudo apt install build-essential patch meson ninja-build pkg-config curl xz-utils gnupg
    ANDROID_NDK=/path/to/linux/ndk engine/ffmpeg/build.sh

## Windows with MSYS2 (the setup used so far)

In an "MSYS" shell:

    pacman -S make diffutils patch pkgconf gcc meson ninja
    ANDROID_NDK="/c/path/to/ndk" engine/ffmpeg/build.sh

The patches need `patch`, or `git` on the PATH of that shell.

The Linux path of the script has not been run yet.

Output: `engine/src/main/jniLibs/arm64-v8a/*.so` and `engine/ffmpeg/out/include` (both git-ignored).
