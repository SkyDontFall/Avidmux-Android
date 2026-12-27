// SPDX-License-Identifier: GPL-3.0-or-later
#include "decoder.h"

#include <atomic>
#include <cstdlib>
#include <set>

#include "render.h"

static std::atomic<int> failAt{-1}, changeAt{-1};

void breakPhoneDecoder(int fail, int change) { failAt = fail, changeAt = change; }

/** FFmpeg's name for the phone's decoder. FFmpeg takes the first one of the phone that has a chip for the codec and its profile. */
static const AVCodec* phoneDecoder(AVCodecID id) {
#ifdef __ANDROID__
    switch (id) {
        case AV_CODEC_ID_H264: return avcodec_find_decoder_by_name("h264_mediacodec");
        case AV_CODEC_ID_HEVC: return avcodec_find_decoder_by_name("hevc_mediacodec");
        case AV_CODEC_ID_VP9: return avcodec_find_decoder_by_name("vp9_mediacodec");
        case AV_CODEC_ID_AV1: return avcodec_find_decoder_by_name("av1_mediacodec");
        case AV_CODEC_ID_MPEG2VIDEO: return avcodec_find_decoder_by_name("mpeg2_mediacodec");
        case AV_CODEC_ID_MPEG4: return avcodec_find_decoder_by_name("mpeg4_mediacodec");
        default: return nullptr;
    }
#else  // FFmpeg's stands in for it in desktop tests.
    return softwareDecoder(id);
#endif
}

static int bits(const AVFrame* f) { return av_pix_fmt_desc_get(static_cast<AVPixelFormat>(f->format))->comp[0].depth; }

/** Copies samples that may be interleaved with others and may be in the upper bits. */
template <typename T, int STEP>
static void copySamples(const AVFrame* f, const AVComponentDescriptor& from, AVFrame* out, int plane, int width, int height) {
    for (int y = 0; y < height; y++) {
        const T* in = reinterpret_cast<const T*>(f->data[from.plane] + from.offset + int64_t(y) * f->linesize[from.plane]);
        T* to = reinterpret_cast<T*>(out->data[plane] + int64_t(y) * out->linesize[plane]);
        for (int x = 0; x < width; x++) to[x] = T(in[x * STEP] >> from.shift);
    }
}

/** Whether inPlanes() can bring one layout into the other without changing a sample. */
static bool sameButForPlanes(AVPixelFormat from, AVPixelFormat planes) {
    const AVPixFmtDescriptor *one = av_pix_fmt_desc_get(from), *to = av_pix_fmt_desc_get(planes);
    for (auto* d : {one, to}) if (d->nb_components != 3 || d->log2_chroma_w != 1 || d->log2_chroma_h != 1 || d->flags & (AV_PIX_FMT_FLAG_BE | AV_PIX_FMT_FLAG_RGB)) return false;
    const int size = to->comp[0].depth > 8 ? 2 : 1;
    for (int p = 0; p < 3; p++) if (one->comp[p].step != size && one->comp[p].step != 2 * size) return false;
    return av_pix_fmt_count_planes(planes) == 3 && !to->comp[0].shift && one->comp[0].depth == to->comp[0].depth;
}

FramePtr inPlanes(const AVFrame* f, AVPixelFormat planes) {
    const AVPixFmtDescriptor* from = av_pix_fmt_desc_get(static_cast<AVPixelFormat>(f->format));
    FramePtr out = newFrame();
    check(av_frame_copy_props(out.get(), f), "Video frame");
    out->format = planes, out->width = f->width, out->height = f->height;
    check(av_frame_get_buffer(out.get(), 0), "Video frame");
    const bool wide = av_pix_fmt_desc_get(planes)->comp[0].depth > 8;
    for (int p = 0; p < 3; p++) {
        const auto& c = from->comp[p];
        const int w = p ? (f->width + 1) / 2 : f->width, h = p ? (f->height + 1) / 2 : f->height;
        if (c.step == (wide ? 2 : 1)) wide ? copySamples<uint16_t, 1>(f, c, out.get(), p, w, h) : copySamples<uint8_t, 1>(f, c, out.get(), p, w, h);
        else wide ? copySamples<uint16_t, 2>(f, c, out.get(), p, w, h) : copySamples<uint8_t, 2>(f, c, out.get(), p, w, h);
    }
    return out;
}

#ifndef __ANDROID__
/** Lays out a picture as phones do, as FFmpeg's decoder stands in for theirs: two colors share a plane, and 10 bits are the upper ones. */
template <typename T, int SHIFT>
static void likePhones(FramePtr& f, AVPixelFormat format) {
    FramePtr out = newFrame();
    check(av_frame_copy_props(out.get(), f.get()), "Video frame");
    out->format = format, out->width = f->width, out->height = f->height;
    check(av_frame_get_buffer(out.get(), 0), "Video frame");
    const auto row = [](const AVFrame* of, int p, int y) { return reinterpret_cast<T*>(of->data[p] + int64_t(y) * of->linesize[p]); };
    for (int y = 0; y < f->height; y++) for (int x = 0; x < f->width; x++) row(out.get(), 0, y)[x] = T(row(f.get(), 0, y)[x] << SHIFT);
    for (int y = 0; y < (f->height + 1) / 2; y++) for (int x = 0; x < (f->width + 1) / 2; x++)
        for (int p : {1, 2}) row(out.get(), 1, y)[2 * x + p - 1] = T(row(f.get(), p, y)[x] << SHIFT);
    f = std::move(out);
}
#endif

FrameDecoder::FrameDecoder(const Source& source, int64_t cacheBytes, bool phones)
    : FrameDecoder(source, cacheBytes, phones ? How::Phones : How::Exact) {}

std::unique_ptr<FrameDecoder> FrameDecoder::rough(const Source& source) {
    return std::unique_ptr<FrameDecoder>(new FrameDecoder(source, 0, How::Rough));
}

FrameDecoder::FrameDecoder(const Source& source, int64_t cacheBytes, How how)
    : source_(source), reader_(source, false), cacheBytes_(cacheBytes), how_(how) {
    const AVCodecParameters* par = source.videoParams();
    const AVCodec* codec = how == How::Phones ? phoneDecoder(par->codec_id) : softwareDecoder(par->codec_id);
    if (!codec) fail("cannot be used by this app.");
    codec_.reset(avcodec_alloc_context3(codec));
    if (!codec_) throw std::bad_alloc();
    check(avcodec_parameters_to_context(codec_.get(), par), "Decoder setup");
    codec_->thread_count = how == How::Rough ? 1 : 0;
    if (how == How::Rough) codec_->skip_loop_filter = AVDISCARD_ALL;
    // Packets carry frame numbers instead of times, so decoded frames identify themselves.
    codec_->pkt_timebase = {1, 1000};
    const int err = avcodec_open2(codec_.get(), codec, nullptr);
    if (err < 0 && how == How::Phones) fail("could not be started: " + avError(err));
    check(err, "Opening the decoder");
}

void FrameDecoder::fail(const std::string& what) const {
    throw PhoneDecoderError("The phone's " + displayName(source_.videoParams()->codec_id) + " decoder " + what);
}

/** Checks the picture that the phone's decoder gave for n against one of FFmpeg's, and gives it the colors that the file says. */
void FrameDecoder::adopt(FramePtr& frame, int n) {
    if (n == failAt) fail("stopped at frame " + std::to_string(n) + ".");
    if (!model_) {
        FrameDecoder software(source_, 1);
        model_.reset(av_frame_clone(software.get(n)));
        if (!model_) throw std::bad_alloc();
    }
#ifndef __ANDROID__
    if (frame->format == AV_PIX_FMT_YUV420P || frame->format == AV_PIX_FMT_YUVJ420P) likePhones<uint8_t, 0>(frame, AV_PIX_FMT_NV12);
    else if (frame->format == AV_PIX_FMT_YUV420P10) likePhones<uint16_t, 6>(frame, AV_PIX_FMT_P010);
#endif
    if (frame->width != model_->width || frame->height != model_->height)
        fail("makes pictures of " + std::to_string(frame->width) + "×" + std::to_string(frame->height) + " instead of " +
             std::to_string(model_->width) + "×" + std::to_string(model_->height) + ".");
    if (bits(frame.get()) != bits(model_.get()))
        fail("makes pictures with " + std::to_string(bits(frame.get())) + " bits instead of " + std::to_string(bits(model_.get())) + ".");
    if (frame->format != model_->format && !sameButForPlanes(static_cast<AVPixelFormat>(frame->format), planes()))
        fail("lays out its pictures in a way that this app does not know.");
    frame->color_range = model_->color_range;
    frame->colorspace = model_->colorspace;
    frame->color_primaries = model_->color_primaries;
    frame->color_trc = model_->color_trc;
    frame->chroma_location = model_->chroma_location;
    frame->sample_aspect_ratio = model_->sample_aspect_ratio;
    if (n == changeAt) {
        check(av_frame_make_writable(frame.get()), "Changing a picture");
        frame->data[0][0] ^= 0x40;
    }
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
    // The phone's decoder has no "no time": it would make it 0, the number of a frame that is shown.
    if (how_ == How::Phones) pkt->pts = e.frame + 1;
    else pkt->pts = e.frame >= 0 ? e.frame : AV_NOPTS_VALUE;
    pkt->dts = AV_NOPTS_VALUE;
    pkt->duration = 0;
    if (pkt->size == 0) return;
    int err = avcodec_send_packet(codec_.get(), pkt.get());
    if (err < 0) {
        if (err == AVERROR(ENOMEM)) check(err, "Decoding");
        if (how_ == How::Phones) fail("refused a part of the video: " + avError(err));
        errors_++;
    }
}

void FrameDecoder::keep(FramePtr frame, int n, int target) {
    if (source_.images()) frame = source_.images()->fit(std::move(frame));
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
    const int limit = how_ == How::Rough ? wanted + fields : wanted + 64 + std::max(codec_->thread_count, 0);
    for (;;) {
        FramePtr frame = newFrame();
        int err = avcodec_receive_frame(codec_.get(), frame.get());
        if (err == AVERROR(EAGAIN)) {
            if (nextPacket_ > limit) {
                if (how_ != How::Rough || draining_) break;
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
            if (how_ == How::Phones) fail("stopped before frame " + std::to_string(n) + ": " + avError(err));
            errors_++;
            continue;
        }
        if (frame->pts == AV_NOPTS_VALUE) continue;
        const int got = static_cast<int>(frame->pts) - (how_ == How::Phones);
        if (got < 0) continue;
        lastFrame_ = std::max(lastFrame_, got);
        if (how_ == How::Phones) adopt(frame, got);
        keep(std::move(frame), got, n);
        if (got == n) return cache_[n].get();
    }
    if (how_ == How::Phones) fail("left out frame " + std::to_string(n) + ".");
    if (source_.images())
        throw Error("Frame " + std::to_string(n) + " could not be decoded. The picture “" + source_.images()->name(n) + "” is damaged, has changed or is missing.");
    throw Error("Frame " + std::to_string(n) + " could not be decoded. The file may be damaged there.");
}

namespace {

/** Codecs since H.264 leave a decoder no choice. The older ones only limit how far its sums may be off. */
bool isExact(AVCodecID id) { return id != AV_CODEC_ID_MPEG2VIDEO && id != AV_CODEC_ID_MPEG4; }

/** Both have the same size and layout. */
template <typename T>
bool looksSame(const AVFrame* a, const AVFrame* b, bool exact) {
    for (int p = 0; p < 3; p++) {
        const int w = p ? (a->width + 1) / 2 : a->width, h = p ? (a->height + 1) / 2 : a->height;
        int64_t sum = 0;
        int worst = 0;
        for (int y = 0; y < h; y++) {
            const T* one = reinterpret_cast<const T*>(a->data[p] + int64_t(y) * a->linesize[p]);
            const T* other = reinterpret_cast<const T*>(b->data[p] + int64_t(y) * b->linesize[p]);
            for (int x = 0; x < w; x++) {
                const int d = std::abs(one[x] - other[x]);
                worst = std::max(worst, d), sum += d;
            }
        }
        if (exact ? worst > 0 : worst > 4 || double(sum) > 0.5 * w * h) return false;
    }
    return true;
}

}  // namespace

std::string phoneDecoderDifference(const std::vector<Segment>& segments, const Progress& progress) {
    constexpr int LENGTH = 24;
    std::vector<std::pair<const Source*, int>> starts;
    std::set<const Source*> seen;
    for (auto& segment : segments) {
        const Source& s = *segment.source;
        if (!seen.insert(&s).second) continue;
        const auto keyframe = [&](int frame) { return s.packets()[s.decodeStart(frame)].frame; };
        int first = INT_MAX, used = 0;
        for (auto& p : segments) if (p.source.get() == &s) first = std::min(first, p.first), used += p.last - p.first + 1;
        int middle = first, left = used / 2;
        for (auto& p : segments) if (p.source.get() == &s) {
            const int count = p.last - p.first + 1;
            if (left < count) { middle = p.first + left; break; }
            left -= count;
        }
        int before = keyframe(middle), after = middle;
        while (after < s.frameCount() && keyframe(after) != after && after - middle <= middle - before) after++;
        const bool later = after < s.frameCount() && keyframe(after) == after && after - middle < middle - before;
        starts.emplace_back(&s, std::max(0, keyframe(first)));
        if (const int second = std::max(0, later ? after : before); second != starts.back().second) starts.emplace_back(&s, second);
    }
    double done = 0;
    for (auto [source, start] : starts) {
        FrameDecoder phones(*source, 1, true), software(*source, 1);
        for (int n = start; n < std::min(start + LENGTH, source->frameCount()); n++) {
            report(progress, std::min(1.0, done++ / double(LENGTH * starts.size())));
            const AVFrame *given = phones.get(n), *other = software.get(n);
            const FramePtr planes = given->format != other->format ? inPlanes(given, static_cast<AVPixelFormat>(other->format)) : nullptr;
            const AVFrame* one = planes ? planes.get() : given;
            const bool exact = isExact(source->videoParams()->codec_id);
            if (bits(one) > 8 ? !looksSame<uint16_t>(one, other, exact) : !looksSame<uint8_t>(one, other, exact))
                return "The phone's " + displayName(source->videoParams()->codec_id) + " decoder shows frame " + std::to_string(n) + " differently than it should be.";
        }
    }
    return "";
}
