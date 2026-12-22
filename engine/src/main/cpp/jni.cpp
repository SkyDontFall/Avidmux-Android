// SPDX-License-Identifier: GPL-3.0-or-later
#include <jni.h>

#include <string>

extern "C" {
#include <libavcodec/avcodec.h>
#include <libavcodec/jni.h>
#include <libavutil/avutil.h>
}

extern "C" JNIEXPORT jint JNI_OnLoad(JavaVM* vm, void*) {
    if (av_jni_set_java_vm(vm, nullptr) < 0) return JNI_ERR;
    return JNI_VERSION_1_6;
}

extern "C" JNIEXPORT jstring JNICALL
Java_app_avidmuxport_engine_Native_version(JNIEnv* env, jobject) {
    std::string s = std::string("FFmpeg ") + av_version_info() + "\n" + avcodec_license();
    for (const char* name : {"h264_mediacodec", "hevc_mediacodec", "png", "aac"})
        s += std::string("\nencoder ") + name +
             (avcodec_find_encoder_by_name(name) ? ": yes" : ": MISSING");
    s += std::string("\ndecoder libdav1d: ") +
         (avcodec_find_decoder_by_name("libdav1d") ? "yes" : "MISSING");
    return env->NewStringUTF(s.c_str());
}
