#!/usr/bin/env bash
# SPDX-License-Identifier: GPL-3.0-or-later
# Copies the test clips to where the instrumented tests look for them.
set -euo pipefail
export MSYS_NO_PATHCONV=1
OUT="$(dirname "${BASH_SOURCE[0]}")/out"
DIR=/sdcard/Android/data/app.avidmuxport.engine.test/files/clips
"${ADB:-adb}" shell mkdir -p "$DIR"
"${ADB:-adb}" push --sync "$OUT/." "$DIR/" | tail -1
# Android keeps apps out of folders that adb creates.
"${ADB:-adb}" shell "chmod 777 $DIR/*/ $DIR/*/*/"
# The app's own tests need only these. They run in a copy of the app, see phone_tests.py.
DIR=/sdcard/Android/data/app.reelseam.check/files/clips
"${ADB:-adb}" shell mkdir -p "$DIR"
"${ADB:-adb}" push --sync "$OUT/h264_bf.mp4" "$OUT/insert.mp4" "$OUT/noaudio.mp4" "$OUT/size_3840x2160.mp4" \
    "$OUT/mpeg2_closed.mkv" "$OUT/xvid.avi" "$OUT/hdr10.mkv" "$OUT/sounds/surround.mkv" "$OUT/sounds/beep.mp3" "$OUT/size_hlg_1920x1080.mp4" \
    "$OUT/encoders/moving.mp4" "$OUT/rot90.mp4" "$OUT/golden/green.mp4" "$OUT/golden/transparent.gif" "$DIR/" | tail -1
