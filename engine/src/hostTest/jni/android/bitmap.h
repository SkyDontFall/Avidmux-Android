// SPDX-License-Identifier: GPL-3.0-or-later
#pragma once
#include <jni.h>
#include <cstdint>
// Stands in for Android's bitmap access on the desktop, see host_jni.cpp.
enum { ANDROID_BITMAP_FORMAT_RGBA_8888 = 1 };
struct AndroidBitmapInfo { uint32_t width, height, stride; int32_t format; };
int AndroidBitmap_getInfo(JNIEnv*, jobject bitmap, AndroidBitmapInfo*);
int AndroidBitmap_lockPixels(JNIEnv*, jobject bitmap, void** pixels);
int AndroidBitmap_unlockPixels(JNIEnv*, jobject bitmap);
