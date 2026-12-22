#!/usr/bin/env bash
# SPDX-License-Identifier: GPL-3.0-or-later
# Builds the engine core for the desktop and checks it against the test clips.
# Needs g++, pkg-config and FFmpeg development files. MediaCodec parts cannot run here.
# Usage: run.sh <test> [clip-name-filter]     e.g. run.sh index_test ts
#        run.sh library     builds the engine for the app's desktop tests (app/src/test); needs a JDK
set -euo pipefail
cd "$(dirname "${BASH_SOURCE[0]}")"
CPP=../main/cpp; OUT="${OUT:-/tmp/avidmux-host}"; mkdir -p "$OUT"
FLAGS="-std=c++20 -O2 -Wall -Wextra -Wno-deprecated-declarations -I$CPP -Icpp $(pkg-config --cflags libavformat libavcodec libavfilter libswscale libswresample libavutil)"
LIBS="$(pkg-config --libs libavformat libavcodec libavfilter libswscale libswresample libavutil)"
if [[ "$1" == library ]]; then
  LIBRARY=../../../app/src/test/jniLibs; mkdir -p $LIBRARY
  JDK="$(cygpath -u "$JAVA_HOME" 2>/dev/null || echo "$JAVA_HOME")"
  LIB=libavidmux_engine.so; [[ "$OSTYPE" == linux* ]] || LIB=avidmux_engine.dll
  mkdir -p "$OUT/library"; pids=()
  for f in $CPP/*.cpp jni/host_jni.cpp; do
    o="$OUT/library/$(basename "$f").o"
    [[ "$o" -nt "$f" && -z "$(find $CPP jni -name '*.h' -newer "$o" 2>/dev/null)" ]] && continue
    g++ $FLAGS -fPIC -Dav_jni_set_java_vm=hostSetJavaVm -Ijni -I"$JDK/include" -I"$JDK/include/win32" -I"$JDK/include/linux" -c "$f" -o "$o" & pids+=($!)
  done
  for p in "${pids[@]}"; do wait "$p"; done
  # Not everything in the folder: a source file may be gone or have another name now.
  g++ -shared -o "$LIBRARY/$LIB" $(ls $CPP/*.cpp jni/host_jni.cpp | xargs -n1 basename | sed "s|.*|$OUT/library/&.o|") $LIBS
  # Where Windows finds FFmpeg's libraries.
  cygpath -w "${MINGW_PREFIX:-/usr}/bin" > $LIBRARY/path.txt 2>/dev/null || true
  exit
fi
pids=()
for f in $(ls $CPP/*.cpp | grep -v jni.cpp) "cpp/$1.cpp"; do
  o="$OUT/$(basename "$f").o"
  [[ "$o" -nt "$f" && -z "$(find $CPP cpp -name '*.h' -newer "$o" 2>/dev/null)" ]] && continue
  g++ $FLAGS -c "$f" -o "$o" & pids+=($!)
done
for p in "${pids[@]}"; do wait "$p"; done
g++ -o "$OUT/$1" $(ls $CPP/*.cpp | grep -v jni.cpp | xargs -n1 basename | sed "s|.*|$OUT/&.o|") "$OUT/$1.cpp.o" $LIBS
if [[ "$1" == sound_test ]]; then
  "$OUT/$1" | grep -- "${2:-}" | xargs -P 6 -n 1 "$OUT/$1" | sort
  exit
fi
CLIPS=../../../testclips/out
[[ "$1" == black_test ]] && CLIPS+=/black
[[ "$1" == pair_test ]] && CLIPS+=/pairs
ls $CLIPS/*.* | grep -- "${2:-}" | xargs -P 6 -n 4 "$OUT/$1" | sort
