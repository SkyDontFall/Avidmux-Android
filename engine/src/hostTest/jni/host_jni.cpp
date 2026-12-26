// SPDX-License-Identifier: GPL-3.0-or-later
// What the JNI layer gets from Android, for tests of the whole app on the desktop.
#include <android/bitmap.h>

#include <vector>

#include <unistd.h>
#ifdef _WIN32
#include <fcntl.h>
#include <io.h>
#include <windows.h>
#endif

extern "C" int hostSetJavaVm(void*, void*) { return 0; }

static thread_local std::vector<uint8_t> pixelsOf;  // one bitmap at a time per thread

int AndroidBitmap_getInfo(JNIEnv* env, jobject bitmap, AndroidBitmapInfo* info) {
    jclass type = env->GetObjectClass(bitmap);
    auto get = [&](const char* name) { return env->CallIntMethod(bitmap, env->GetMethodID(type, name, "()I")); };
    info->width = get("getWidth");
    info->height = get("getHeight");
    info->stride = info->width * 4;
    info->format = ANDROID_BITMAP_FORMAT_RGBA_8888;
    return 0;
}

int AndroidBitmap_lockPixels(JNIEnv* env, jobject bitmap, void** pixels) {
    AndroidBitmapInfo info;
    AndroidBitmap_getInfo(env, bitmap, &info);
    pixelsOf.assign(size_t(info.stride) * info.height, 0);
    *pixels = pixelsOf.data();
    return 0;
}

/** As colors of Java, ARGB: Robolectric reads a buffer of RGBA bytes as numbers, which swaps red and blue. */
int AndroidBitmap_unlockPixels(JNIEnv* env, jobject bitmap) {
    AndroidBitmapInfo info;
    AndroidBitmap_getInfo(env, bitmap, &info);
    std::vector<jint> colors(size_t(info.width) * info.height);
    for (size_t i = 0; i < colors.size(); i++) {
        const uint8_t* p = &pixelsOf[4 * i];
        colors[i] = jint(uint32_t(p[3]) << 24 | uint32_t(p[0]) << 16 | uint32_t(p[1]) << 8 | p[2]);
    }
    jintArray array = env->NewIntArray(jsize(colors.size()));
    env->SetIntArrayRegion(array, 0, jsize(colors.size()), colors.data());
    env->CallVoidMethod(bitmap, env->GetMethodID(env->GetObjectClass(bitmap), "setPixels", "([IIIIIII)V"), array, 0, jint(info.width), 0, 0,
                        jint(info.width), jint(info.height));
    env->DeleteLocalRef(array);
    return env->ExceptionCheck() ? -1 : 0;
}

/** Makes a file descriptor for the engine from one of Java's files, which stays open. */
extern "C" JNIEXPORT jint JNICALL Java_app_avidmuxport_HostFiles_descriptor(JNIEnv*, jobject, jlong handle) {
#ifdef _WIN32
    HANDLE copy;
    const HANDLE self = GetCurrentProcess();
    if (!DuplicateHandle(self, reinterpret_cast<HANDLE>(handle), self, &copy, 0, FALSE, DUPLICATE_SAME_ACCESS)) return -1;
    return _open_osfhandle(reinterpret_cast<intptr_t>(copy), _O_BINARY);
#else
    return dup(static_cast<int>(handle));
#endif
}
extern "C" JNIEXPORT void JNICALL Java_app_avidmuxport_HostFiles_close(JNIEnv*, jobject, jint fd) { close(fd); }
