// SPDX-License-Identifier: GPL-3.0-or-later
#include "output.h"

#include <algorithm>
#include <cmath>
#include <cstdio>
#include <cstring>
#include <numeric>

static std::string readable(int64_t bytes) {
    char text[32];
    if (bytes >= 1000000000) snprintf(text, sizeof text, "%.1f GB", bytes / 1e9);
    else snprintf(text, sizeof text, "%d MB", static_cast<int>((bytes + 999999) / 1000000));
    return text;
}

Output::Output(int fd, Container container, double moveShare, const Progress& progress)
    : io_(fd, true), container_(container), moveShare_(isMp4(container) ? moveShare : 0),
      progress_(progress) {
    AVFormatContext* ctx = nullptr;
    check(avformat_alloc_output_context2(&ctx, nullptr, muxerName(container), nullptr), "Output file");
    ctx_.reset(ctx);
    ctx->pb = io_.context();
    ctx->flags |= AVFMT_FLAG_CUSTOM_IO;
    ctx->opaque = this;
    ctx->io_open = openAgain;
    ctx->io_close2 = closeAgain;
    if (isMp4(container))
        check(av_opt_set(ctx->priv_data, "movflags", "+faststart", 0), "Output file");
}

int Output::openAgain(AVFormatContext* s, AVIOContext** pb, const char*, int flags, AVDictionary**) {
    auto* self = static_cast<Output*>(s->opaque);
    if (flags & AVIO_FLAG_WRITE || self->reader_) return AVERROR(ENOSYS);
    try {
        self->reader_ = std::make_unique<FdIo>(self->io_.fd(), false);
        self->reader_->onRead([self](int64_t position) { return self->watch(position); });
    } catch (...) {
        self->stopped_ = std::current_exception();
        return AVERROR(EIO);
    }
    *pb = self->reader_->context();
    return 0;
}

int Output::closeAgain(AVFormatContext* s, AVIOContext*) {
    static_cast<Output*>(s->opaque)->reader_.reset();
    return 0;
}

int Output::watch(int64_t position) {
    if (!stopped_) try {
            const double done = double(position) / double(std::max<int64_t>(1, io_.size()));
            ::report(progress_, 1 - moveShare_ + moveShare_ * std::min(done, 0.99));
        } catch (...) {
            stopped_ = std::current_exception();
        }
    return stopped_ ? AVERROR_EXIT : 0;
}

void Output::requireSpace(int64_t bytes) const {
    const int64_t free = io_.freeSpace();
    if (free >= 0 && free < bytes)
        throw Error("There is not enough free space. This needs about " + readable(bytes) + ", but only " +
                    readable(free) + " are free.");
}

void Output::filter(AVStream* stream, const char* name) {
    const AVBitStreamFilter* filter = av_bsf_get_by_name(name);
    if (!filter) throw Error(std::string("This build has no ") + name + " filter.");
    AVBSFContext* bsf = nullptr;
    check(av_bsf_alloc(filter, &bsf), "Output file");
    BsfPtr& p = filters_[stream->index];
    p.reset(bsf);
    check(avcodec_parameters_copy(bsf->par_in, stream->codecpar), "Output file");
    bsf->time_base_in = stream->time_base;
    check(av_bsf_init(bsf), "Output file");
    check(avcodec_parameters_copy(stream->codecpar, bsf->par_out), "Output file");
}

void Output::start() { check(avformat_write_header(mux(), nullptr), "Starting the output file"); }

void Output::write(AVPacket* pkt) {
    packets_++;
    if (auto f = filters_.find(pkt->stream_index); f != filters_.end()) {
        check(av_bsf_send_packet(f->second.get(), pkt), "Writing the output file");
        check(av_bsf_receive_packet(f->second.get(), pkt), "Writing the output file");
    }
    check(av_interleaved_write_frame(mux(), pkt), "Writing the output file");
}

void Output::report(double done) const { ::report(progress_, std::clamp(done, 0., 1.) * (1 - moveShare_)); }

void Output::finish() {
    // The index takes at most 32 bytes per packet; the media data itself is already on the disk.
    if (isMp4(container_)) requireSpace(1000000 + 32 * packets_);
    const int result = av_write_trailer(mux());
    if (stopped_) std::rethrow_exception(stopped_);
    check(result, "Finishing the output file");
    avio_flush(mux()->pb);
    check(mux()->pb->error, "Writing the output file");
    ::report(progress_, 1);
}

AVRational pixelAspect(const Source& s) {
    const AVRational a = av_guess_sample_aspect_ratio(s.format().ctx.get(), const_cast<AVStream*>(s.video()), nullptr);
    return a.num > 0 && a.den > 0 ? a : AVRational{1, 1};
}

void applyLook(AVStream* stream, const Look& look) {
    AVCodecParameters* par = stream->codecpar;
    auto* sd = av_packet_side_data_get(par->coded_side_data, par->nb_coded_side_data, AV_PKT_DATA_DISPLAYMATRIX);
    // Rows of a, b, u; c, d, v; x, y, w, which take a point (p, q) to (a p + c q + x, b p + d q + y).
    constexpr int32_t ONE = 1 << 16;
    int32_t now[9] = {ONE, 0, 0, 0, ONE, 0, 0, 0, 1 << 30};
    if (sd && sd->size >= sizeof now) memcpy(now, sd->data, sizeof now);
    if (look.shape.num) {
        const bool side = (std::abs(now[1]) > std::abs(now[0])) != (look.turn % 180 != 0);
        const AVRational stored = side ? av_inv_q(look.shape) : look.shape;
        AVRational pixel;
        av_reduce(&pixel.num, &pixel.den, int64_t(stored.num) * par->height, int64_t(stored.den) * par->width, 65535);
        stream->sample_aspect_ratio = par->sample_aspect_ratio = pixel;
    }
    if (!look.turn) return;
    for (int row : {0, 3}) {
        const int32_t a = now[row], b = now[row + 1];
        if (look.turn == 90) now[row] = -b, now[row + 1] = a;
        else if (look.turn == 180) now[row] = -a, now[row + 1] = -b;
        else now[row] = b, now[row + 1] = -a;
    }
    // Moves the turned picture back to where it starts at 0, as cameras write it.
    const AVRational pixel = par->sample_aspect_ratio;
    const double w = par->width * (pixel.num > 0 ? av_q2d(pixel) : 1), h = par->height;
    for (int i : {0, 1}) now[6 + i] = int32_t(std::lround(-(std::min(0., now[i] * w) + std::min(0., now[3 + i] * h))));
    auto* to = av_packet_side_data_new(&par->coded_side_data, &par->nb_coded_side_data, AV_PKT_DATA_DISPLAYMATRIX, sizeof now, 0);
    if (!to) throw std::bad_alloc();
    memcpy(to->data, now, sizeof now);
}

void copyMetadata(AVFormatContext* out, const AVFormatContext* in) {
    for (const char* key : {"title", "creation_time", "location", "comment", "artist"})
        if (auto* e = av_dict_get(in->metadata, key, nullptr, 0))
            av_dict_set(&out->metadata, key, e->value, 0);
}

AVRational commonTimeBase(const std::vector<AVRational>& bases) {
    if (std::all_of(bases.begin(), bases.end(), [&](AVRational b) { return !av_cmp_q(b, bases[0]); }))
        return bases[0];
    int64_t den = 1;
    for (AVRational b : bases) {
        den = std::lcm(den, int64_t(b.den));
        if (b.num != 1 || den > 1000000) return {1, 90000};
    }
    return {1, static_cast<int>(den)};
}
