// SPDX-License-Identifier: GPL-3.0-or-later
#include "animated.h"

#include <algorithm>

#include "images.h"

/** A file that is read from its first picture on. */
struct Animated::File {
    struct Close {
        void operator()(AVFormatContext* c) const { avformat_close_input(&c); }
    };
    std::unique_ptr<AVFormatContext, Close> format;
    CodecPtr codec;
    PacketPtr packet = newPacket();
    bool ended = false;

    /** Null if this is no file of these kinds, such as a WebP with one picture. */
    static std::unique_ptr<File> open(const std::string& path) {
        AVFormatContext* raw = avformat_alloc_context();
        if (!raw) throw std::bad_alloc();
        AVDictionary* options = nullptr;
        av_dict_set(&options, "format_whitelist", "gif,apng,webp_anim", 0);
        const int err = avformat_open_input(&raw, ("file:" + path).c_str(), nullptr, &options);
        av_dict_free(&options);
        if (err < 0) return nullptr;
        auto f = std::make_unique<File>();
        f->format.reset(raw);
        if (avformat_find_stream_info(raw, nullptr) < 0 || raw->nb_streams != 1) return nullptr;
        const AVCodecParameters* par = raw->streams[0]->codecpar;
        const AVCodec* decoder = avcodec_find_decoder(par->codec_id);
        if (!decoder) return nullptr;
        f->codec.reset(avcodec_alloc_context3(decoder));
        if (!f->codec) throw std::bad_alloc();
        check(avcodec_parameters_to_context(f->codec.get(), par), "Opening an animation");
        f->codec->thread_count = 1;  // so that no picture waits for the next one
        check(avcodec_open2(f->codec.get(), decoder, nullptr), "Opening an animation");
        return f;
    }

    /** The next picture as the file has it, or null after the last one. */
    FramePtr next() {
        for (FramePtr f = newFrame();;) {
            const int got = avcodec_receive_frame(codec.get(), f.get());
            if (got >= 0) return f;
            if (got != AVERROR(EAGAIN) || ended) return nullptr;
            ended = av_read_frame(format.get(), packet.get()) < 0;
            // One that is damaged leaves the picture before it.
            avcodec_send_packet(codec.get(), ended ? nullptr : packet.get());
            av_packet_unref(packet.get());
        }
    }
};

Animated::Animated(std::string path) : path_(std::move(path)) {
    if (file_ = File::open(path_); file_) {
        AVFormatContext* f = file_->format.get();
        const PacketPtr p = newPacket();
        for (int64_t end = 0; av_read_frame(f, p.get()) >= 0; av_packet_unref(p.get()))
            // As browsers do it.
            ends_.push_back(end += [](int64_t us) { return us < 11000 ? 100000 : us; }(av_rescale_q(std::max<int64_t>(0, p->duration), f->streams[0]->time_base, AV_TIME_BASE_Q)));
        file_.reset();
    }
    if (ends_.size() > 1) return;
    now_ = readPicture(path_), number_ = 0;
    ends_ = {1};
}

Animated::~Animated() = default;

int Animated::numberAt(int64_t time, bool repeats) const {
    if (repeats) time %= length();
    return std::min(int(std::upper_bound(ends_.begin(), ends_.end(), time) - ends_.begin()), int(ends_.size()) - 1);
}

const AVFrame* Animated::get(int n) {
    if (n < number_ || (n > number_ && !file_)) {
        file_ = File::open(path_), number_ = -1;
        if (!file_) throw Error("An animation can no longer be read.");
    }
    FramePtr last;
    for (; number_ < n; number_++)
        if (FramePtr f = file_->next()) last = std::move(f);
    if (last) now_ = rgbaOf(last.get());
    if (!now_) throw Error("An animation could not be decoded.");
    return now_.get();
}
