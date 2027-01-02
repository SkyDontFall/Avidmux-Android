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
#include <cstring>
#include <mutex>
#include <unordered_map>

#include "animation.h"
#include "black.h"
#include "borders.h"
#include "compose.h"
#include "scenes.h"
#include "decoder.h"
#include "describe.h"
#include "grab.h"
#include "audio.h"
#include "join.h"
#include "reencode.h"
#include "remux.h"
#include "render.h"
#include "images.h"
#include "follow.h"
#include "steady.h"
#include "looks.h"
#include "text.h"
#include "stage.h"
#include "transition.h"

extern "C" {
#include <libavcodec/jni.h>
}

#define JNI(ret, name) extern "C" JNIEXPORT ret JNICALL Java_app_reelseam_engine_Native_##name

namespace {

void logToAndroid(void*, int level, const char* format, va_list args) {
    if (level > av_log_get_level()) return;
    __android_log_vprint(level <= AV_LOG_ERROR ? ANDROID_LOG_ERROR : ANDROID_LOG_WARN, "FFmpeg",
                         format, args);
}

struct JavaException {};  // an exception is already pending in the JVM

void rethrow(JNIEnv* env) {
    const char* type = "app/reelseam/engine/EngineException";
    std::string text;
    try {
        throw;
    } catch (const JavaException&) {
        return;
    } catch (const Cancelled&) {
        type = "java/util/concurrent/CancellationException";
        text = "Cancelled";
    } catch (const PhoneDecoderError& e) {
        type = "app/reelseam/engine/PhoneDecoderException";
        text = e.what();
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

/** As UTF-8. JNI's own functions for that write some characters in a way that only Java knows. */
std::string textOf(JNIEnv* env, jstring text) {
    const jsize n = env->GetStringLength(text);
    std::vector<jchar> chars(n);
    env->GetStringRegion(text, 0, n, chars.data());
    if (env->ExceptionCheck()) throw JavaException{};
    std::string s;
    for (jsize i = 0; i < n; i++) {
        uint32_t c = chars[i];
        if (c >= 0xD800 && c < 0xDC00 && i + 1 < n && chars[i + 1] >> 10 == 0x37) c = 0x10000 + ((c & 0x3FF) << 10 | (chars[++i] & 0x3FF));
        else if (c >= 0xD800 && c < 0xE000) c = 0xFFFD;  // half a character
        if (c < 0x80) s += char(c);
        else if (c < 0x800) (s += char(0xC0 | c >> 6)) += char(0x80 | (c & 0x3F));
        else if (c < 0x10000) ((s += char(0xE0 | c >> 12)) += char(0x80 | (c >> 6 & 0x3F))) += char(0x80 | (c & 0x3F));
        else (((s += char(0xF0 | c >> 18)) += char(0x80 | (c >> 12 & 0x3F))) += char(0x80 | (c >> 6 & 0x3F))) += char(0x80 | (c & 0x3F));
    }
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
    /** Makes finished pictures of the frames, if there are effects. */
    std::unique_ptr<Stage> stage;
    Size size;
    Colors colors;
    FramePool pool;
    DecoderHandle(const SourceRef& s, bool rough, bool phones)
        : source(s), decoder(rough ? FrameDecoder::rough(*source) : std::make_unique<FrameDecoder>(*source, 160 << 20, phones)) {}
};

/** Layers for still pictures and exports. Its compositor is for still pictures, of the size and colors that the last one had. */
struct LayersHandle {
    std::shared_ptr<const LayerPlans> plans;
    std::unique_ptr<Compositor> compositor;
    Size size;
    Colors colors;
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

std::vector<std::string> textsOf(JNIEnv* env, jobjectArray array) {
    std::vector<std::string> v;
    for (jsize i = 0, n = env->GetArrayLength(array); i < n; i++) {
        auto text = static_cast<jstring>(env->GetObjectArrayElement(array, i));
        if (env->ExceptionCheck()) throw JavaException{};
        v.push_back(textOf(env, text));
        env->DeleteLocalRef(text);
    }
    return v;
}

/** What nativeRanges() in Kotlin says for each segment: 18 numbers, and then three for each frame of its transition. effects has what Effects.toNative() makes for each segment, or is null where they do not matter. */
std::vector<Segment> segmentsOf(const std::vector<jlong>& handles, const std::vector<jlong>& r) {
    constexpr size_t EACH = 18;
    std::vector<Segment> v;
    size_t at = 0;
    for (size_t i = 0; i < handles.size(); i++) {
        const jlong* a = r.data() + at;
        if (at + EACH > r.size() || a[15] < 0 || a[15] > jlong(Transition::Kind::Zoom) || a[17] < 0 || size_t(a[17]) > (r.size() - at - EACH) / 3) throw Error("The segments are not valid.");
        Transition t{static_cast<Transition::Kind>(a[15]), a[16], {}};
        for (jlong k = 0; k < a[17]; k++) {
            const jlong* f = a + EACH + 3 * k;
            t.frames.push_back({f[0], int(f[1]), int(f[2])});
        }
        at += EACH + 3 * size_t(a[17]);
        v.push_back({sourceAt(handles[i]), int(a[0]), int(a[1]), {}, {int(a[2]), a[3] != 0, a[4], a[5], int(a[6]), a[7] != 0, a[8] != 0, int(a[9]), a[10]},
                     std::move(t), int(a[11]), int(a[12]), a[13], a[14]});
    }
    return v;
}

std::vector<Segment> segmentsFrom(JNIEnv* env, jlongArray sources, jlongArray ranges, jobjectArray effects = nullptr) {
    const jsize n = env->GetArrayLength(sources);
    std::vector<jlong> handles(n);
    std::vector<jlong> r(size_t(env->GetArrayLength(ranges)));
    env->GetLongArrayRegion(sources, 0, n, handles.data());
    env->GetLongArrayRegion(ranges, 0, jsize(r.size()), r.data());
    if (env->ExceptionCheck()) throw JavaException{};
    auto v = segmentsOf(handles, r);
    if (effects) {
        const auto texts = textsOf(env, effects);
        for (jsize i = 0; i < n; i++) v[i].effects = Effects::parse(texts.at(i));
    }
    return v;
}

/** What Flat in Kotlin holds for each track. After those of all tracks, longs has the numbers of the segment for each one that is the sound of a layer. */
constexpr int LONGS = 4, INTS = 24;

std::vector<SoundTrack> tracksFrom(JNIEnv* env, jlongArray longs, jintArray ints, jdoubleArray gains, jobjectArray languages) {
    const jsize n = env->GetArrayLength(languages);
    std::vector<jlong> l(size_t(std::max(n * LONGS, env->GetArrayLength(longs))));
    std::vector<jint> i(n * INTS);
    std::vector<jdouble> g(size_t(env->GetArrayLength(gains)));
    env->GetLongArrayRegion(longs, 0, jsize(l.size()), l.data());
    env->GetIntArrayRegion(ints, 0, n * INTS, i.data());
    env->GetDoubleArrayRegion(gains, 0, jsize(g.size()), g.data());
    if (env->ExceptionCheck()) throw JavaException{};
    // For each track: the gain, the number of points of the volume curve and each as time and dB, the number of fades and each as four times and a segment.
    size_t at = 0;
    const auto next = [&] {
        if (at >= g.size()) throw Error("The sound settings are incomplete.");
        return g[at++];
    };
    const auto count = [&] {
        const double c = next();
        if (!(c >= 0 && c <= 100000)) throw Error("The sound settings are not valid.");
        return size_t(c);
    };
    std::vector<SoundTrack> v;
    auto layers = l.begin() + n * LONGS;
    for (jsize k = 0; k < n; k++) {
        const jlong* a = &l[k * LONGS];
        const jint* b = &i[k * INTS];
        SoundTrack t;
        if (b[22]) {
            constexpr ptrdiff_t EACH = 18;
            if (l.end() - layers < EACH) throw Error("The sound settings are incomplete.");
            t.layer = segmentsOf({a[0]}, {layers, layers + EACH}).at(0);
            t.begins = a[3];
            layers += EACH;
        } else if (a[0]) {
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
        t.gain = next();
        for (size_t c = count(); c > 0; c--) {
            const double time = next();
            t.curve.emplace_back(time, next());
        }
        for (size_t c = count(); c > 0; c--) {
            SoundTrack::Ramp r{};
            r.zoneStart = next(), r.zoneEnd = next(), r.zero = next(), r.full = next(), r.segment = int(next());
            t.ramps.push_back(r);
        }
        t.shape = {b[15], b[16], b[17], b[18]};
        t.pitch = b[19];
        t.tempo = b[20];
        t.noise = b[23];
        if (t.tempo != 100 && !t.file) throw Error("Only an added file can have another tempo.");
        auto text = static_cast<jstring>(env->GetObjectArrayElement(languages, k));
        t.language = textOf(env, text);
        env->DeleteLocalRef(text);
        if (!b[21]) v.push_back(std::move(t));
        else if (v.empty()) throw Error("The sound settings do not fit.");
        else v.back().parts.push_back(std::move(t));
    }
    if (at != g.size() || layers != l.end()) throw Error("The sound settings do not fit.");
    return v;
}

Extras extrasFrom(JNIEnv* env, jobjectArray tags, bool trackNames, jlongArray chapterStarts, jobjectArray chapterNames, jlongArray subtitleVideos,
                  jintArray subtitleInts, jobjectArray subtitleTexts) {
    Extras e;
    const auto words = textsOf(env, tags), names = textsOf(env, chapterNames);
    for (size_t i = 0; i + 1 < words.size(); i += 2) e.tags.emplace_back(words[i], words[i + 1]);
    e.trackNames = trackNames;
    std::vector<jlong> starts(names.size());
    env->GetLongArrayRegion(chapterStarts, 0, jsize(starts.size()), starts.data());
    if (env->ExceptionCheck()) throw JavaException{};
    for (size_t i = 0; i < names.size(); i++) e.chapters.push_back({starts[i], names[i]});

    const auto texts = textsOf(env, subtitleTexts);
    std::vector<jlong> videos(texts.size() / 3);
    std::vector<jint> ints(3 * videos.size());
    env->GetLongArrayRegion(subtitleVideos, 0, jsize(videos.size()), videos.data());
    env->GetIntArrayRegion(subtitleInts, 0, jsize(ints.size()), ints.data());
    if (env->ExceptionCheck()) throw JavaException{};
    // For each: the track that it belongs to, which comes in one piece, its number in the videos or -1 for a file, and whether it is on at first.
    for (size_t i = 0; i < videos.size(); i++) {
        if (i == 0 || ints[3 * i] != ints[3 * i - 3]) {
            Subtitles s;
            s.number = ints[3 * i + 1];
            s.isDefault = ints[3 * i + 2];
            s.language = texts[3 * i];
            s.name = texts[3 * i + 1];
            e.subtitles.push_back(std::move(s));
        }
        if (ints[3 * i + 1] < 0) e.subtitles.back().added.push_back({TextTrack::read(texts[3 * i + 2]), videos[i] ? sourceAt(videos[i]) : nullptr});
    }
    return e;
}

/** As ExportReport in Kotlin reads it. */
jdoubleArray toReport(JNIEnv* env, const SoundReport& report) {
    const jdouble v[] = {jdouble(report.clipped), report.lowest};
    jdoubleArray a = env->NewDoubleArray(2);
    if (a) env->SetDoubleArrayRegion(a, 0, 2, v);
    return a;
}

/**
 * What a transition shows beside a frame: number otherFrame of this decoder, or nothing if that is 0. kind and share are as for between(). Then the
 * layers over it, or 0, and the time in the edit.
 */
#define BESIDE jlong other, jint otherFrame, jint kind, jdouble share, jlong layers, jlong timeUs
#define ALL_BESIDE other, otherFrame, kind, share, layers, timeUs

/** The finished picture, or null if this decoder gives the frames as they are. */
FramePtr finishedFrame(DecoderHandle* d, jint frame, BESIDE) {
    if (!d->stage) {
        if (other || layers) throw Error("Transitions and layers need a size of the picture.");
        return nullptr;
    }
    FramePtr f = d->stage->get(frame);
    if (other) {
        auto* o = reinterpret_cast<DecoderHandle*>(other);
        if (!o->stage) throw Error("Transitions need a size of the picture.");
        f = between(std::move(f), o->stage->get(otherFrame).get(), static_cast<Transition::Kind>(kind), share, d->pool);
    }
    if (!layers) return f;
    auto* l = reinterpret_cast<LayersHandle*>(layers);
    if (!l->compositor || l->size != d->size || l->colors != d->colors) l->compositor = std::make_unique<Compositor>(*l->plans, d->size, d->colors), l->size = d->size, l->colors = d->colors;
    return l->compositor->put(std::move(f), timeUs);
}

/** The layers of this handle, or none if it is 0, over an export whose frames have these times. */
Overlay overlayFrom(JNIEnv* env, jlong layers, jlongArray times) {
    if (!layers) return {};
    Overlay o{reinterpret_cast<LayersHandle*>(layers)->plans, std::vector<int64_t>(size_t(env->GetArrayLength(times)))};
    env->GetLongArrayRegion(times, 0, jsize(o.times.size()), reinterpret_cast<jlong*>(o.times.data()));
    if (env->ExceptionCheck()) throw JavaException{};
    return o;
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
        if (env->ExceptionCheck()) throw JavaException{};
        std::vector<std::string> list = textsOf(env, names);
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
        return env->NewStringUTF(describeSound(*mediaAt(file)).c_str());
    });
}
/** Of an SRT or ASS file. Throws if this is something else. */
JNI(jstring, describeSubtitles)(JNIEnv* env, jobject, jstring text) {
    return guard(env, [&] { return env->NewStringUTF(describeSubtitles(*TextTrack::read(textOf(env, text))).c_str()); });
}
JNI(jstring, describeSource)(JNIEnv* env, jobject, jlong source) {
    return guard(env, [&] { return env->NewStringUTF(describe(*sourceAt(source)).c_str()); });
}
JNI(jstring, describeDetails)(JNIEnv* env, jobject, jlong source) {
    return guard(env, [&] { return env->NewStringUTF(describeDetails(*sourceAt(source)).c_str()); });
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

JNI(jlong, openDecoder)(JNIEnv* env, jobject, jlong source, jboolean rough, jboolean phones) {
    return guard(env,
                 [&] { return reinterpret_cast<jlong>(new DecoderHandle(sourceAt(source), rough, phones)); });
}
JNI(void, closeDecoder)(JNIEnv*, jobject, jlong decoder) {
    delete reinterpret_cast<DecoderHandle*>(decoder);
}
JNI(void, finishFrames)(JNIEnv* env, jobject, jlong decoder, jlong main, jstring effects, jint width, jint height, jint colors) {
    guard(env, [&] {
        auto* d = reinterpret_cast<DecoderHandle*>(decoder);
        d->stage.reset();
        if (!width) return;
        d->size = {width, height}, d->colors = Colors::of(*sourceAt(main)).converted(static_cast<Colors::Convert>(colors));
        d->stage = std::make_unique<Stage>(*d->source, *d->decoder, Effects::parse(textOf(env, effects)), d->size, d->colors);
    });
}
/** The videos of the layers are given as segments are, and text is what LayersOnTop in Kotlin writes. */
JNI(jlong, openLayers)(JNIEnv* env, jobject, jlongArray sources, jlongArray ranges, jobjectArray effects, jstring text) {
    return guard(env, [&] {
        auto plans = std::make_shared<const LayerPlans>(LayerPlans::parse(textOf(env, text), segmentsFrom(env, sources, ranges, effects)));
        return reinterpret_cast<jlong>(new LayersHandle{std::move(plans), nullptr, {}, {}});
    });
}
JNI(void, closeLayers)(JNIEnv*, jobject, jlong layers) { delete reinterpret_cast<LayersHandle*>(layers); }
/** The first layer of what LayersOnTop in Kotlin writes, for playing. */
JNI(jlong, openLayerPicture)(JNIEnv* env, jobject, jstring text, jint width, jint height, jdouble scale) {
    return guard(env, [&] {
        return reinterpret_cast<jlong>(new LayerPicture(LayerPlans::parse(textOf(env, text), {}).layers.at(0), {width, height}, scale));
    });
}
JNI(void, closeLayerPicture)(JNIEnv*, jobject, jlong picture) { delete reinterpret_cast<LayerPicture*>(picture); }
/** Width, height, and how long an animation is. */
JNI(jlongArray, layerPictureFacts)(JNIEnv* env, jobject, jlong picture) {
    const auto* p = reinterpret_cast<LayerPicture*>(picture);
    return toLongs(env, {p->size().width, p->size().height, p->length()});
}
JNI(jint, layerPictureAt)(JNIEnv*, jobject, jlong picture, jlong time) { return reinterpret_cast<LayerPicture*>(picture)->numberAt(time); }
JNI(void, drawLayerPicture)(JNIEnv* env, jobject, jlong picture, jint n, jobject bitmap) {
    guard(env, [&] {
        AndroidBitmapInfo info;
        if (AndroidBitmap_getInfo(env, bitmap, &info) < 0 || info.format != ANDROID_BITMAP_FORMAT_RGBA_8888) throw Error("The picture of a layer could not be written.");
        const FramePtr f = reinterpret_cast<LayerPicture*>(picture)->get(n, {int(info.width), int(info.height)});
        void* pixels;
        if (AndroidBitmap_lockPixels(env, bitmap, &pixels) < 0) throw Error("The picture of a layer could not be written.");
        for (uint32_t y = 0; y < info.height; y++)
            memcpy(static_cast<uint8_t*>(pixels) + size_t(y) * info.stride, f->data[0] + int64_t(y) * f->linesize[0], size_t(info.width) * 4);
        AndroidBitmap_unlockPixels(env, bitmap);
    });
}
JNI(jstring, lutProblem)(JNIEnv* env, jobject, jstring path) {
    return guard(env, [&] {
        std::string problem;
        try {
            Cube::read(textOf(env, path));
        } catch (const Error& e) {
            problem = e.what();
        }
        return env->NewStringUTF(problem.c_str());
    });
}
JNI(jintArray, pictureSize)(JNIEnv* env, jobject, jstring path) {
    return guard(env, [&] {
        const FramePtr f = readPicture(textOf(env, path));
        return toInts(env, std::vector<int>{f->width, f->height});
    });
}
/** Where the area goes from frame first on: the time where the object was lost or -1, then the time and middle of each frame. */
JNI(jdoubleArray, followArea)(JNIEnv* env, jobject, jlong source, jint first, jint last, jdouble left, jdouble top, jdouble width, jdouble height, jobject progress) {
    return guard(env, [&] {
        const SourceRef held = sourceAt(source);
        const Source& s = *held;
        const auto timeOf = [&](int n) { return double(av_rescale_q(s.frame(n).pts - s.frame(0).pts, s.video()->time_base, {1, 1000000})); };
        Effects::Area area;
        area.left = left, area.top = top, area.width = width, area.height = height;
        const Followed f = follow(s, first, last, area, progressFrom(env, progress));
        std::vector<double> out{f.lost < 0 ? -1. : timeOf(f.lost)};
        for (size_t i = 0; i < f.middles.size(); i++) out.insert(out.end(), {timeOf(first + int(i)), f.middles[i].first, f.middles[i].second});
        jdoubleArray array = env->NewDoubleArray(jsize(out.size()));
        env->SetDoubleArrayRegion(array, 0, jsize(out.size()), out.data());
        return array;
    });
}
JNI(jdoubleArray, examineShake)(JNIEnv* env, jobject, jlong source, jint first, jint last, jint shakiness, jint smoothing, jboolean zooms, jobject progress) {
    return guard(env, [&] {
        const std::vector<Steady> found = examineShake(*sourceAt(source), first, last, progressFrom(env, progress), {shakiness, smoothing, zooms != 0});
        std::vector<double> out;
        for (const Steady& s : found) out.insert(out.end(), {double(s.time), s.x, s.y, s.angle, s.zoom});
        jdoubleArray array = env->NewDoubleArray(jsize(out.size()));
        env->SetDoubleArrayRegion(array, 0, jsize(out.size()), out.data());
        return array;
    });
}
JNI(void, useFont)(JNIEnv* env, jobject, jbyteArray data) {
    guard(env, [&] {
        std::string bytes(size_t(env->GetArrayLength(data)), '\0');
        env->GetByteArrayRegion(data, 0, jsize(bytes.size()), reinterpret_cast<jbyte*>(bytes.data()));
        useFont(std::move(bytes));
    });
}
JNI(void, useNoiseModel)(JNIEnv* env, jobject, jstring path) {
    guard(env, [&] { useNoiseModel(textOf(env, path)); });
}
JNI(void, renderFrame)(JNIEnv* env, jobject, jlong decoder, jint frame, BESIDE, jobject bitmap) {
    guard(env, [&] {
        auto* d = reinterpret_cast<DecoderHandle*>(decoder);
        const FramePtr finished = finishedFrame(d, frame, ALL_BESIDE);
        const AVFrame* f = finished ? finished.get() : d->decoder->get(frame);
        AndroidBitmapInfo info;
        void* pixels;
        if (AndroidBitmap_getInfo(env, bitmap, &info) < 0 ||
            info.format != ANDROID_BITMAP_FORMAT_RGBA_8888 ||
            AndroidBitmap_lockPixels(env, bitmap, &pixels) < 0)
            throw Error("The preview image could not be written.");
        try {
            renderRgba(f, finished ? 0 : d->source->rotation(), static_cast<uint8_t*>(pixels),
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

/** For each frame, how much it looks like the start of a new scene. */
JNI(jfloatArray, sceneScores)(JNIEnv* env, jobject, jlong source, jint first, jint last, jobject progress) {
    return guard(env, [&] {
        const auto scores = sceneScores(*sourceAt(source), first, last, progressFrom(env, progress));
        jfloatArray out = env->NewFloatArray(jsize(scores.size()));
        if (out) env->SetFloatArrayRegion(out, 0, jsize(scores.size()), scores.data());
        return out;
    });
}

/** Left, top, width and height of the picture inside of its black borders, or null. */
JNI(jintArray, findBorders)(JNIEnv* env, jobject, jlong source, jint first, jint last, jstring effects, jobject progress) {
    return guard(env, [&]() -> jintArray {
        const auto c = findBorders(*sourceAt(source), first, last, Effects::parse(textOf(env, effects)), progressFrom(env, progress));
        return c.width ? toInts(env, std::vector<int>{c.left, c.top, c.width, c.height}) : nullptr;
    });
}

/** Writes one frame as PNG to an empty file. */
JNI(void, grabFrame)(JNIEnv* env, jobject, jlong decoder, jint frame, BESIDE, jint fd) {
    guard(env, [&] {
        auto* d = reinterpret_cast<DecoderHandle*>(decoder);
        const FramePtr finished = finishedFrame(d, frame, ALL_BESIDE);
        const AVFrame* f = finished ? finished.get() : d->decoder->get(frame);
        AVRational aspect = f->sample_aspect_ratio;
        if (aspect.num <= 0 || aspect.den <= 0) aspect = {1, 1};
        PacketPtr png = encodePng(f, finished ? 0 : d->source->rotation(), aspect);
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
#define SEGMENTS jlongArray sources, jlongArray ranges, jlong start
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

/** The silent parts of the first track as it is heard, in microseconds of the result: start and end of each, one after the other. */
JNI(jlongArray, silences)(JNIEnv* env, jobject, SEGMENTS, TRACKS, jdouble limit, jlong shortestUs, jlong keepUs, jobject progress) {
    return guard(env, [&]() -> jlongArray {
        const auto track = tracksFrom(env, longs, ints, gains, languages).at(0);
        const auto layout = Layout::of(segmentsFrom(env, sources, ranges), NANO, start);
        std::vector<jlong> times;
        for (const auto& [from, to] : silencesOf(track, layout, limit, shortestUs, keepUs, progressFrom(env, progress))) {
            times.push_back(from);
            times.push_back(to);
        }
        jlongArray out = env->NewLongArray(static_cast<jsize>(times.size()));
        if (out) env->SetLongArrayRegion(out, 0, static_cast<jsize>(times.size()), times.data());
        return out;
    });
}

JNI(jlong, soundBytes)(JNIEnv* env, jobject, SEGMENTS, TRACKS) {
    return guard(env, [&] {
        const Layout layout = Layout::of(segmentsFrom(env, sources, ranges), NANO, start);
        int64_t all = 0;
        for (auto& track : tracksFrom(env, longs, ints, gains, languages)) all += copiedBytes(track, layout);
        return jlong(all);
    });
}

/** Writes a file with the first track only. Returns what became of loud sound, as the other exports do. */
JNI(jdoubleArray, saveSound)(JNIEnv* env, jobject, SEGMENTS, TRACKS, jint container, jint fd, jobject progress) {
    return guard(env, [&] {
        return toReport(env, saveSound(tracksFrom(env, longs, ints, gains, languages).at(0), Layout::of(segmentsFrom(env, sources, ranges), NANO, start),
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
// What the new file says about itself: name and value of each tag in turn, whether tracks keep their names, and the
// start of each chapter in nanoseconds with its name. For each subtitle track, the video that its file belongs to or 0,
// its number in the videos and whether it is on at first, and its language, its name and the text of its file.
#define EXTRAS jobjectArray tags, jboolean trackNames, jlongArray chapterStarts, jobjectArray chapterNames, \
               jlongArray subtitleVideos, jintArray subtitleInts, jobjectArray subtitleTexts
#define ALL_EXTRAS extrasFrom(env, tags, trackNames, chapterStarts, chapterNames, subtitleVideos, subtitleInts, subtitleTexts)

JNI(jdoubleArray, exportCopy)(JNIEnv* env, jobject, SEGMENTS, TRACKS, LOOK, EXTRAS, jint container, jint fd, jobject progress) {
    return guard(env, [&] {
        return toReport(env, copySegments(segmentsFrom(env, sources, ranges), tracksFrom(env, longs, ints, gains, languages), start,
                                          static_cast<Container>(container), fd, progressFrom(env, progress), {turn, {wide, high}}, ALL_EXTRAS));
    });
}

#define ANIMATION jlongArray sources, jlongArray ranges, jobjectArray effects, jlong main, jint pictureWidth, jint pictureHeight, jboolean sdr, jboolean webp, jint width, jint height, \
    jint rate, jint plays, jint quality, jlong layers, jlongArray times

/** main decides about the colors of finished pictures. It is 0 where there are none. */
#define ANIMATION_FROM {webp != 0, width, height, double(rate), plays, quality, {pictureWidth, pictureHeight}, pictureWidth ? Colors::of(*sourceAt(main)).converted(sdr ? Colors::Convert::Picture : Colors::Convert::No) : Colors{}, overlayFrom(env, layers, times)}

JNI(void, writeAnimation)(JNIEnv* env, jobject, ANIMATION, jint fd, jobject progress) {
    guard(env, [&] { writeAnimation(segmentsFrom(env, sources, ranges, effects), ANIMATION_FROM, fd, progressFrom(env, progress)); });
}

JNI(jlong, animationSize)(JNIEnv* env, jobject, ANIMATION, jobject progress) {
    return guard(env, [&] {
        return jlong(animationSize(segmentsFrom(env, sources, ranges, effects), ANIMATION_FROM, progressFrom(env, progress)));
    });
}

/** What VideoSettings.toNative() makes. */
static VideoEncoding encodingFrom(JNIEnv* env, jlongArray encoding) {
    jlong v[13];
    env->GetLongArrayRegion(encoding, 0, 13, v);
    if (env->ExceptionCheck()) throw JavaException{};
    return {static_cast<Encoder>(v[0]), v[1], int(v[2]), int(v[3]), v[4] != 0, double(v[5]), int(v[6]), v[7] != 0, {}, {int(v[8]), int(v[9])}, {int(v[10]), int(v[11])}, v[12] != 0, {}};
}

/** Empty if video can be encoded for this container, else why not. */
JNI(jstring, containerProblem)(JNIEnv* env, jobject, jint container) {
    return guard(env, [&] { return env->NewStringUTF(encodeProblem(static_cast<Container>(container)).c_str()); });
}

JNI(jstring, encodeProblem)(JNIEnv* env, jobject, jlong main, jint container, jlongArray encoding) {
    return guard(env, [&] { return env->NewStringUTF(encodeProblem(*sourceAt(main), static_cast<Container>(container), encodingFrom(env, encoding)).c_str()); });
}

JNI(jstring, newPicture)(JNIEnv* env, jobject, jlong main, jint container, jlongArray encoding) {
    return guard(env, [&] {
        const auto source = sourceAt(main);
        const auto type = static_cast<Container>(container);
        const VideoEncoding how = encodingFrom(env, encoding);
        const auto [width, height] = outputSize(*source, type, how);
        return env->NewStringUTF((outputCodec(*source, type, how) + (" " + std::to_string(width)) + " " + std::to_string(height)).c_str());
    });
}

/** One warning per line. */
JNI(jstring, reencodeWarnings)(JNIEnv* env, jobject, jlong main, jlongArray sources, jlongArray ranges, jint container, jlongArray encoding) {
    return guard(env, [&] {
        std::string all;
        for (auto& w : reencodeWarnings(*sourceAt(main), segmentsFrom(env, sources, ranges), static_cast<Container>(container), encodingFrom(env, encoding)))
            all += (all.empty() ? "" : "\n") + w;
        return env->NewStringUTF(all.c_str());
    });
}

/** Empty if the phone's decoder gives the same pictures as FFmpeg's, else what is different. */
JNI(jstring, phoneDecoderDifference)(JNIEnv* env, jobject, jlongArray sources, jlongArray ranges, jobject progress) {
    return guard(env, [&] { return env->NewStringUTF(phoneDecoderDifference(segmentsFrom(env, sources, ranges), progressFrom(env, progress)).c_str()); });
}

/** For tests. */
JNI(void, breakPhoneDecoder)(JNIEnv*, jobject, jint failAt, jint changeAt) { breakPhoneDecoder(failAt, changeAt); }

JNI(jdoubleArray, exportReencode)(JNIEnv* env, jobject, jlong main, SEGMENTS, TRACKS, LOOK, EXTRAS, jint container, jlongArray encoding, jobjectArray effects, jstring notes,
                           jlong layers, jlongArray times, jint fd, jobject progress) {
    return guard(env, [&] {
        VideoEncoding how = encodingFrom(env, encoding);
        how.folder = textOf(env, notes);
        return toReport(env, reencodeSegments(*sourceAt(main), segmentsFrom(env, sources, ranges, effects), tracksFrom(env, longs, ints, gains, languages),
                                              start, static_cast<Container>(container), fd, progressFrom(env, progress), {turn, {wide, high}}, ALL_EXTRAS, how, overlayFrom(env, layers, times)));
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
