#!/usr/bin/env bash
# SPDX-License-Identifier: GPL-3.0-or-later
#
# Builds the FFmpeg shared libraries (with dav1d linked in) for arm64-v8a.
#
# Hosts: Linux (including WSL2) or MSYS2 on Windows. See README.md next to this file.
# Usage: ANDROID_NDK=/path/to/ndk engine/ffmpeg/build.sh
# Environment:
#   ANDROID_NDK  NDK r28 or newer (required)
#   WORK         scratch directory without spaces (default: /var/tmp/avidmux-ffmpeg)
#   JOBS         parallel jobs (default: number of CPUs)
set -euo pipefail

FFMPEG_VERSION=9.1
FFMPEG_SHA256=1a4d394ae63d190a526cd052eb4415c156b5c5e2df37efab41a7de0b8fde2433
FFMPEG_KEY=FCF986EA15E6E293A5644F10B4322F04D67658D8
DAV1D_VERSION=1.5.5
DAV1D_SHA256=ca96b1d0ba3f01f55de7231d775892b64994ba061aaeeaaa4f662a390b3abf9e
API=29
PAGE_FLAGS="-Wl,-z,max-page-size=16384 -Wl,-z,common-page-size=16384"

HERE="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
WORK="${WORK:-/var/tmp/avidmux-ffmpeg}"
JOBS="${JOBS:-$(nproc)}"
: "${ANDROID_NDK:?set ANDROID_NDK to an NDK r28 or newer}"

die() { echo "error: $*" >&2; exit 1; }
[[ "$WORK" != *" "* ]] || die "WORK must not contain spaces"

case "$(uname -s)" in
  Linux) HOST_TAG=linux-x86_64; EXE= ;;
  MSYS*)
    HOST_TAG=windows-x86_64; EXE=.exe
    # FFmpeg's configure cannot handle spaces in tool paths, so mount the NDK at a plain path.
    mkdir -p /avidmux-ndk
    mount -f "$(cygpath -m "$ANDROID_NDK")" /avidmux-ndk
    ANDROID_NDK=/avidmux-ndk ;;
  *) die "unsupported host: $(uname -s)" ;;
esac
[[ "$ANDROID_NDK" != *" "* ]] || die "ANDROID_NDK must not contain spaces"
NDK_REVISION="$(sed -n 's/^Pkg.Revision *= *//p' "$ANDROID_NDK/source.properties" | tr -d '\r')"
(( ${NDK_REVISION%%.*} >= 28 )) || die "NDK r28 or newer needed, found $NDK_REVISION"
BIN="$ANDROID_NDK/toolchains/llvm/prebuilt/$HOST_TAG/bin"
TARGET="aarch64-linux-android$API"
[[ -x "$BIN/clang$EXE" ]] || die "no clang in $BIN"

mkdir -p "$WORK/dl" "$WORK/src"
STAGE="$WORK/stage"

fetch() { # url sha256
  local file="$WORK/dl/${1##*/}"
  [[ -f "$file" ]] || { curl -fL --retry 3 -o "$file.part" "$1" && mv "$file.part" "$file"; }
  echo "$2  $file" | sha256sum -c - || die "checksum mismatch: $file"
}

fetch "https://ffmpeg.org/releases/ffmpeg-$FFMPEG_VERSION.tar.xz" "$FFMPEG_SHA256"
fetch "https://downloads.videolan.org/pub/videolan/dav1d/$DAV1D_VERSION/dav1d-$DAV1D_VERSION.tar.xz" "$DAV1D_SHA256"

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
wait

# --- dav1d: static, linked into libavcodec. FFmpeg's own av1 decoder is hardware-only. ---
cat > "$WORK/cross.ini" <<INI
[binaries]
c = ['$BIN/clang$EXE', '--target=$TARGET']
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

# --- FFmpeg ---
join() { local IFS=,; echo "$*"; }
DEMUXERS=(mov matroska mpegts avi)
MUXERS=(mp4 matroska)
VIDEO_DECODERS=(h264 hevc mpeg1video mpeg2video mpeg4 msmpeg4v2 msmpeg4v3 vp9 libdav1d png
  h264_mediacodec hevc_mediacodec mpeg2_mediacodec mpeg4_mediacodec vp9_mediacodec av1_mediacodec)
AUDIO_DECODERS=(aac aac_latm ac3 eac3 mp1 mp2 mp3 opus vorbis flac alac dca mlp truehd wmav2
  pcm_alaw pcm_mulaw pcm_u8 pcm_s8 pcm_s16le pcm_s16be pcm_s24le pcm_s24be pcm_s32le pcm_s32be
  pcm_f32le pcm_f32be pcm_f64le pcm_bluray pcm_dvd adpcm_ms adpcm_ima_wav)
ENCODERS=(h264_mediacodec hevc_mediacodec aac png)
PARSERS=(h264 hevc mpegvideo mpeg4video vp9 av1 aac aac_latm ac3 dca flac mlp mpegaudio opus vorbis png)
# buffer, buffersink, abuffer and abuffersink are always built in.
FILTERS=(scale pad format transpose hflip vflip setsar
  setparams aformat aresample atrim asetpts anull null)

cd "$WORK/src/ffmpeg-$FFMPEG_VERSION"
for p in "$HERE"/patches/*.patch; do
  if command -v patch >/dev/null; then patch -p1 --forward < "$p"; else git apply -p1 "$p"; fi || die "$p does not apply"; done
export PKG_CONFIG_LIBDIR="$STAGE/lib/pkgconfig"
CONFIGURE=(
  --prefix="$STAGE" --enable-cross-compile --target-os=android --arch=aarch64 --cpu=armv8-a
  --cc="$BIN/clang$EXE --target=$TARGET" --cxx="$BIN/clang++$EXE --target=$TARGET"
  --ar="$BIN/llvm-ar$EXE" --nm="$BIN/llvm-nm$EXE" --ranlib="$BIN/llvm-ranlib$EXE"
  --strip="$BIN/llvm-strip$EXE" --host-cc=gcc --pkg-config=pkg-config --pkg-config-flags=--static
  --extra-ldflags="$PAGE_FLAGS"
  --enable-shared --disable-static --enable-pic
  --enable-gpl --enable-version3 --disable-nonfree
  --disable-autodetect --enable-jni --enable-mediacodec --enable-zlib --enable-libdav1d
  --disable-programs --disable-doc --disable-avdevice --disable-network --disable-debug
  --disable-everything --enable-protocol=file,fd,pipe --enable-bsfs
  --enable-demuxer="$(join "${DEMUXERS[@]}")" --enable-muxer="$(join "${MUXERS[@]}")"
  --enable-decoder="$(join "${VIDEO_DECODERS[@]}" "${AUDIO_DECODERS[@]}")"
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
need DECODER "${VIDEO_DECODERS[@]}" "${AUDIO_DECODERS[@]}"; need PARSER "${PARSERS[@]}"
need FILTER "${FILTERS[@]}"
need BSF h264_mp4toannexb hevc_mp4toannexb aac_adtstoasc extract_extradata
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
for lib in avutil swresample swscale avcodec avformat avfilter; do
  so="$STAGE/lib/lib$lib.so"
  while read -r align; do
    (( align >= 0x4000 )) || die "$so is not 16 KB aligned ($align)"
  done < <("$BIN/llvm-readelf$EXE" -lW "$so" | awk '$1=="LOAD"{sub(/\r$/,"",$NF); print $NF}')
  "$BIN/llvm-strip$EXE" --strip-unneeded -o "$WORK/lib$lib.so" "$so"
  cp "$WORK/lib$lib.so" "$JNILIBS/"
done
{ echo "FFmpeg $FFMPEG_VERSION"; echo "dav1d $DAV1D_VERSION"; echo "NDK $NDK_REVISION"
  echo "sources: https://ffmpeg.org/releases/ and https://downloads.videolan.org/pub/videolan/dav1d/"
} > "$HERE/out/BUILD_INFO.txt"
echo "Done. All LOAD segments are 16 KB aligned:"; ls -l "$JNILIBS"
