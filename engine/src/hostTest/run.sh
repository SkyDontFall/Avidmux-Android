#!/usr/bin/env bash
# SPDX-License-Identifier: GPL-3.0-or-later
# Builds the engine core for the desktop and checks it against the test clips.
# Needs g++, pkg-config and FFmpeg development files. MediaCodec parts cannot run here.
# Usage: run.sh <test> [clip-name-filter]     e.g. run.sh index_test ts
set -euo pipefail
cd "$(dirname "${BASH_SOURCE[0]}")"
CPP=../main/cpp; OUT="${OUT:-/tmp/avidmux-host}"; mkdir -p "$OUT"
FLAGS="-std=c++20 -O2 -Wall -Wextra -Wno-deprecated-declarations -I$CPP -Icpp $(pkg-config --cflags libavformat libavcodec libavfilter libswscale libswresample libavutil)"
pids=()
for f in $(ls $CPP/*.cpp | grep -v jni.cpp) "cpp/$1.cpp"; do
  o="$OUT/$(basename "$f").o"
  [[ "$o" -nt "$f" && -z "$(find $CPP cpp -name '*.h' -newer "$o" 2>/dev/null)" ]] && continue
  g++ $FLAGS -c "$f" -o "$o" & pids+=($!)
done
for p in "${pids[@]}"; do wait "$p"; done
g++ -o "$OUT/$1" $(ls $CPP/*.cpp | grep -v jni.cpp | xargs -n1 basename | sed "s|.*|$OUT/&.o|") "$OUT/$1.cpp.o" \
  $(pkg-config --libs libavformat libavcodec libavfilter libswscale libswresample libavutil)
ls ../../../testclips/out/*.* | grep -- "${2:-}" | xargs -P 6 -n 4 "$OUT/$1" | sort
