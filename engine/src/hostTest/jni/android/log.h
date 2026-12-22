// SPDX-License-Identifier: GPL-3.0-or-later
#pragma once
#include <cstdarg>
#include <cstdio>
// Stands in for Android's log on the desktop.
enum { ANDROID_LOG_WARN = 5, ANDROID_LOG_ERROR = 6 };
inline int __android_log_vprint(int, const char*, const char* format, va_list args) {
    return vfprintf(stderr, format, args);
}
