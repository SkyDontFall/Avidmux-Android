// SPDX-License-Identifier: GPL-3.0-or-later
#include <android/bitmap.h>
#include <android/log.h>
#include <jni.h>

#include <unistd.h>

#include <algorithm>
#include <cerrno>
#include <chrono>
#include <cmath>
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

std::string textOf(JNIEnv* env, jstring text) {
    const char* chars = env->GetStringUTFChars(text, nullptr);
    if (!chars) throw JavaException{};
    std::string s = chars;
    env->ReleaseStringUTFChars(text, chars);
    return s;
}

/** Runs f with the JVM's environment of this thread, which may be one of FFmpeg's. */
template <class F>
void withEnv(JavaVM* vm, F f) {
    JNIEnv* env = nullptr;
    if (vm->GetEnv(reinterpret_cast<void**>(&env), JNI_VERSION_1_6) == JNI_OK) return f(env);
#ifdef __ANDROID__
    if (vm->AttachCurrentThread(&env, nullptr) != JNI_OK) return;
#else
    if (vm->AttachCurrentThread(reinterpret_cast<void**>(&env), nullptr) != JNI_OK) return;
#endif
    f(env);
    vm->DetachCurrentThread();
}

/** Wraps a Kotlin ImageOpener for as long as it is needed, on any thread. */
std::function<int(int)> openerFrom(JNIEnv* env, jobject opener) {
    JavaVM* vm = nullptr;
    env->GetJavaVM(&vm);
    const std::shared_ptr<_jobject> kept(env->NewGlobalRef(opener), [vm](jobject o) { withEnv(vm, [&](JNIEnv* e) { e->DeleteGlobalRef(o); }); });
    jmethodID method = env->GetMethodID(env->GetObjectClass(opener), "open", "(I)I");
    return [=](int index) {
        int fd = -1;
        withEnv(vm, [&](JNIEnv* e) {
            fd = e->CallIntMethod(kept.get(), method, index);
            // Whatever went wrong, the picture is missing.
            if (e->ExceptionCheck()) e->ExceptionClear(), fd = -1;
        });
        return fd;
    };
}

using SourceRef = std::shared_ptr<Source>;
using MediaRef = std::shared_ptr<Media>;

std::mutex filesLock;
std::unordered_map<jlong, MediaRef> files;

/** Shared, so that work which has begun can finish even if Kotlin closes the file meanwhile. */
MediaRef mediaAt(jlong handle) {
    std::lock_guard lock(filesLock);
    const auto found = files.find(handle);
    if (found == files.end()) throw Error("The file is closed.");
    return found->second;
}

SourceRef sourceAt(jlong handle) {
    auto source = std::dynamic_pointer_cast<Source>(mediaAt(handle));
    if (!source) throw Error("This is not a video.");
    return source;
}

jlong keep(MediaRef file) {
    static jlong last = 0;
    std::lock_guard lock(filesLock);
    files.emplace(++last, std::move(file));
    return last;
}

/** Keeps its Source alive even if Kotlin closes that first. */
struct DecoderHandle {
    SourceRef source;
    std::unique_ptr<FrameDecoder> decoder;
    DecoderHandle(const SourceRef& s, bool rough)
        : source(s), decoder(rough ? FrameDecoder::rough(*source) : std::make_unique<FrameDecoder>(*source)) {}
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

/** The audio tracks as a JSON array. */
std::string describeTracks(const Media& media) {
    std::string all;
    for (int t = 0; const AVStream* a = media.soundStream(t); t++) {
        const AVCodecParameters* par = a->codecpar;
        const AVDictionaryEntry* lang = av_dict_get(a->metadata, "language", nullptr, 0);
        char layout[64] = "";
        av_channel_layout_describe(&par->ch_layout, layout, sizeof layout);
        const AVCodecDescriptor* kind = avcodec_descriptor_get(par->codec_id);
        const bool lossless = kind && !(kind->props & AV_CODEC_PROP_LOSSY);
        const int bits = !lossless ? 0 : par->bits_per_raw_sample > 0 ? par->bits_per_raw_sample : par->bits_per_coded_sample;
        all += (all.empty() ? "" : ",") + ("{\"codec\":" + quote(avcodec_get_name(par->codec_id))) +
               ",\"channels\":" + std::to_string(par->ch_layout.nb_channels) + ",\"sampleRate\":" + std::to_string(par->sample_rate) +
               ",\"language\":" + quote(lang ? lang->value : "") + ",\"layout\":" + quote(layout) +
               ",\"bitrate\":" + std::to_string(std::max<int64_t>(0, par->bit_rate)) + ",\"bits\":" + std::to_string(bits) +
               ",\"default\":" + (a->disposition & AV_DISPOSITION_DEFAULT ? "true" : "false") + "}";
    }
    return "[" + all + "]";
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

    // Where frame 0 sits on ExoPlayer's clock: it starts transport and program streams at their first timestamp, others at 0.
    int64_t offset = av_rescale_q(s.frame(0).pts, st->time_base, AV_TIME_BASE_Q);
    if (!strncmp(ctx->iformat->name, "mpeg", 4) && ctx->start_time != AV_NOPTS_VALUE) offset -= ctx->start_time;

    const int others = int(ctx->nb_streams) - 1 - s.soundTracks();
    const char* transfer = av_color_transfer_name(par->color_trc);
    return "{\"container\":" + quote(s.images() ? "images" : ctx->iformat->name) +
           ",\"codec\":" + quote(avcodec_get_name(par->codec_id)) +
           ",\"width\":" + std::to_string(par->width) + ",\"height\":" + std::to_string(par->height) +
           ",\"rotation\":" + std::to_string(s.rotation()) +
           ",\"pixelAspect\":" + std::to_string(av_q2d(sar)) +
           ",\"bitDepth\":" + std::to_string(s.bitDepth()) +
           ",\"transfer\":" + quote(transfer ? transfer : "unknown") +
           ",\"videoBitrate\":" + std::to_string(int64_t(seconds > 0 ? bytes * 8 / seconds : 0)) +
           ",\"otherTracks\":" + std::to_string(others) + ",\"playerOffsetUs\":" + std::to_string(offset) + ",\"audio\":" + describeTracks(s) + "}";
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

/** What NativeTracks in Kotlin holds. */
constexpr int LONGS = 3, INTS = 15;

std::vector<SoundTrack> tracksFrom(JNIEnv* env, jlongArray longs, jintArray ints, jdoubleArray gains, jobjectArray languages) {
    const jsize n = env->GetArrayLength(gains);
    std::vector<jlong> l(n * LONGS);
    std::vector<jint> i(n * INTS);
    std::vector<jdouble> g(n);
    env->GetLongArrayRegion(longs, 0, n * LONGS, l.data());
    env->GetIntArrayRegion(ints, 0, n * INTS, i.data());
    env->GetDoubleArrayRegion(gains, 0, n, g.data());
    if (env->ExceptionCheck()) throw JavaException{};
    std::vector<SoundTrack> v;
    for (jsize k = 0; k < n; k++) {
        const jlong* a = &l[k * LONGS];
        const jint* b = &i[k * INTS];
        SoundTrack t;
        if (a[0]) {
            t.file = std::dynamic_pointer_cast<SoundFile>(mediaAt(a[0]));
            if (!t.file) throw Error("This is not an audio file.");
        }
        t.shift = a[1];
        t.bitrate = a[2];
        t.track = b[0];
        t.ownLanguage = b[1];
        t.isDefault = b[2];
        t.codec = static_cast<SoundCodec>(b[3]);
        t.rate = b[4];
        t.channels = b[5];
        t.bits = b[6];
        t.inputs = b[7];
        t.map.assign(b + 9, b + 9 + b[8]);
        t.gain = g[k];
        auto text = static_cast<jstring>(env->GetObjectArrayElement(languages, k));
        t.language = textOf(env, text);
        env->DeleteLocalRef(text);
        v.push_back(std::move(t));
    }
    return v;
}

/** The finished sound of one track, for playing. */
struct StreamHandle {
    SoundStream sound;
    std::vector<std::vector<float>> block;
    std::vector<float*> planes;
    StreamHandle(const SoundTrack& track, const Layout& layout)
        : sound(track, layout), block(sound.format().layout.nb_channels, std::vector<float>(4096)) {
        for (auto& b : block) planes.push_back(b.data());
    }
};

}  // namespace

extern "C" JNIEXPORT jint JNI_OnLoad(JavaVM* vm, void*) {
    if (av_jni_set_java_vm(vm, nullptr) < 0) return JNI_ERR;
    av_log_set_level(AV_LOG_WARNING);
    av_log_set_callback(logToAndroid);
    return JNI_VERSION_1_6;
}

JNI(jstring, version)(JNIEnv* env, jobject) {
    std::string s = std::string("FFmpeg ") + av_version_info() + "\n" + avcodec_license();
    for (const char* name : {"h264_mediacodec", "hevc_mediacodec", "png", "aac", "ac3", "flac", "pcm_s16le", "pcm_s24le", "libopus", "libmp3lame"})
        s += std::string("\nencoder ") + name +
             (avcodec_find_encoder_by_name(name) ? ": yes" : ": MISSING");
    s += std::string("\ndecoder libdav1d: ") +
         (avcodec_find_decoder_by_name("libdav1d") ? "yes" : "MISSING");
    return env->NewStringUTF(s.c_str());
}

JNI(jlong, openSource)(JNIEnv* env, jobject, jint fd, jobject progress) {
    return guard(env, [&] {
        return keep(std::make_shared<Source>(fd, progressFrom(env, progress)));
    });
}
/** open is a Kotlin ImageOpener. */
JNI(jlong, openImages)(JNIEnv* env, jobject, jobjectArray names, jlongArray sizes, jint rate, jint per, jobject open) {
    return guard(env, [&] {
        const jsize n = env->GetArrayLength(sizes);
        std::vector<int64_t> bytes(n);
        env->GetLongArrayRegion(sizes, 0, n, reinterpret_cast<jlong*>(bytes.data()));
        std::vector<std::string> list;
        for (jsize i = 0; i < n && !env->ExceptionCheck(); i++) {
            auto text = static_cast<jstring>(env->GetObjectArrayElement(names, i));
            list.push_back(textOf(env, text));
            env->DeleteLocalRef(text);
        }
        if (env->ExceptionCheck()) throw JavaException{};
        return keep(std::make_shared<Source>(std::make_shared<Images>(std::move(list), std::move(bytes), AVRational{rate, per}, openerFrom(env, open))));
    });
}
JNI(jlong, openSound)(JNIEnv* env, jobject, jint fd, jobject progress) {
    return guard(env, [&] { return keep(std::make_shared<SoundFile>(fd, progressFrom(env, progress))); });
}
JNI(void, closeFile)(JNIEnv*, jobject, jlong file) {
    MediaRef last;  // freed outside the lock, which may take a while
    std::lock_guard lock(filesLock);
    if (const auto found = files.find(file); found != files.end()) {
        last = std::move(found->second);
        files.erase(found);
    }
}
JNI(jstring, describeSound)(JNIEnv* env, jobject, jlong file) {
    return guard(env, [&] {
        const MediaRef m = mediaAt(file);
        int64_t longest = 0;
        for (int t = 0; t < m->soundTracks(); t++) longest = std::max(longest, m->extent(t).end - m->extent(t).start);
        return env->NewStringUTF(("{\"durationUs\":" + std::to_string(longest / 1000) + ",\"audio\":" + describeTracks(*m) + "}").c_str());
    });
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

JNI(jlong, openDecoder)(JNIEnv* env, jobject, jlong source, jboolean rough) {
    return guard(env,
                 [&] { return reinterpret_cast<jlong>(new DecoderHandle(sourceAt(source), rough)); });
}
JNI(void, closeDecoder)(JNIEnv*, jobject, jlong decoder) {
    delete reinterpret_cast<DecoderHandle*>(decoder);
}
JNI(void, renderFrame)(JNIEnv* env, jobject, jlong decoder, jint frame, jobject bitmap) {
    guard(env, [&] {
        auto* d = reinterpret_cast<DecoderHandle*>(decoder);
        const AVFrame* f = d->decoder->get(frame);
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
        const AVFrame* f = d->decoder->get(frame);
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

JNI(jstring, pictureProblem)(JNIEnv* env, jobject, jlong source, jint container) {
    return guard(env, [&] {
        return env->NewStringUTF(pictureProblem(*sourceAt(source), static_cast<Container>(container)).c_str());
    });
}

// Segments are given as one source each and, in ranges, their first and last frame in turn. start is when in the
// edited video the first one begins, in nanoseconds. longs, ints, gains and languages describe the audio tracks.
#define SEGMENTS jlongArray sources, jintArray ranges, jlong start
#define TRACKS jlongArray longs, jintArray ints, jdoubleArray gains, jobjectArray languages

/** Why each track cannot be copied, or empty where it can. Reads a little of the files. */
JNI(jobjectArray, copyProblems)(JNIEnv* env, jobject, SEGMENTS, TRACKS, jint container, jboolean exact) {
    return guard(env, [&] {
        const auto tracks = tracksFrom(env, longs, ints, gains, languages);
        const auto layout = Layout::of(segmentsFrom(env, sources, ranges), NANO, start);
        jobjectArray all = env->NewObjectArray(static_cast<jsize>(tracks.size()), env->FindClass("java/lang/String"), nullptr);
        for (size_t i = 0; all && i < tracks.size(); i++) {
            jstring text = env->NewStringUTF(copyProblem(tracks[i], layout, static_cast<Container>(container), exact).c_str());
            env->SetObjectArrayElement(all, static_cast<jsize>(i), text);
            env->DeleteLocalRef(text);
        }
        return all;
    });
}

/** The highest sample value of the first track before its gain. */
JNI(jdouble, peak)(JNIEnv* env, jobject, SEGMENTS, TRACKS, jobject progress) {
    return guard(env, [&] {
        return jdouble(peakOf(tracksFrom(env, longs, ints, gains, languages).at(0), Layout::of(segmentsFrom(env, sources, ranges), NANO, start),
                              progressFrom(env, progress)));
    });
}

/** Writes a file with the first track only. Returns the number of clipped samples, as the other exports do. */
JNI(jlong, saveSound)(JNIEnv* env, jobject, SEGMENTS, TRACKS, jint container, jint fd, jobject progress) {
    return guard(env, [&] {
        return jlong(saveSound(tracksFrom(env, longs, ints, gains, languages).at(0), Layout::of(segmentsFrom(env, sources, ranges), NANO, start),
                               static_cast<Container>(container), fd, progressFrom(env, progress)));
    });
}

JNI(jlong, openStream)(JNIEnv* env, jobject, SEGMENTS, TRACKS) {
    return guard(env, [&] {
        return reinterpret_cast<jlong>(new StreamHandle(tracksFrom(env, longs, ints, gains, languages).at(0),
                                                        Layout::of(segmentsFrom(env, sources, ranges), NANO, start)));
    });
}
JNI(void, closeStream)(JNIEnv*, jobject, jlong stream) {
    delete reinterpret_cast<StreamHandle*>(stream);
}
/** Fills out with this many samples per channel from sample first on, interleaved. */
JNI(void, readStream)(JNIEnv* env, jobject, jlong stream, jlong first, jshortArray out, jint count) {
    guard(env, [&] {
        auto* s = reinterpret_cast<StreamHandle*>(stream);
        const int channels = int(s->planes.size()), size = int(s->block[0].size());
        std::vector<jshort> mixed(size_t(size) * channels);
        s->sound.seek(first);
        for (int done = 0; done < count;) {
            const int n = std::min(size, count - done);
            s->sound.read(s->planes.data(), 0, n);
            for (int i = 0; i < n; i++)
                for (int c = 0; c < channels; c++)
                    mixed[size_t(i) * channels + c] = jshort(std::clamp(std::lrint(s->planes[c][i] * 32768.f), -32768L, 32767L));
            env->SetShortArrayRegion(out, done * channels, n * channels, mixed.data());
            if (env->ExceptionCheck()) throw JavaException{};
            done += n;
        }
    });
}

/**
 * Where the sound of the first track comes from, five numbers for each run without a cut: when it begins in the edited
 * video, its length, where it begins in the file, all in nanoseconds, the number of the file's track, and which file
 * that is: a place in sources, -1 for the added file, or -2 for silence.
 */
JNI(jlongArray, soundPieces)(JNIEnv* env, jobject, SEGMENTS, TRACKS) {
    return guard(env, [&] {
        const auto track = tracksFrom(env, longs, ints, gains, languages).at(0);
        const auto segments = segmentsFrom(env, sources, ranges);
        std::vector<int64_t> all;
        for (const Piece& p : piecesOf(track, Layout::of(segments, NANO, start))) {
            int64_t which = p.media ? -1 : -2;
            for (size_t i = 0; p.media && i < segments.size() && which < 0; i++)
                if (segments[i].source == p.media) which = int64_t(i);
            all.insert(all.end(), {p.out, p.length, p.from, p.track, which});
        }
        return toLongs(env, all);
    });
}

JNI(jlong, openLoudness)(JNIEnv* env, jobject, jlong file, jint track, jint channels, jint inputs, jintArray map) {
    return guard(env, [&] {
        std::vector<int> m(env->GetArrayLength(map));
        env->GetIntArrayRegion(map, 0, jsize(m.size()), m.data());
        return reinterpret_cast<jlong>(new Loudness(mediaAt(file), track, channels, inputs, std::move(m)));
    });
}
JNI(void, closeLoudness)(JNIEnv*, jobject, jlong handle) {
    delete reinterpret_cast<Loudness*>(handle);
}
/** Fills out from this stretch of 5 ms on. 16384 is full scale; the numbers have no sign. */
JNI(void, readLoudness)(JNIEnv* env, jobject, jlong handle, jlong first, jshortArray out) {
    guard(env, [&] {
        std::vector<float> peaks(env->GetArrayLength(out));
        reinterpret_cast<Loudness*>(handle)->read(first, peaks.data(), int(peaks.size()));
        std::vector<jshort> small(peaks.size());
        // Rounded up, so that only silence is 0.
        for (size_t i = 0; i < peaks.size(); i++) small[i] = jshort(uint16_t(std::min(65535.f, std::ceil(peaks[i] * 16384))));
        env->SetShortArrayRegion(out, 0, jsize(small.size()), small.data());
    });
}

/** The number of the container for sound of this codec on its own, by FFmpeg's name for it. */
JNI(jint, soundFileFor)(JNIEnv* env, jobject, jstring codec) {
    const char* name = env->GetStringUTFChars(codec, nullptr);
    const AVCodecDescriptor* d = name ? avcodec_descriptor_get_by_name(name) : nullptr;
    if (name) env->ReleaseStringUTFChars(codec, name);
    return static_cast<jint>(soundFileFor(d ? d->id : AV_CODEC_ID_NONE));
}

JNI(jstring, joinProblem)(JNIEnv* env, jobject, jlong first, jlong other) {
    return guard(env, [&] { return env->NewStringUTF(joinProblem(*sourceAt(first), *sourceAt(other)).c_str()); });
}
JNI(jboolean, needsSetsInStream)(JNIEnv* env, jobject, jlong first, jlong other) {
    return guard(env, [&] { return jboolean(needsSetsInStream(*sourceAt(first), *sourceAt(other))); });
}

// How players shall show the picture: turned clockwise by this much more, and with this width to this height, or 0 to 0.
#define LOOK jint turn, jint wide, jint high

JNI(jlong, exportCopy)(JNIEnv* env, jobject, SEGMENTS, TRACKS, LOOK, jint container, jint fd, jobject progress) {
    return guard(env, [&] {
        return jlong(copySegments(segmentsFrom(env, sources, ranges), tracksFrom(env, longs, ints, gains, languages), start,
                                  static_cast<Container>(container), fd, progressFrom(env, progress), {turn, {wide, high}}));
    });
}

/** Empty if video can be encoded for this container, else why not. */
JNI(jstring, encodeProblem)(JNIEnv* env, jobject, jint container) {
    return guard(env, [&] { return env->NewStringUTF(encodeProblem(static_cast<Container>(container)).c_str()); });
}

JNI(jstring, outputCodec)(JNIEnv* env, jobject, jlong source, jint container) {
    return guard(env, [&] { return env->NewStringUTF(outputCodec(*sourceAt(source), static_cast<Container>(container))); });
}

/** One warning per line. */
JNI(jstring, reencodeWarnings)(JNIEnv* env, jobject, jlong main, jlongArray sources, jintArray ranges, jint container) {
    return guard(env, [&] {
        std::string all;
        for (auto& w : reencodeWarnings(*sourceAt(main), segmentsFrom(env, sources, ranges), static_cast<Container>(container))) all += (all.empty() ? "" : "\n") + w;
        return env->NewStringUTF(all.c_str());
    });
}

JNI(jlong, exportReencode)(JNIEnv* env, jobject, jlong main, SEGMENTS, TRACKS, LOOK, jint container, jint fd, jobject progress) {
    return guard(env, [&] {
        return jlong(reencodeSegments(*sourceAt(main), segmentsFrom(env, sources, ranges), tracksFrom(env, longs, ints, gains, languages),
                                      start, static_cast<Container>(container), fd, progressFrom(env, progress), {turn, {wide, high}}));
    });
}

/** For tests: a track's sound as mono samples, from the first frame's time to the end of the last frame. */
JNI(jfloatArray, readAudio)(JNIEnv* env, jobject, jlong source, jint track, jint rate) {
    return guard(env, [&] {
        const auto s = sourceAt(source);
        const int last = s->frameCount() - 1;
        const int64_t from = av_rescale_q(s->frame(0).pts, s->video()->time_base, NANO);
        const int64_t until = av_rescale_q(s->frameEnd(last), s->video()->time_base, NANO);
        const auto n = static_cast<jsize>(av_rescale(until - from, rate, NANO.den));
        std::vector<float> samples(n);
        float* plane = samples.data();
        AudioReader(s, track, from, until, {rate, AV_CHANNEL_LAYOUT_MONO}).read(&plane, 0, n);
        jfloatArray a = env->NewFloatArray(n);
        if (a) env->SetFloatArrayRegion(a, 0, n, plane);
        return a;
    });
}

/** For tests: shows that copied sound has the same packets as its source. */
JNI(jlongArray, audioPacketHashes)(JNIEnv* env, jobject, jlong file, jint track) {
    return guard(env, [&] { return toLongs(env, audioPacketHashes(mediaAt(file), track)); });
}

/** For tests: proves that a copy holds the same compressed video as its source. */
JNI(jlongArray, videoPacketHashes)(JNIEnv* env, jobject, jlong source, jint first, jint last) {
    return guard(env, [&] {
        return toLongs(env, videoPacketHashes(*sourceAt(source), first, last));
    });
}
