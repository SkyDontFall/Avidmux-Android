#!/usr/bin/env bash
# SPDX-License-Identifier: GPL-3.0-or-later
# Builds the engine of the add-on for its desktop tests (captions/src/test) and, as captions_cli, for measuring.
# Needs g++, CMake, Ninja, a JDK and captions/get.py.
set -euo pipefail
cd "$(dirname "${BASH_SOURCE[0]}")"
OUT="${OUT:-/tmp/reelseam-captions-host}"; LIBRARY=../../src/test/jniLibs
cmake -G Ninja -S ../main/cpp -B "$OUT" -DCMAKE_BUILD_TYPE=Release -DCMAKE_C_COMPILER=gcc -DCMAKE_CXX_COMPILER=g++ > /dev/null
cmake --build "$OUT" --target reelseam_captions captions_cli
mkdir -p $LIBRARY
# Java looks for names without "lib" on Windows.
if [[ -f "$OUT/libreelseam_captions.dll" ]]; then cp "$OUT/libreelseam_captions.dll" $LIBRARY/reelseam_captions.dll; else cp "$OUT"/libreelseam_captions.* $LIBRARY/; fi
