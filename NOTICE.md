# Third-party software

ReelSeam is licensed under GPL-3.0-or-later (see `LICENSE`). It contains the software below. All of
it may be combined with GPL version 3 code. The app shows these notices and the license texts, which are
in `app/src/main/assets/licenses`, under the information button.

| Software | Version | License | Where from |
|---|---|---|---|
| FFmpeg, with `engine/ffmpeg/patches` applied | 9.1 | GPL-3.0-or-later as built (mostly LGPL-2.1-or-later) | https://ffmpeg.org/releases/ |
| dav1d, linked into libavcodec | 1.5.5 | BSD-2-Clause | https://downloads.videolan.org/pub/videolan/dav1d/ |
| Opus, linked into libavcodec | 1.6.1 | BSD-3-Clause | https://downloads.xiph.org/releases/opus/ |
| libwebp, linked into libavcodec | 1.6.0 | BSD-3-Clause, with a patent grant | https://storage.googleapis.com/downloads.webmproject.org/releases/webp/ |
| x264, linked into libavcodec | commit b35605ac of the stable branch | GPL-2.0-or-later | https://code.videolan.org/videolan/x264 |
| x265, linked into libavcodec | 4.2 | GPL-2.0-or-later | https://bitbucket.org/multicoreware/x265_git |
| SVT-AV1, linked into libavcodec | 4.3.0 | BSD-3-Clause-Clear, with the Alliance for Open Media Patent License 1.0; parts BSD-2-Clause, BSD-3-Clause and MIT | https://gitlab.com/AOMediaCodec/SVT-AV1 |
| libvpx, linked into libavcodec | 1.17.0 | BSD-3-Clause, with a patent grant | https://github.com/webmproject/libvpx |
| LAME, linked into libavcodec | 4.1 | LGPL-2.0-or-later | https://sourceforge.net/projects/lame/files/lame/ |
| LLVM libc++, linked into the engine | NDK r30 | Apache-2.0 with LLVM exception | https://llvm.org |
| libass, linked into the engine | 0.17.5 | ISC | https://github.com/libass/libass |
| FreeType, linked into the engine | 2.15.0 | FreeType License (FTL), chosen of FTL and GPL-2.0-or-later | https://download.savannah.gnu.org/releases/freetype/ |
| FriBidi, linked into the engine | 1.0.18 | LGPL-2.1-or-later | https://github.com/fribidi/fribidi |
| HarfBuzz, linked into the engine | 15.2.0 | MIT ("Old MIT"; `src/ms-use` MIT) | https://github.com/harfbuzz/harfbuzz |
| vid.stab, linked into the engine | 1.1.2 | GPL-2.0-or-later | https://github.com/georgmartius/vid.stab |
| The model of RNNoise, in the form that FFmpeg reads, in `engine/src/main/assets/noise` | 0.1 | BSD-3-Clause | https://github.com/xiph/rnnoise, as `std.rnnn` in https://github.com/richardpl/arnndn-models |
| Noto Sans Regular, unhinted, in `engine/src/main/assets/fonts` | 2.015 | OFL-1.1 | https://github.com/notofonts/latin-greek-cyrillic |
| Inter Regular and Medium, with fewer letters and features, in `app/src/main/res/font` | 4.1 | OFL-1.1 | https://github.com/rsms/inter |
| AndroidX, including Jetpack Compose and Media3 | see `gradle/libs.versions.toml` | Apache-2.0 | https://developer.android.com/jetpack/androidx |
| Kotlin standard library and kotlinx.coroutines | see `gradle/libs.versions.toml` | Apache-2.0 | https://github.com/JetBrains/kotlin, https://github.com/Kotlin/kotlinx.coroutines |
| Guava, used by Media3 | chosen by Media3 | Apache-2.0 | https://github.com/google/guava |
| JSpecify annotations | chosen by AndroidX | Apache-2.0 | https://jspecify.dev |

## The captions add-on

ReelSeam Captions is an app of its own, also under GPL-3.0-or-later. `captions/get.py` gets these parts, which are not in this repository. The app shows
their licenses, which are in `captions/src/main/assets/licenses`.

| Software | Version | License | Where from |
|---|---|---|---|
| whisper.cpp with ggml | 1.9.6 | MIT | https://github.com/ggml-org/whisper.cpp |
| Whisper base by OpenAI, converted for whisper.cpp, 5 bits | q5_1 | MIT | https://huggingface.co/ggerganov/whisper.cpp |
| Silero VAD, converted for whisper.cpp | 6.2.0 | MIT | https://huggingface.co/ggml-org/whisper-vad |
| LLVM libc++ | NDK r30 | Apache-2.0 with LLVM exception | https://llvm.org |
| Kotlin standard library | see `gradle/libs.versions.toml` | Apache-2.0 | https://github.com/JetBrains/kotlin |

## Notes

FFmpeg contains work of the Independent JPEG Group. LAME's home page is https://lame.sourceforge.io. All these libraries except FFmpeg are used unchanged, but for one line in x265's CMake file, which `engine/ffmpeg/build.sh` changes.

Portions of this software are copyright © 2026 The FreeType Project (https://freetype.org). All rights reserved.

No Avidemux source code is used. The idea of choosing between copying and re-encoding comes from it.
