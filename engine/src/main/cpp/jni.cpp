// SPDX-License-Identifier: GPL-3.0-or-later
#include <android/bitmap.h>
#include <android/log.h>
#include <jni.h>

#include <unistd.h>

#include <cerrno>
#include <chrono>
#include <cstdio>
#include <mutex>
#include <unordered_map>

#include "black.h"
#include "decoder.h"
#include "grab.h"
#include "audio.h"
#include "join.h"
#include "reencode.h"
#include "remux.h"
#include "render.h"

extern "C" {
#include <libavcodec/jni.h>
}

#define JNI(ret, name) extern "C" JNIEXPORT ret JNICALL Java_app_avidmuxport_engine_Native_##name

namespace {

void logToAndroid(void*, int level, const char* format, va_list args) {
    if (level > av_log_get_level()) return;
    __android_log_vprint(level <= AV_LOG_ERROR ? ANDROID_LOG_ERROR : ANDROID_LOG_WARN, "FFmpeg",
                         format, args);
}

struct JavaException {};  // an exception is already pending in the JVM

void rethrow(JNIEnv* env) {
    const char* type = "app/avidmuxport/engine/EngineException";
    std::string text;
    try {
        throw;
    } catch (const JavaException&) {
        return;
    } catch (const Cancelled&) {
        type = "java/util/concurrent/CancellationException";
        text = "Cancelled";
    } catch (const std::bad_alloc&) {
        text = "Not enough memory.";
    } catch (const std::exception& e) {
        text = e.what();
    }
    env->ThrowNew(env->FindClass(type), text.c_str());
}

/** Runs f, turning C++ exceptions into Java ones. */
template <class F>
auto guard(JNIEnv* env, F f) -> decltype(f()) {
    try {
        return f();
    } catch (...) {
        rethrow(env);
    }
    return decltype(f())();
}

/** Wraps a Kotlin Progress; must be used on the thread that made the JNI call. */
Progress progressFrom(JNIEnv* env, jobject callback) {
    if (!callback) return nullptr;
    jmethodID method = env->GetMethodID(env->GetObjectClass(callback), "onProgress", "(D)Z");
    auto last = std::chrono::steady_clock::time_point{};
    return [=](double value) mutable {
        auto now = std::chrono::steady_clock::now();
        if (value < 1 && now - last < std::chrono::milliseconds(50)) return true;
        last = now;
        bool go = env->CallBooleanMethod(callback, method, value);
        if (env->ExceptionCheck()) throw JavaException{};
        return go;
    };
}

using SourceRef = std::shared_ptr<Source>;

std::mutex sourcesLock;
std::unordered_map<jlong, SourceRef> sources;

/** Shared, so that work which has begun can finish even if Kotlin closes the source meanwhile. */
SourceRef sourceAt(jlong handle) {
    std::lock_guard lock(sourcesLock);
    const auto found = sources.find(handle);
    if (found == sources.end()) throw Error("The video is closed.");
    return found->second;
}

jlong keepSource(SourceRef source) {
    static jlong last = 0;
    std::lock_guard lock(sourcesLock);
    sources.emplace(++last, std::move(source));
    return last;
}

/** Keeps its Source alive even if Kotlin closes that first. */
struct DecoderHandle {
    SourceRef source;
    FrameDecoder decoder;
    explicit DecoderHandle(const SourceRef& s) : source(s), decoder(*source) {}
};

template <class T>
jintArray toInts(JNIEnv* env, const std::vector<T>& v) {
    jintArray a = env->NewIntArray(static_cast<jsize>(v.size()));
    if (a) env->SetIntArrayRegion(a, 0, static_cast<jsize>(v.size()), v.data());
    return a;
}

jlongArray toLongs(JNIEnv* env, const std::vector<int64_t>& v) {
    static_assert(sizeof(jlong) == sizeof(int64_t));
    jlongArray a = env->NewLongArray(static_cast<jsize>(v.size()));
    if (a) env->SetLongArrayRegion(a, 0, static_cast<jsize>(v.size()), reinterpret_cast<const jlong*>(v.data()));
    return a;
}

std::string quote(const char* s) {
    std::string r = "\"";
    for (; s && *s; s++) {
        char hex[8];
        unsigned char c = *s;
        if (c == '"' || c == '\\') (r += '\\') += *s;
        else if (c < 32 || c > 126) r += (snprintf(hex, sizeof hex, "\\u%04x", c), hex);
        else r += *s;
    }
    return r + '"';
}

std::string describe(const Source& s) {
    const AVFormatContext* ctx = s.format().ctx.get();
    const AVStream* st = s.video();
    const AVCodecParameters* par = st->codecpar;
    AVRational sar = av_guess_sample_aspect_ratio(const_cast<AVFormatContext*>(ctx),
                                                  const_cast<AVStream*>(st), nullptr);
    if (sar.num <= 0 || sar.den <= 0) sar = {1, 1};
    int64_t bytes = 0;
    for (auto& p : s.packets()) bytes += p.size;
    const double seconds =
        (s.frameEnd(s.frameCount() - 1) - s.frame(0).pts) * av_q2d(st->time_base);

    // Where frame 0 sits on ExoPlayer's clock: it starts TS at its first timestamp, others at 0.
    int64_t offset = av_rescale_q(s.frame(0).pts, st->time_base, AV_TIME_BASE_Q);
    if (s.byteSeek() && ctx->start_time != AV_NOPTS_VALUE) offset -= ctx->start_time;

    std::string audio;
    int others = 0;
    for (unsigned i = 0; i < ctx->nb_streams; i++) {
        const AVStream* a = ctx->streams[i];
        if (a->codecpar->codec_type != AVMEDIA_TYPE_AUDIO) {
            others += int(i) != s.format().video;
            continue;
        }
        const AVDictionaryEntry* lang = av_dict_get(a->metadata, "language", nullptr, 0);
        audio += (audio.empty() ? "" : ",") + ("{\"codec\":" + quote(avcodec_get_name(a->codecpar->codec_id))) +
                 ",\"channels\":" + std::to_string(a->codecpar->ch_layout.nb_channels) +
                 ",\"sampleRate\":" + std::to_string(a->codecpar->sample_rate) +
                 ",\"language\":" + quote(lang ? lang->value : "") + "}";
    }
    const char* transfer = av_color_transfer_name(par->color_trc);
    return "{\"container\":" + quote(ctx->iformat->name) +
           ",\"codec\":" + quote(avcodec_get_name(par->codec_id)) +
           ",\"width\":" + std::to_string(par->width) + ",\"height\":" + std::to_string(par->height) +
           ",\"rotation\":" + std::to_string(s.rotation()) +
           ",\"pixelAspect\":" + std::to_string(av_q2d(sar)) +
           ",\"bitDepth\":" + std::to_string(s.bitDepth()) +
           ",\"transfer\":" + quote(transfer ? transfer : "unknown") +
           ",\"videoBitrate\":" + std::to_string(int64_t(seconds > 0 ? bytes * 8 / seconds : 0)) +
           ",\"otherTracks\":" + std::to_string(others) + ",\"playerOffsetUs\":" + std::to_string(offset) + ",\"audio\":[" + audio + "]}";
}

std::vector<Segment> segmentsFrom(JNIEnv* env, jlongArray sources, jintArray ranges) {
    const jsize n = env->GetArrayLength(sources);
    std::vector<jlong> handles(n);
    std::vector<jint> r(2 * n);
    env->GetLongArrayRegion(sources, 0, n, handles.data());
    env->GetIntArrayRegion(ranges, 0, 2 * n, r.data());
    if (env->ExceptionCheck()) throw JavaException{};
    std::vector<Segment> v;
    for (jsize i = 0; i < n; i++) v.push_back({sourceAt(handles[i]), r[2 * i], r[2 * i + 1]});
    return v;
}

}  // namespace

extern "C" JNIEXPORT jint JNI_OnLoad(JavaVM* vm, void*) {
    if (av_jni_set_java_vm(vm, nullptr) < 0) return JNI_ERR;
    av_log_set_level(AV_LOG_WARNING);
    av_log_set_callback(logToAndroid);
    return JNI_VERSION_1_6;
}

JNI(jstring, version)(JNIEnv* env, jobject) {
    std::string s = std::string("FFmpeg ") + av_version_info() + "\n" + avcodec_license();
    for (const char* name : {"h264_mediacodec", "hevc_mediacodec", "png", "aac"})
        s += std::string("\nencoder ") + name +
             (avcodec_find_encoder_by_name(name) ? ": yes" : ": MISSING");
    s += std::string("\ndecoder libdav1d: ") +
         (avcodec_find_decoder_by_name("libdav1d") ? "yes" : "MISSING");
    return env->NewStringUTF(s.c_str());
}

JNI(jlong, openSource)(JNIEnv* env, jobject, jint fd, jobject progress) {
    return guard(env, [&] {
        return keepSource(std::make_shared<Source>(fd, progressFrom(env, progress)));
    });
}
JNI(void, closeSource)(JNIEnv*, jobject, jlong source) {
    SourceRef last;  // freed outside the lock, which may take a while
    std::lock_guard lock(sourcesLock);
    if (const auto found = sources.find(source); found != sources.end()) {
        last = std::move(found->second);
        sources.erase(found);
    }
}
JNI(jstring, describeSource)(JNIEnv* env, jobject, jlong source) {
    return guard(env, [&] { return env->NewStringUTF(describe(*sourceAt(source)).c_str()); });
}

/** Start of every frame in microseconds after frame 0, then the end of the last one. */
JNI(jlongArray, frameTimes)(JNIEnv* env, jobject, jlong source) {
    return guard(env, [&] {
        const SourceRef held = sourceAt(source);
        const Source& s = *held;
        const AVRational tb = s.video()->time_base;
        const int64_t zero = s.frame(0).pts;
        std::vector<int64_t> t;
        for (int i = 0; i < s.frameCount(); i++)
            t.push_back(av_rescale_q(s.frame(i).pts - zero, tb, AV_TIME_BASE_Q));
        t.push_back(av_rescale_q(s.frameEnd(s.frameCount() - 1) - zero, tb, AV_TIME_BASE_Q));
        return toLongs(env, t);
    });
}
JNI(jintArray, keyframes)(JNIEnv* env, jobject, jlong source) {
    return guard(env, [&] {
        std::vector<int> v;
        const SourceRef s = sourceAt(source);
        for (int i = 0; i < s->frameCount(); i++)
            if (s->frame(i).startable()) v.push_back(i);
        return toInts(env, v);
    });
}
JNI(jintArray, copyStarts)(JNIEnv* env, jobject, jlong source) {
    return guard(env, [&] { return toInts(env, sourceAt(source)->copyStarts()); });
}
JNI(jintArray, joinStarts)(JNIEnv* env, jobject, jlong source) {
    return guard(env, [&] { return toInts(env, sourceAt(source)->joinStarts()); });
}
JNI(jintArray, copyEnds)(JNIEnv* env, jobject, jlong source) {
    return guard(env, [&] { return toInts(env, sourceAt(source)->copyEnds()); });
}

JNI(jlong, openDecoder)(JNIEnv* env, jobject, jlong source) {
    return guard(env,
                 [&] { return reinterpret_cast<jlong>(new DecoderHandle(sourceAt(source))); });
}
JNI(void, closeDecoder)(JNIEnv*, jobject, jlong decoder) {
    delete reinterpret_cast<DecoderHandle*>(decoder);
}
JNI(void, renderFrame)(JNIEnv* env, jobject, jlong decoder, jint frame, jobject bitmap) {
    guard(env, [&] {
        auto* d = reinterpret_cast<DecoderHandle*>(decoder);
        const AVFrame* f = d->decoder.get(frame);
        AndroidBitmapInfo info;
        void* pixels;
        if (AndroidBitmap_getInfo(env, bitmap, &info) < 0 ||
            info.format != ANDROID_BITMAP_FORMAT_RGBA_8888 ||
            AndroidBitmap_lockPixels(env, bitmap, &pixels) < 0)
            throw Error("The preview image could not be written.");
        try {
            renderRgba(f, d->source->rotation(), static_cast<uint8_t*>(pixels),
                       static_cast<int>(info.stride), static_cast<int>(info.width),
                       static_cast<int>(info.height));
        } catch (...) {
            AndroidBitmap_unlockPixels(env, bitmap);
            throw;
        }
        AndroidBitmap_unlockPixels(env, bitmap);
    });
}

/** -1 if there is none. */
JNI(jint, findBlack)(JNIEnv* env, jobject, jlong source, jint first, jint last, jboolean backward, jobject progress) {
    return guard(env, [&] { return jint(findBlack(*sourceAt(source), first, last, backward, progressFrom(env, progress))); });
}

/** Writes one frame as PNG to an empty file. */
JNI(void, grabFrame)(JNIEnv* env, jobject, jlong decoder, jint frame, jint fd) {
    guard(env, [&] {
        auto* d = reinterpret_cast<DecoderHandle*>(decoder);
        const AVFrame* f = d->decoder.get(frame);
        AVRational aspect = f->sample_aspect_ratio;
        if (aspect.num <= 0 || aspect.den <= 0) aspect = {1, 1};
        PacketPtr png = encodePng(f, d->source->rotation(), aspect);
        for (int done = 0; done < png->size;) {
            const ssize_t n = write(fd, png->data + done, png->size - done);
            if (n < 0 && errno == EINTR) continue;
            if (n <= 0) check(AVERROR(n ? errno : EIO), "Saving the image");
            done += static_cast<int>(n);
        }
    });
}

JNI(jstring, copyProblem)(JNIEnv* env, jobject, jlong source, jint container) {
    return guard(env, [&] {
        return env->NewStringUTF(
            copyProblem(*sourceAt(source), static_cast<Container>(container)).c_str());
    });
}

JNI(jstring, joinProblem)(JNIEnv* env, jobject, jlong first, jlong other) {
    return guard(env, [&] { return env->NewStringUTF(joinProblem(*sourceAt(first), *sourceAt(other)).c_str()); });
}
JNI(jboolean, needsSetsInStream)(JNIEnv* env, jobject, jlong first, jlong other) {
    return guard(env, [&] { return jboolean(needsSetsInStream(*sourceAt(first), *sourceAt(other))); });
}

/** ranges holds first and last frame of each segment in turn. */
JNI(void, exportCopy)(JNIEnv* env, jobject, jlongArray sources, jintArray ranges, jint container,
                      jint fd, jobject progress) {
    guard(env, [&] {
        copySegments(segmentsFrom(env, sources, ranges), static_cast<Container>(container), fd,
                     progressFrom(env, progress));
    });
}

JNI(jstring, outputCodec)(JNIEnv* env, jobject, jlong source) {
    return guard(env, [&] { return env->NewStringUTF(outputCodec(*sourceAt(source))); });
}

/** One warning per line. */
JNI(jstring, reencodeWarnings)(JNIEnv* env, jobject, jlong main, jlongArray sources, jintArray ranges) {
    return guard(env, [&] {
        std::string all;
        for (auto& w : reencodeWarnings(*sourceAt(main), segmentsFrom(env, sources, ranges))) all += (all.empty() ? "" : "\n") + w;
        return env->NewStringUTF(all.c_str());
    });
}

/** Why the sound cannot be copied, or empty. Reads a little of the file. */
JNI(jstring, soundProblem)(JNIEnv* env, jobject, jlong source, jint container) {
    return guard(env, [&] {
        return env->NewStringUTF(soundProblem(*sourceAt(source), static_cast<Container>(container)).c_str());
    });
}

JNI(void, exportReencode)(JNIEnv* env, jobject, jlong main, jlongArray sources, jintArray ranges,
                          jboolean keepSound, jint container, jint fd, jobject progress) {
    guard(env, [&] {
        reencodeSegments(*sourceAt(main), segmentsFrom(env, sources, ranges), keepSound,
                         static_cast<Container>(container), fd, progressFrom(env, progress));
    });
}

/** For tests: a track's sound as mono samples, from the first frame's time to the end of the last frame. */
JNI(jfloatArray, readAudio)(JNIEnv* env, jobject, jlong source, jint track, jint rate) {
    return guard(env, [&] {
        const auto s = sourceAt(source);
        const int last = s->frameCount() - 1;
        const auto n = static_cast<jsize>((s->frameEnd(last) - s->frame(0).pts) * av_q2d(s->video()->time_base) * rate);
        std::vector<float> samples(n);
        float* plane = samples.data();
        AudioReader({s, 0, last}, track, {rate, AV_CHANNEL_LAYOUT_MONO}).read(&plane, 0, n);
        jfloatArray a = env->NewFloatArray(n);
        if (a) env->SetFloatArrayRegion(a, 0, n, plane);
        return a;
    });
}

/** For tests: shows that copied sound has the same packets as its source. */
JNI(jlongArray, audioPacketHashes)(JNIEnv* env, jobject, jlong source, jint track) {
    return guard(env, [&] { return toLongs(env, audioPacketHashes(*sourceAt(source), track)); });
}

/** For tests: proves that a copy holds the same compressed video as its source. */
JNI(jlongArray, videoPacketHashes)(JNIEnv* env, jobject, jlong source, jint first, jint last) {
    return guard(env, [&] {
        return toLongs(env, videoPacketHashes(*sourceAt(source), first, last));
    });
}
