// SPDX-License-Identifier: GPL-3.0-or-later
#pragma once

#include <cctype>
#include <cerrno>
#include <cstdint>
#include <functional>
#include <memory>
#include <stdexcept>
#include <string>
#include <utility>
#include <vector>

extern "C" {
#include <libavcodec/avcodec.h>
#include <libavcodec/bsf.h>
#include <libavformat/avformat.h>
#include <libavutil/avutil.h>
#include <libavutil/channel_layout.h>
#include <libavutil/display.h>
#include <libavutil/imgutils.h>
#include <libavutil/opt.h>
#include <libavutil/pixdesc.h>
}

struct Error : std::runtime_error {
    using std::runtime_error::runtime_error;
};
struct Cancelled : std::runtime_error {
    Cancelled() : std::runtime_error("Cancelled") {}
};

inline std::string avError(int code) {
    char buf[AV_ERROR_MAX_STRING_SIZE] = {};
    av_strerror(code, buf, sizeof buf);
    return buf;
}
inline int check(int code, const char* what) {
    if (code == AVERROR(ENOSPC)) throw Error("The phone's storage is full.");
    if (code < 0) throw Error(std::string(what) + ": " + avError(code));
    return code;
}

/** Called with 0..1 now and then. Returning false cancels the job. */
using Progress = std::function<bool(double)>;
inline void report(const Progress& progress, double value) {
    if (progress && !progress(value)) throw Cancelled();
}

template <auto Free>
struct PtrPtrDeleter {
    template <class T>
    void operator()(T* p) const { Free(&p); }
};
using PacketPtr = std::unique_ptr<AVPacket, PtrPtrDeleter<av_packet_free>>;
using FramePtr = std::unique_ptr<AVFrame, PtrPtrDeleter<av_frame_free>>;
using CodecPtr = std::unique_ptr<AVCodecContext, PtrPtrDeleter<avcodec_free_context>>;
using ParamsPtr = std::unique_ptr<AVCodecParameters, PtrPtrDeleter<avcodec_parameters_free>>;
using BsfPtr = std::unique_ptr<AVBSFContext, PtrPtrDeleter<av_bsf_free>>;

inline PacketPtr newPacket() {
    PacketPtr p(av_packet_alloc());
    if (!p) throw std::bad_alloc();
    return p;
}
inline FramePtr newFrame() {
    FramePtr f(av_frame_alloc());
    if (!f) throw std::bad_alloc();
    return f;
}

constexpr uint64_t FNV_START = 14695981039346656037ull;
/** FNV-1a hash; pass the last result to continue one. */
inline uint64_t fnv1a(const uint8_t* data, int size, uint64_t hash = FNV_START) {
    for (int i = 0; i < size; i++) hash = (hash ^ data[i]) * 1099511628211ull;
    return hash;
}

/** What people call a codec, as codecLabel does in the app. */
inline std::string displayName(AVCodecID id) {
    const AVCodecDescriptor* d = avcodec_descriptor_get(id);
    std::string s = d ? d->name : "unknown";
    static constexpr std::pair<const char*, const char*> NAMES[] = {
        {"h264", "H.264"},       {"mpeg1video", "MPEG-1"}, {"mpeg2video", "MPEG-2"}, {"mpeg4", "MPEG-4"},   {"mjpeg", "Motion JPEG"},
        {"prores", "ProRes"},    {"eac3", "E-AC3"},        {"opus", "Opus"},         {"vorbis", "Vorbis"},
    };
    for (auto& [name, better] : NAMES)
        if (s == name) return better;
    if (s.starts_with("pcm_")) return "PCM";
    for (char& c : s) c = static_cast<char>(toupper(static_cast<unsigned char>(c)));
    return s;
}
