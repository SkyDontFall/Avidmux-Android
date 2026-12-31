// SPDX-License-Identifier: GPL-3.0-or-later
// Files for the engine in desktop tests, as Java has no descriptors there that C++ could use.
#include <fcntl.h>
#include <jni.h>
#include <unistd.h>

#ifndef O_BINARY
#define O_BINARY 0
#endif

extern "C" JNIEXPORT jint JNICALL Java_app_reelseam_captions_HostFile_open(JNIEnv* env, jobject, jstring path) {
    const char* chars = env->GetStringUTFChars(path, nullptr);
    const int fd = open(chars, O_RDONLY | O_BINARY);
    env->ReleaseStringUTFChars(path, chars);
    return fd;
}
extern "C" JNIEXPORT void JNICALL Java_app_reelseam_captions_HostFile_close(JNIEnv*, jobject, jint fd) { close(fd); }
