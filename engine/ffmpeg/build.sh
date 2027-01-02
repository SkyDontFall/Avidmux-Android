#!/usr/bin/env bash
# SPDX-License-Identifier: GPL-3.0-or-later
#
# Builds the FFmpeg shared libraries for arm64-v8a, with dav1d, Opus, LAME, libwebp, x264, x265, SVT-AV1 and libvpx in them.
#
# Hosts: Linux (including WSL2) or MSYS2 on Windows. See README.md next to this file.
# Usage: ANDROID_NDK=/path/to/ndk engine/ffmpeg/build.sh
# Environment:
#   ANDROID_NDK  NDK r28 or newer (required)
#   CMAKE        a CMake 3.16 or newer with ninja next to it (default: the newest one in the Android SDK around the NDK)
#   WORK         scratch directory without spaces (default: /var/tmp/reelseam-ffmpeg)
#   JOBS         parallel jobs (default: number of CPUs)
set -euo pipefail

FFMPEG_VERSION=9.1
FFMPEG_SHA256=1a4d394ae63d190a526cd052eb4415c156b5c5e2df37efab41a7de0b8fde2433
FFMPEG_KEY=FCF986EA15E6E293A5644F10B4322F04D67658D8
DAV1D_VERSION=1.5.5
DAV1D_SHA256=ca96b1d0ba3f01f55de7231d775892b64994ba061aaeeaaa4f662a390b3abf9e
OPUS_VERSION=1.6.1
OPUS_SHA256=6ffcb593207be92584df15b32466ed64bbec99109f007c82205f0194572411a1
LAME_VERSION=4.1
LAME_SHA256=9e429838b6f7d222c1c8b13aba22adf51a3dbb5e85ef835a1a9dc3d17967bb11
WEBP_VERSION=1.6.0
WEBP_SHA256=e4ab7009bf0629fd11982d4c2aa83964cf244cffba7347ecd39019a9e38c4564
X264_COMMIT=b35605ace3ddf7c1a5d67a2eb553f034aef41d55  # the stable branch. x264 has no releases.
X264_SHA256=cd71a7515b0e9a012e1ac9b1f8415bebcaf6fc97d4db32286642ac4c0fbe24f9
X265_VERSION=4.2
X265_SHA256=40b1ea0453e0309f0eba934e0ddf533f8f6295966679e8894e8f1c1c8d5e1210
SVTAV1_VERSION=4.3.0
SVTAV1_SHA256=95ce8fc2381ba707e65ac8b9b2e165915bfbe9cd4d2f7b0f58d64ce31bd98f6d
VPX_VERSION=1.17.0
VPX_SHA256=1020f184046187baa2985dbde38e0691f49c44088bca7a1842b0236c6081dc0a
# For text in the picture. Not in FFmpeg: the engine draws with libass itself. The same versions as MSYS2's on the desktop.
FREETYPE_VERSION=2.15.0
FREETYPE_SHA256=93cd47eb719c325107f2d3cf087d06299e944c3b48a40b55537302304dea1dd5
FRIBIDI_VERSION=1.0.18
FRIBIDI_SHA256=1de5e8073d035388b71d0b2d452b1da1f8caeea8a7702997b401fe1b6250727f
HARFBUZZ_VERSION=15.2.0
HARFBUZZ_SHA256=e2ec49090744383cdbe7df808c1cedaafba06a97be8dc4211fe546ba585f12cb
LIBASS_VERSION=0.17.5
LIBASS_SHA256=2dca25c0e0c837ddf00b52011b3f82cac1e4ddd3ad018227806b0c2288864acc
# For the stabilizer (G2). Not in FFmpeg: the engine uses vid.stab itself. GPL-2.0-or-later. The tag's archive from GitHub.
VIDSTAB_VERSION=1.1.2
VIDSTAB_SHA256=96db34d48a9e3aa13736a48744b56dfb76731ac9bb5193c716de8534c9fd709d
API=29
PAGE_FLAGS="-Wl,-z,max-page-size=16384 -Wl,-z,common-page-size=16384"

HERE="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
WORK="${WORK:-/var/tmp/reelseam-ffmpeg}"
JOBS="${JOBS:-$(nproc)}"
: "${ANDROID_NDK:?set ANDROID_NDK to an NDK r28 or newer}"

die() { echo "error: $*" >&2; exit 1; }
[[ "$WORK" != *" "* ]] || die "WORK must not contain spaces"
[[ -n "${CMAKE:-}" ]] || CMAKE="$(ls -d "$ANDROID_NDK"/../../cmake/*/bin/cmake{,.exe} 2>/dev/null | sort -V | tail -1)"
[[ -x "$CMAKE" ]] || die "no CMake in the Android SDK. Install one there or set CMAKE."
CMAKE="$(cd "$(dirname "$CMAKE")" && pwd)/$(basename "$CMAKE")"

case "$(uname -s)" in
  Linux) HOST_TAG=linux-x86_64; EXE= ;;
  MSYS*)
    HOST_TAG=windows-x86_64; EXE=.exe
    # FFmpeg's configure cannot handle spaces in tool paths, so mount the NDK at a plain path.
    mkdir -p /reelseam-ndk
    mount -f "$(cygpath -m "$ANDROID_NDK")" /reelseam-ndk
    ANDROID_NDK=/reelseam-ndk ;;
  *) die "unsupported host: $(uname -s)" ;;
esac
[[ "$ANDROID_NDK" != *" "* ]] || die "ANDROID_NDK must not contain spaces"
NDK_REVISION="$(sed -n 's/^Pkg.Revision *= *//p' "$ANDROID_NDK/source.properties" | tr -d '\r')"
(( ${NDK_REVISION%%.*} >= 28 )) || die "NDK r28 or newer needed, found $NDK_REVISION"
BIN="$ANDROID_NDK/toolchains/llvm/prebuilt/$HOST_TAG/bin"
TARGET="aarch64-linux-android$API"
[[ -x "$BIN/clang$EXE" ]] || die "no clang in $BIN"

# What the libraries are made from. Taken now, as somebody could edit these files while this runs.
MADE_FROM="$(cd "$HERE" && sha256sum build.sh patches/*.patch | tr -d '*')"

mkdir -p "$WORK/dl" "$WORK/src"
STAGE="$WORK/stage"

fetch() { # url sha256 [name]
  local file="$WORK/dl/${3:-${1##*/}}"
  [[ -f "$file" ]] || { curl -fL --retry 3 -o "$file.part" "$1" && mv "$file.part" "$file"; }
  echo "$2  $file" | sha256sum -c - || die "checksum mismatch: $file"
}

fetch "https://ffmpeg.org/releases/ffmpeg-$FFMPEG_VERSION.tar.xz" "$FFMPEG_SHA256"
fetch "https://downloads.videolan.org/pub/videolan/dav1d/$DAV1D_VERSION/dav1d-$DAV1D_VERSION.tar.xz" "$DAV1D_SHA256"
fetch "https://downloads.xiph.org/releases/opus/opus-$OPUS_VERSION.tar.gz" "$OPUS_SHA256"
fetch "https://downloads.sourceforge.net/project/lame/lame/$LAME_VERSION/lame-$LAME_VERSION.tar.gz" "$LAME_SHA256"
fetch "https://storage.googleapis.com/downloads.webmproject.org/releases/webp/libwebp-$WEBP_VERSION.tar.gz" "$WEBP_SHA256"
fetch "https://code.videolan.org/videolan/x264/-/archive/$X264_COMMIT/x264-$X264_COMMIT.tar.gz" "$X264_SHA256"
fetch "https://bitbucket.org/multicoreware/x265_git/downloads/x265_$X265_VERSION.tar.gz" "$X265_SHA256"
fetch "https://gitlab.com/AOMediaCodec/SVT-AV1/-/archive/v$SVTAV1_VERSION/SVT-AV1-v$SVTAV1_VERSION.tar.gz" "$SVTAV1_SHA256"
fetch "https://github.com/webmproject/libvpx/archive/refs/tags/v$VPX_VERSION.tar.gz" "$VPX_SHA256" "libvpx-$VPX_VERSION.tar.gz"
fetch "https://download.savannah.gnu.org/releases/freetype/freetype-$FREETYPE_VERSION.tar.xz" "$FREETYPE_SHA256"
fetch "https://github.com/fribidi/fribidi/releases/download/v$FRIBIDI_VERSION/fribidi-$FRIBIDI_VERSION.tar.xz" "$FRIBIDI_SHA256"
fetch "https://github.com/harfbuzz/harfbuzz/releases/download/$HARFBUZZ_VERSION/harfbuzz-$HARFBUZZ_VERSION.tar.xz" "$HARFBUZZ_SHA256"
fetch "https://github.com/libass/libass/releases/download/$LIBASS_VERSION/libass-$LIBASS_VERSION.tar.xz" "$LIBASS_SHA256"
fetch "https://github.com/georgmartius/vid.stab/archive/refs/tags/v$VIDSTAB_VERSION.tar.gz" "$VIDSTAB_SHA256" "vid.stab-$VIDSTAB_VERSION.tar.gz"

if command -v gpg >/dev/null; then
  export GNUPGHOME="$WORK/gnupg"; mkdir -p "$GNUPGHOME"; chmod 700 "$GNUPGHOME"
  curl -fsL https://ffmpeg.org/ffmpeg-devel.asc | gpg --batch --quiet --import
  curl -fsL -o "$WORK/dl/ffmpeg.asc" "https://ffmpeg.org/releases/ffmpeg-$FFMPEG_VERSION.tar.xz.asc"
  gpg --batch --status-fd 1 --verify "$WORK/dl/ffmpeg.asc" "$WORK/dl/ffmpeg-$FFMPEG_VERSION.tar.xz" 2>/dev/null \
    | grep -q "VALIDSIG $FFMPEG_KEY" || die "FFmpeg signature check failed"
  echo "FFmpeg signature OK ($FFMPEG_KEY)"
else
  echo "gpg not found: relying on the pinned SHA-256"
fi

rm -rf "$WORK/src" "$STAGE"; mkdir -p "$WORK/src" "$STAGE"
tar -xf "$WORK/dl/ffmpeg-$FFMPEG_VERSION.tar.xz" -C "$WORK/src" &
tar -xf "$WORK/dl/dav1d-$DAV1D_VERSION.tar.xz" -C "$WORK/src" &
tar -xf "$WORK/dl/opus-$OPUS_VERSION.tar.gz" -C "$WORK/src" &
tar -xf "$WORK/dl/lame-$LAME_VERSION.tar.gz" -C "$WORK/src" &
tar -xf "$WORK/dl/libwebp-$WEBP_VERSION.tar.gz" -C "$WORK/src" &
tar -xf "$WORK/dl/x264-$X264_COMMIT.tar.gz" -C "$WORK/src" &
tar -xf "$WORK/dl/x265_$X265_VERSION.tar.gz" -C "$WORK/src" &
tar -xf "$WORK/dl/SVT-AV1-v$SVTAV1_VERSION.tar.gz" -C "$WORK/src" &
tar -xf "$WORK/dl/libvpx-$VPX_VERSION.tar.gz" -C "$WORK/src" &
tar -xf "$WORK/dl/vid.stab-$VIDSTAB_VERSION.tar.gz" -C "$WORK/src" &
for t in freetype-$FREETYPE_VERSION fribidi-$FRIBIDI_VERSION harfbuzz-$HARFBUZZ_VERSION libass-$LIBASS_VERSION; do tar -xf "$WORK/dl/$t.tar.xz" -C "$WORK/src" & done
wait

# --- dav1d: static, linked into libavcodec. FFmpeg's own av1 decoder is hardware-only. ---
cat > "$WORK/cross.ini" <<INI
[binaries]
c = ['$BIN/clang$EXE', '--target=$TARGET']
cpp = ['$BIN/clang++$EXE', '--target=$TARGET']
pkg-config = 'pkg-config'
ar = '$BIN/llvm-ar$EXE'
strip = '$BIN/llvm-strip$EXE'
[host_machine]
system = 'android'
cpu_family = 'aarch64'
cpu = 'aarch64'
endian = 'little'
INI
cd "$WORK/src/dav1d-$DAV1D_VERSION"
meson setup build --cross-file "$WORK/cross.ini" --prefix "$STAGE" --libdir lib \
  --default-library static --buildtype release -Db_staticpic=true \
  -Denable_tools=false -Denable_tests=false
ninja -C build -j "$JOBS" install

# --- Opus and LAME: static as well. FFmpeg has decoders for both formats, so only the encoders are used. ---
cd "$WORK/src/opus-$OPUS_VERSION"
meson setup build --cross-file "$WORK/cross.ini" --prefix "$STAGE" --libdir lib \
  --default-library static --buildtype release -Db_staticpic=true \
  -Dtests=disabled -Ddocs=disabled -Dextra-programs=disabled
ninja -C build -j "$JOBS" install

configure_static() { # log options...
  local log="$WORK/$1.log"; shift
  ./configure --host=aarch64-linux-android --prefix="$STAGE" --disable-shared --enable-static --with-pic --disable-dependency-tracking \
    CC="$BIN/clang$EXE --target=$TARGET" AR="$BIN/llvm-ar$EXE" RANLIB="$BIN/llvm-ranlib$EXE" \
    NM="$BIN/llvm-nm$EXE" STRIP="$BIN/llvm-strip$EXE" CFLAGS="-O2" "$@" > "$log" 2>&1 \
    || { tail -30 "$log" >&2; die "configure failed, see $log"; }
}
cd "$WORK/src/lame-$LAME_VERSION"
configure_static lame --disable-frontend --disable-decoder
make -C libmp3lame -j "$JOBS"
make -C libmp3lame install
make -C include install

# --- libwebp: static, for writing animated WebP. FFmpeg reads WebP by itself. ---
cd "$WORK/src/libwebp-$WEBP_VERSION"
configure_static webp --enable-libwebpmux --disable-libwebpdemux --disable-libwebpdecoder --disable-gl --disable-sdl \
  --disable-png --disable-jpeg --disable-tiff --disable-gif --disable-wic
make -C sharpyuv -j "$JOBS" install
make -C src -j "$JOBS" install

# --- x264: 8 bits only, as no phone plays H.264 with 10 bits in hardware. ---
cd "$WORK/src/x264-$X264_COMMIT"
CC="$BIN/clang$EXE --target=$TARGET" AS="$BIN/clang$EXE --target=$TARGET" AR="$BIN/llvm-ar$EXE" RANLIB="$BIN/llvm-ranlib$EXE" \
  STRIP="$BIN/llvm-strip$EXE" STRINGS="$BIN/llvm-strings$EXE" \
  ./configure --host=aarch64-linux-android --prefix="$STAGE" --enable-static --enable-pic --disable-cli --disable-opencl \
  --bit-depth=8 --chroma-format=420 > "$WORK/x264.log" 2>&1 || { tail -30 "$WORK/x264.log" >&2; die "configure failed, see $WORK/x264.log"; }
grep -q '^asm: *yes' "$WORK/x264.log" || die "x264 without assembly is far too slow"
make -j "$JOBS" install-lib-static

# --- libvpx: only its VP9 encoder. FFmpeg decodes VP9 by itself. ---
cd "$WORK/src/libvpx-$VPX_VERSION"
CC="$BIN/clang$EXE --target=$TARGET" CXX="$BIN/clang++$EXE --target=$TARGET" AS="$BIN/clang$EXE --target=$TARGET" \
  LD="$BIN/clang$EXE --target=$TARGET" AR="$BIN/llvm-ar$EXE" NM="$BIN/llvm-nm$EXE" STRIP="$BIN/llvm-strip$EXE" \
  ./configure --target=arm64-android-gcc --prefix="$STAGE" --enable-static --disable-shared --enable-pic --disable-examples --disable-tools \
  --disable-docs --disable-unit-tests --disable-webm-io --disable-libyuv --disable-vp8 --disable-vp9-decoder --enable-vp9-highbitdepth \
  --enable-runtime-cpu-detect --disable-realtime-only > "$WORK/vpx.log" 2>&1 || { tail -30 "$WORK/vpx.log" >&2; die "configure failed, see $WORK/vpx.log"; }
make -j "$JOBS" install

# --- x265 and SVT-AV1: built with CMake, which may be a Windows program that wants paths in its own way. ---
native() { if [[ -n "$EXE" ]]; then cygpath -m "$1"; else echo "$1"; fi; }
NINJA="$(dirname "$CMAKE")/ninja$EXE"
cmake_static() { # source build options...
  local from="$1" to="$2"; shift 2
  # CMake hands the compiler full paths, which end up in the libraries (__FILE__) with the name of the user in them.
  local map="\"-ffile-prefix-map=$(native "$WORK")=.\" \"-ffile-prefix-map=$(native "$ANDROID_NDK")=ndk\""
  # llvm-ar: SVT-AV1 looks for it in PATH.
  PATH="$PATH:$BIN" "$CMAKE" -S "$from" -B "$to" -G Ninja -DCMAKE_MAKE_PROGRAM="$(native "$NINJA")" \
    -DCMAKE_TOOLCHAIN_FILE="$(native "$ANDROID_NDK/build/cmake/android.toolchain.cmake")" -DANDROID_ABI=arm64-v8a \
    -DANDROID_PLATFORM="$API" -DANDROID_STL=c++_static -DCMAKE_BUILD_TYPE=Release -DCMAKE_POLICY_VERSION_MINIMUM=3.5 \
    -DCMAKE_INSTALL_PREFIX="$(native "$STAGE")" -DCMAKE_INSTALL_LIBDIR=lib \
    -DCMAKE_C_FLAGS="$map" -DCMAKE_CXX_FLAGS="$map" "$@"
  PATH="$PATH:$BIN" "$NINJA" -C "$to" -j "$JOBS"
}
cd "$WORK/src/x265_$X265_VERSION"
# x265 does not know that it can ask Android what the processor can do. Without asking, it uses SVE on phones that have none.
grep -q 'CMAKE_SYSTEM_NAME MATCHES "Linux|Darwin|Windows"' source/CMakeLists.txt || die "x265 looks for the processor's features in another way now"
sed -i 's/CMAKE_SYSTEM_NAME MATCHES "Linux|Darwin|Windows"/CMAKE_SYSTEM_NAME MATCHES "Android|Linux|Darwin|Windows"/' source/CMakeLists.txt
X265=(-DENABLE_SHARED=OFF -DENABLE_CLI=OFF -DENABLE_PIC=ON -DENABLE_LIBNUMA=OFF -DCROSS_COMPILE_ARM64=ON "-DASM_FLAGS=--target=$TARGET")
# Each build knows one bit depth. The one for 8 bits hands 10 bits over to the other, but only if EXTRA_LIB names it.
cmake_static source build10 "${X265[@]}" -DHIGH_BIT_DEPTH=ON -DEXPORT_C_API=OFF
cmake_static source build8 "${X265[@]}" -DEXTRA_LIB=x265_main10 -DLINKED_10BIT=ON
grep -q -e '-DLINKED_10BIT=1' build8/build.ninja || die "x265 would not know its part for 10 bits"
"$NINJA" -C build8 install
cp build10/libx265.a "$STAGE/lib/libx265_main10.a"
for b in build8 build10; do grep -q '^AARCH64_RUNTIME_CPU_DETECT:BOOL=ON' $b/CMakeCache.txt || die "x265 would not ask what the processor can do"; done
# x265 names libraries here that do not exist for Android.
sed -i -e 's/^Libs:.*/Libs: -L${libdir} -lx265 -lx265_main10 -lc++_static -lc++abi -lm -ldl/' -e '/^Libs.private:/d' "$STAGE/lib/pkgconfig/x265.pc"
cd "$WORK/src/SVT-AV1-v$SVTAV1_VERSION"
cmake_static . build -DBUILD_SHARED_LIBS=OFF -DBUILD_APPS=OFF -DBUILD_TESTING=OFF -DSVT_AV1_LTO=OFF
"$NINJA" -C build install
# CMake wrote down its own way of naming this folder, and that can contain spaces, which FFmpeg's configure cannot handle.
sed -i "s|^prefix=.*|prefix=$STAGE|" "$STAGE/lib/pkgconfig/x265.pc" "$STAGE/lib/pkgconfig/SvtAv1Enc.pc"

# --- libass with FreeType, FriBidi and HarfBuzz, for text: static, linked into the engine. No font search: the app brings its font. ---
meson_static() { # folder options...
  local dir="$1"; shift
  cd "$WORK/src/$dir"
  PKG_CONFIG_LIBDIR="$STAGE/lib/pkgconfig" meson setup build --cross-file "$WORK/cross.ini" --prefix "$STAGE" --libdir lib \
    --default-library static --buildtype release -Db_staticpic=true "$@" > "$WORK/$dir.log" 2>&1 || { tail -30 "$WORK/$dir.log" >&2; die "meson failed, see $WORK/$dir.log"; }
  ninja -C build -j "$JOBS" install >> "$WORK/$dir.log" 2>&1 || { tail -30 "$WORK/$dir.log" >&2; die "build failed, see $WORK/$dir.log"; }
}
meson_static "freetype-$FREETYPE_VERSION" -Dbrotli=disabled -Dbzip2=disabled -Dharfbuzz=disabled -Dpng=disabled -Dzlib=disabled -Dtests=disabled
meson_static "fribidi-$FRIBIDI_VERSION" -Ddeprecated=false -Ddocs=false -Dbin=false -Dtests=false
meson_static "harfbuzz-$HARFBUZZ_VERSION" -Dfreetype=enabled -Dglib=disabled -Dgobject=disabled -Dcairo=disabled -Dchafa=disabled \
  -Dpng=disabled -Dzlib=disabled -Dicu=disabled -Draster=disabled -Dvector=disabled -Dgpu=disabled -Dsubset=disabled -Dtests=disabled \
  -Dintrospection=disabled -Ddocs=disabled -Dutilities=disabled
meson_static "libass-$LIBASS_VERSION" -Dfontconfig=disabled -Drequire-system-font-provider=false -Dlibunibreak=disabled -Dasm=enabled \
  -Dtest=disabled -Dcompare=disabled -Dprofile=disabled -Dfuzz=disabled -Dcheckasm=disabled
grep -q "FRIBIDI\|fribidi" "$STAGE/lib/pkgconfig/libass.pc" || die "libass is without FriBidi"

# --- vid.stab, for the stabilizer: static, linked into the engine. Without OpenMP; its SSE2 code is for x86 only. ---
cd "$WORK/src/vid.stab-$VIDSTAB_VERSION"
cmake_static . build -DBUILD_SHARED_LIBS=OFF -DUSE_OMP=OFF
"$NINJA" -C build install
grep -q "USE_SSE2" build/build.ninja && die "vid.stab would use x86 code"

# --- FFmpeg ---
join() { local IFS=,; echo "$*"; }
DEMUXERS=(mov matroska mpegts avi flv asf mpegps mxf mp3 aac flac wav ogg ac3 eac3 srt ass webvtt
  gif apng webp_anim  # layers
  mpegvideo m4v h264 hevc dts truehd loas)  # MPG, VOB and TS files often do not name their codecs. FFmpeg recognizes them with these.
MUXERS=(mp4 mov matroska matroska_audio flv mpegts mpeg2vob h264 hevc gif webp ipod mp3 ac3 eac3 flac ogg wav)
VIDEO_DECODERS=(h264 hevc mpeg1video mpeg2video mpeg4 msmpeg4v2 msmpeg4v3 vp8 vp9 libdav1d
  flv vp6 vp6a vp6f wmv1 wmv2 wmv3 vc1 mjpeg prores dnxhd png webp bmp tiff gif apng webp_anim
  h264_mediacodec hevc_mediacodec mpeg2_mediacodec mpeg4_mediacodec vp9_mediacodec av1_mediacodec)
AUDIO_DECODERS=(aac aac_latm ac3 eac3 mp1 mp2 mp3 opus vorbis flac alac dca mlp truehd
  wmav1 wmav2 wmapro speex nellymoser adpcm_swf
  pcm_alaw pcm_mulaw pcm_u8 pcm_s8 pcm_s16le pcm_s16be pcm_s24le pcm_s24be pcm_s32le pcm_s32be
  pcm_f32le pcm_f32be pcm_f64le pcm_bluray pcm_dvd adpcm_ms adpcm_ima_wav)
SUBTITLE_DECODERS=(subrip ass movtext webvtt text)
ENCODERS=(h264_mediacodec hevc_mediacodec av1_mediacodec vp9_mediacodec libx264 libx265 libsvtav1 libvpx_vp9 png gif libwebp_anim aac ac3 flac pcm_s16le pcm_s24le libopus libmp3lame
  subrip ass movtext)
PARSERS=(h264 hevc mpegvideo mpeg4video vc1 vp8 vp9 av1 mjpeg dnxhd aac aac_latm ac3 dca flac mlp mpegaudio opus vorbis png
  gif)  # its demuxer hands out blocks of bytes, not pictures
# buffer, buffersink, abuffer and abuffersink are always built in.
FILTERS=(scale pad format transpose hflip vflip setsar
  fps split palettegen paletteuse setparams aformat aresample atrim asetpts anull null
  bwdif atadenoise unsharp lut3d acompressor equalizer bass treble atempo arnndn)  # for effects

cd "$WORK/src/ffmpeg-$FFMPEG_VERSION"
for p in "$HERE"/patches/*.patch; do
  if command -v patch >/dev/null; then patch -p1 --forward < "$p"; else git -c core.autocrlf=false apply -p1 "$p"; fi || die "$p does not apply"; done
export PKG_CONFIG_LIBDIR="$STAGE/lib/pkgconfig"
CONFIGURE=(
  --prefix="$STAGE" --enable-cross-compile --target-os=android --arch=aarch64 --cpu=armv8-a
  --cc="$BIN/clang$EXE --target=$TARGET" --cxx="$BIN/clang++$EXE --target=$TARGET"
  --ar="$BIN/llvm-ar$EXE" --nm="$BIN/llvm-nm$EXE" --ranlib="$BIN/llvm-ranlib$EXE"
  --strip="$BIN/llvm-strip$EXE" --host-cc=gcc --pkg-config=pkg-config --pkg-config-flags=--static
  --extra-ldflags="$PAGE_FLAGS -Wl,--gc-sections -L$STAGE/lib"  # leaves out what nothing uses, about 0.9 MB
  --enable-shared --disable-static --enable-pic
  --enable-gpl --enable-version3 --disable-nonfree
  --disable-autodetect --enable-jni --enable-mediacodec --enable-zlib --enable-libdav1d
  --enable-libopus --enable-libmp3lame --enable-libwebp --enable-libx264 --enable-libx265 --enable-libsvtav1 --enable-libvpx --extra-cflags="-I$STAGE/include"
  --disable-programs --disable-doc --disable-avdevice --disable-network --disable-debug
  --disable-everything --enable-protocol=file,fd,pipe --enable-bsfs
  --enable-demuxer="$(join "${DEMUXERS[@]}")" --enable-muxer="$(join "${MUXERS[@]}")"
  --enable-decoder="$(join "${VIDEO_DECODERS[@]}" "${AUDIO_DECODERS[@]}" "${SUBTITLE_DECODERS[@]}")"
  --enable-encoder="$(join "${ENCODERS[@]}")" --enable-parser="$(join "${PARSERS[@]}")"
  --enable-filter="$(join "${FILTERS[@]}")"
)
./configure "${CONFIGURE[@]}" | tee "$WORK/configure.log" || { tail -40 ffbuild/config.log >&2; die "configure failed"; }

# configure silently ignores names it does not know, so check every component asked for.
missing=()
need() { # suffix names...
  local suffix="$1" n; shift
  for n in "$@"; do
    grep -q "^#define CONFIG_${n^^}_$suffix 1" config_components.h || missing+=("${n}_${suffix,,}")
  done
}
need DEMUXER "${DEMUXERS[@]}"; need MUXER "${MUXERS[@]}"; need ENCODER "${ENCODERS[@]}"
need DECODER "${VIDEO_DECODERS[@]}" "${AUDIO_DECODERS[@]}" "${SUBTITLE_DECODERS[@]}"; need PARSER "${PARSERS[@]}"
need FILTER "${FILTERS[@]}"
need BSF h264_mp4toannexb hevc_mp4toannexb aac_adtstoasc extract_extradata h264_metadata hevc_metadata av1_metadata vp9_metadata
need PROTOCOL fd
(( ${#missing[@]} == 0 )) || die "missing from this configuration: ${missing[*]}"
grep -q '^#define FFMPEG_LICENSE "GPL version 3 or later"' config.h || die "unexpected license"
grep -q '^#define CONFIG_NONFREE 0' config.h || die "nonfree is enabled"

make -j "$JOBS"
make install

# --- check and copy out ---
JNILIBS="$HERE/../src/main/jniLibs/arm64-v8a"
rm -rf "$HERE/out"; mkdir -p "$HERE/out" "$JNILIBS"
cp -r "$STAGE/include" "$HERE/out/include"
mkdir -p "$HERE/out/lib"
for lib in ass harfbuzz fribidi freetype vidstab; do cp "$STAGE/lib/lib$lib.a" "$HERE/out/lib/"; done
for lib in avutil swresample swscale avcodec avformat avfilter; do
  so="$STAGE/lib/lib$lib.so"
  while read -r align; do
    (( align >= 0x4000 )) || die "$so is not 16 KB aligned ($align)"
  done < <("$BIN/llvm-readelf$EXE" -lW "$so" | awk '$1=="LOAD"{sub(/\r$/,"",$NF); print $NF}')
  "$BIN/llvm-strip$EXE" --strip-unneeded -o "$WORK/lib$lib.so" "$so"
  # A release is public. Only on Windows: on Linux, FFmpeg notes its own command line, with the folder of the NDK.
  [[ -z "$EXE" ]] || ! grep -qaiF "$(cygpath -m -F 40)" "$WORK/lib$lib.so" || die "lib$lib.so names the folder of the user"
  cp "$WORK/lib$lib.so" "$JNILIBS/"
done
{ echo "FFmpeg $FFMPEG_VERSION"; echo "dav1d $DAV1D_VERSION"; echo "Opus $OPUS_VERSION"; echo "LAME $LAME_VERSION"; echo "libwebp $WEBP_VERSION"
  echo "x264 $X264_COMMIT"; echo "x265 $X265_VERSION"; echo "SVT-AV1 $SVTAV1_VERSION"; echo "libvpx $VPX_VERSION"
  echo "FreeType $FREETYPE_VERSION"; echo "FriBidi $FRIBIDI_VERSION"; echo "HarfBuzz $HARFBUZZ_VERSION"; echo "libass $LIBASS_VERSION"; echo "vid.stab $VIDSTAB_VERSION"; echo "NDK $NDK_REVISION"
  echo "sources: https://ffmpeg.org/releases/ https://downloads.videolan.org/pub/videolan/dav1d/"
  echo "  https://downloads.xiph.org/releases/opus/ https://sourceforge.net/projects/lame/files/lame/"
  echo "  https://storage.googleapis.com/downloads.webmproject.org/releases/webp/ https://code.videolan.org/videolan/x264"
  echo "  https://bitbucket.org/multicoreware/x265_git https://gitlab.com/AOMediaCodec/SVT-AV1 https://github.com/webmproject/libvpx"
  echo "  https://download.savannah.gnu.org/releases/freetype/ https://github.com/fribidi/fribidi https://github.com/harfbuzz/harfbuzz https://github.com/libass/libass"
  echo "  https://github.com/georgmartius/vid.stab"
  echo "SHA-256 of what they were made from, and of the libraries. testclips/phone_tests.py compares them:"
  echo "$MADE_FROM"
  (cd "$JNILIBS" && sha256sum lib*.so | tr -d '*')
} > "$HERE/out/BUILD_INFO.txt"
echo "Done. All LOAD segments are 16 KB aligned:"; ls -l "$JNILIBS"
