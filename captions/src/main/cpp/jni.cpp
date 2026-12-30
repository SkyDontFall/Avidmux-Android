// SPDX-License-Identifier: GPL-3.0-or-later
#include <jni.h>
#include <unistd.h>

#include <algorithm>
#include <memory>
#include <stdexcept>

#include "captions.h"
#include "ggml-backend.h"

namespace {

/** Java has an exception already. */
struct JavaException {};

void check(JNIEnv* env) {
    if (env->ExceptionCheck()) throw JavaException{};
}

template <typename F>
auto guard(JNIEnv* env, F work) -> decltype(work()) {
    try {
        return work();
    } catch (const JavaException&) {
    } catch (const std::bad_alloc&) {
        env->ThrowNew(env->FindClass("java/lang/OutOfMemoryError"), "native memory");
    } catch (const std::exception& e) {
        env->ThrowNew(env->FindClass("app/reelseam/captions/EngineException"), e.what());
    }
    return {};
}

std::string textOf(JNIEnv* env, jstring s) {
    const char* chars = env->GetStringUTFChars(s, nullptr);
    if (!chars) throw JavaException{};
    std::string text = chars;
    env->ReleaseStringUTFChars(s, chars);
    return text;
}

/** The descriptor stays with the caller. */
Model modelAt(int fd, int64_t from, int64_t length) {
    const int own = dup(fd);
    Model model{{own < 0 ? nullptr : fdopen(own, "rb"), [](FILE* f) { return f ? fclose(f) : 0; }}, length};
    if (!model.file || fseeko(model.file.get(), off_t(from), SEEK_SET) != 0) throw std::runtime_error("The speech model could not be read.");
    return model;
}

/** For JSON. */
std::string quoted(const std::string& s) {
    std::string out = "\"";
    for (const char c : s) {
        if (c == '"' || c == '\\') out += '\\';
        if (static_cast<unsigned char>(c) >= 0x20) out += c;
    }
    return out + '"';
}

std::string lineOf(const std::vector<Word>& words) {
    std::string line = "{\"words\":[";
    for (auto& w : words) line += (&w == words.data() ? "[" : ",[") + std::to_string(w.from) + ',' + std::to_string(w.to) + ',' + quoted(w.text) + ']';
    return line + "]}\n";
}

Captioner& captionerAt(jlong handle) { return *reinterpret_cast<Captioner*>(handle); }

}  // namespace

#define JNI(type, name) extern "C" JNIEXPORT type JNICALL Java_app_reelseam_captions_Native_##name

/** Loads what fits this processor. Without a folder, it is part of this library. */
JNI(void, prepare)(JNIEnv* env, jobject, jstring folder) {
    guard(env, [&] {
        if (folder) ggml_backend_load_all_from_path(textOf(env, folder).c_str());
        return 0;
    });
}

JNI(jlong, open)(JNIEnv* env, jobject, jint speech, jlong speechFrom, jlong speechLength, jint voice, jlong voiceFrom, jlong voiceLength, jint threads) {
    return guard(env, [&] {
        return reinterpret_cast<jlong>(new Captioner(modelAt(speech, speechFrom, speechLength), modelAt(voice, voiceFrom, voiceLength), threads));
    });
}
JNI(void, close)(JNIEnv*, jobject, jlong handle) { delete &captionerAt(handle); }
JNI(void, cancel)(JNIEnv*, jobject, jlong handle) { captionerAt(handle).cancel(); }

JNI(jboolean, run)(JNIEnv* env, jobject, jlong handle, jstring language, jobject job) {
    return guard(env, [&]() -> jboolean {
        jclass type = env->GetObjectClass(job);
        const jmethodID read = env->GetMethodID(type, "read", "([SI)I"), phrase = env->GetMethodID(type, "phrase", "([B)V"),
                        found = env->GetMethodID(type, "language", "(Ljava/lang/String;)V"), done = env->GetMethodID(type, "done", "(J)V");
        check(env);
        constexpr jsize BLOCK = RATE;
        jshortArray block = env->NewShortArray(BLOCK);
        check(env);
        std::vector<jshort> samples(BLOCK);
        Listener l;
        l.read = [&](float* to, size_t most) {
            const jint got = env->CallIntMethod(job, read, block, jint(std::min(most, samples.size())));
            check(env);
            const auto count = std::min(size_t(std::max(got, 0)), most);
            env->GetShortArrayRegion(block, 0, jsize(count), samples.data());
            for (size_t i = 0; i < count; i++) to[i] = float(samples[i]) / 32768.f;
            return count;
        };
        l.phrase = [&](const std::vector<Word>& words) {
            const std::string line = lineOf(words);
            jbyteArray bytes = env->NewByteArray(jsize(line.size()));
            check(env);
            env->SetByteArrayRegion(bytes, 0, jsize(line.size()), reinterpret_cast<const jbyte*>(line.data()));
            env->CallVoidMethod(job, phrase, bytes);
            env->DeleteLocalRef(bytes);
            check(env);
        };
        l.language = [&](const std::string& name) {
            jstring s = env->NewStringUTF(name.c_str());
            env->CallVoidMethod(job, found, s);
            env->DeleteLocalRef(s);
            check(env);
        };
        l.done = [&](int64_t count) {
            env->CallVoidMethod(job, done, jlong(count));
            check(env);
        };
        return captionerAt(handle).run(textOf(env, language), l);
    });
}
