#!/usr/bin/env bash
# SPDX-License-Identifier: GPL-3.0-or-later
# Builds the engine core for the desktop and checks it against the test clips.
# Needs g++, pkg-config and the development files of FFmpeg and libass. MediaCodec parts cannot run here.
# Usage: run.sh <test> [clip-name-filter]     e.g. run.sh index_test ts
#        run.sh library     builds the engine for the app's desktop tests (app/src/test); needs a JDK
set -euo pipefail
cd "$(dirname "${BASH_SOURCE[0]}")"
CPP=../main/cpp; OUT="${OUT:-/tmp/reelseam-host}"; mkdir -p "$OUT"
FLAGS="-std=c++20 -O2 -Wall -Wextra -Wno-deprecated-declarations -I$CPP -Icpp $(pkg-config --cflags libavformat libavcodec libavfilter libswscale libswresample libavutil)"
LIBS="$(pkg-config --libs libavformat libavcodec libavfilter libswscale libswresample libavutil) -lass -lvidstab"  # the headers of libass and vid.stab are in the usual folder
if [[ "$1" == library ]]; then
  LIBRARY=../../../app/src/test/jniLibs; mkdir -p $LIBRARY
  JDK="$(cygpath -u "$JAVA_HOME" 2>/dev/null || echo "$JAVA_HOME")"
  LIB=libreelseam_engine.so; [[ "$OSTYPE" == linux* ]] || LIB=reelseam_engine.dll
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
CLIPS=../../../testclips/out
[[ -d $CLIPS ]] || { echo "There are no clips. Run testclips/make.py first."; exit 1; }
OLD="$(find $CLIPS -type f ! -newer $CLIPS/../make.py | wc -l)"
(( OLD == 0 )) || echo "WARNING: $OLD clips are older than testclips/make.py. Make them again."
[[ "$1" == black_test ]] && CLIPS+=/black
[[ "$1" == pair_test ]] && CLIPS+=/pairs
[[ "$1" == sample_test ]] && CLIPS+=/samples
[[ "$1" == images_test ]] && CLIPS+=/images
if [[ "$1" == sound_test || "$1" == encoder_test || "$1" == hdr_test || "$1" == follow_test || "$1" == steady_test || "$1" == transition_test || "$1" == layer_test ]]; then
  "$OUT/$1"
elif [[ "$1" == images_test ]]; then
  ls -d $CLIPS/*
else
  ls $CLIPS/*.*
fi | tr -d '\r' | grep -- "${2:-}" > "$OUT/$1.expected" || { echo "Nothing to test."; exit 1; }
[[ "$1" == sound_test || "$1" == encoder_test || "$1" == hdr_test || "$1" == follow_test || "$1" == steady_test || "$1" == transition_test || "$1" == layer_test ]] && AT_ONCE=1 || AT_ONCE=4
STATUS=0
xargs -P 6 -n $AT_ONCE "$OUT/$1" < "$OUT/$1.expected" | sort | tee "$OUT/$1.results" || STATUS=1
# Each clip or test must have said ok or n/a (nothing to test in it) exactly once, or FAIL. One that crashed may have said nothing.
awk -v test="$1" '
  { name = FNR == NR ? $1 : $2; sub(/.*\//, "", name); sub(/\r$/, "", name) }
  FNR == NR { expected[name]; next }
  $1 == "FAIL" { failed[name]; next }  # also one that names no clip
  $1 == "ok" { ok[name]; said[name]++ }
  $1 == "n/a" { none[name]; said[name]++ }
  END {
    for (n in said) if (!(n in failed)) {
      if (!(n in expected)) { failed[n]; print "FAIL " n " was not asked for" }
      else if (said[n] > 1) { failed[n]; print "FAIL " n " has " said[n] " results" }
    }
    for (n in failed) f++
    for (n in expected) {
      if (n in failed) continue
      else if (n in ok) o++
      else if (n in none) s++
      else { m++; print "NO RESULT " n }
    }
    printf "%s: %d expected, %d ok, %d not applicable, %d failed, %d without a result\n", test, length(expected), o, s, f, m
    exit f + m > 0
  }' "$OUT/$1.expected" "$OUT/$1.results" || STATUS=1
exit $STATUS
