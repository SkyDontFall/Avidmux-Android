// SPDX-License-Identifier: GPL-3.0-or-later
#include "decoder.h"

#include <cstdlib>

static const AVCodec* softwareDecoder(AVCodecID id) {
    // FFmpeg's own AV1 decoder needs hardware support, so dav1d does the decoding.
    if (id == AV_CODEC_ID_AV1) return avcodec_find_decoder_by_name("libdav1d");
    return avcodec_find_decoder(id);
}

FrameDecoder::FrameDecoder(const Source& source, int64_t cacheBytes) : FrameDecoder(source, cacheBytes, false) {}

std::unique_ptr<FrameDecoder> FrameDecoder::rough(const Source& source) {
    return std::unique_ptr<FrameDecoder>(new FrameDecoder(source, 0, true));
}

FrameDecoder::FrameDecoder(const Source& source, int64_t cacheBytes, bool rough)
    : source_(source), reader_(source, false), cacheBytes_(cacheBytes), rough_(rough) {
    const AVCodecParameters* par = source.videoParams();
    const AVCodec* codec = softwareDecoder(par->codec_id);
    if (!codec || (codec->capabilities & AV_CODEC_CAP_HARDWARE))
        throw Error(std::string("There is no software decoder for ") + avcodec_get_name(par->codec_id));
    codec_.reset(avcodec_alloc_context3(codec));
    if (!codec_) throw std::bad_alloc();
    check(avcodec_parameters_to_context(codec_.get(), par), "Decoder setup");
    codec_->thread_count = rough ? 1 : 0;
    if (rough) codec_->skip_loop_filter = AVDISCARD_ALL;
    // Packets carry frame numbers instead of times, so decoded frames identify themselves.
    codec_->pkt_timebase = {1, 1000};
    check(avcodec_open2(codec_.get(), codec, nullptr), "Opening the decoder");
}

void FrameDecoder::start(int packetIndex) {
    reader_.seek(packetIndex);
    avcodec_flush_buffers(codec_.get());
    nextPacket_ = packetIndex;
    lastFrame_ = -1;
    firstFrame_ = source_.packets()[packetIndex].frame;
    draining_ = false;
}

void FrameDecoder::sendNext() {
    PacketPtr pkt = newPacket();
    int index;
    do {
        if (!reader_.next(pkt.get(), index)) {
            draining_ = true;
            avcodec_send_packet(codec_.get(), nullptr);
            return;
        }
        // The reader may land before the requested packet.
        if (index < nextPacket_) av_packet_unref(pkt.get());
    } while (index < nextPacket_);
    nextPacket_ = index + 1;
    const PacketEntry& e = source_.packets()[index];
    // After a jump into an open GOP, the frames shown before its first frame cannot be decoded.
    // (Those that later frames may count on being present are still sent.)
    if (e.frame >= 0 && e.frame < firstFrame_ && !(e.flags & PacketEntry::Reference)) return;
    pkt->pts = e.frame >= 0 ? e.frame : AV_NOPTS_VALUE;
    pkt->dts = AV_NOPTS_VALUE;
    pkt->duration = 0;
    if (pkt->size == 0) return;
    int err = avcodec_send_packet(codec_.get(), pkt.get());
    if (err < 0) {
        if (err == AVERROR(ENOMEM)) check(err, "Decoding");
        errors_++;
    }
}

void FrameDecoder::keep(FramePtr frame, int n, int target) {
    auto bytes = [](const AVFrame* f) {
        return av_image_get_buffer_size(static_cast<AVPixelFormat>(f->format), f->width, f->height, 1);
    };
    if (cache_.contains(n)) return;
    cached_ += bytes(frame.get());
    cache_[n] = std::move(frame);
    while (cached_ > cacheBytes_ && cache_.size() > 2) {
        auto low = cache_.begin(), high = std::prev(cache_.end());
        auto far = std::abs(low->first - target) >= std::abs(high->first - target) ? low : high;
        if (far->first == target || far->first == n) break;
        cached_ -= bytes(far->second.get());
        cache_.erase(far);
    }
}

const AVFrame* FrameDecoder::get(int n) {
    if (n < 0 || n >= source_.frameCount()) throw Error("There is no such frame.");
    if (auto it = cache_.find(n); it != cache_.end()) return it->second.get();

    const int from = source_.decodeStart(n);
    const int wanted = source_.frames()[n];
    if (nextPacket_ < 0 || draining_ || n <= lastFrame_ || from >= nextPacket_) start(from);

    // A decoder never holds back more frames than this. The second field of a frame has a packet of its own.
    const auto& packets = source_.packets();
    const bool fields = wanted + 1 < int(packets.size()) && packets[wanted + 1].flags & PacketEntry::SecondField;
    const int limit = rough_ ? wanted + fields : wanted + 64 + std::max(codec_->thread_count, 0);
    for (;;) {
        FramePtr frame = newFrame();
        int err = avcodec_receive_frame(codec_.get(), frame.get());
        if (err == AVERROR(EAGAIN)) {
            if (nextPacket_ > limit) {
                if (!rough_ || draining_) break;
                draining_ = true;
                avcodec_send_packet(codec_.get(), nullptr);
            } else {
                sendNext();
            }
            continue;
        }
        if (err == AVERROR_EOF) break;
        if (err < 0) {
            if (err == AVERROR(ENOMEM)) check(err, "Decoding");
            errors_++;
            continue;
        }
        if (frame->pts == AV_NOPTS_VALUE) continue;
        const int got = static_cast<int>(frame->pts);
        lastFrame_ = std::max(lastFrame_, got);
        keep(std::move(frame), got, n);
        if (got == n) return cache_[n].get();
    }
    throw Error("Frame " + std::to_string(n) + " could not be decoded. The file may be damaged there.");
}
