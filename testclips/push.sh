#!/usr/bin/env bash
# SPDX-License-Identifier: GPL-3.0-or-later
# Copies the test clips to where the engine's instrumented tests look for them.
set -euo pipefail
export MSYS_NO_PATHCONV=1
DIR=/sdcard/Android/data/app.avidmuxport.engine.test/files/clips
"${ADB:-adb}" shell mkdir -p "$DIR"
"${ADB:-adb}" push --sync "$(dirname "${BASH_SOURCE[0]}")/out/." "$DIR/" | tail -1
