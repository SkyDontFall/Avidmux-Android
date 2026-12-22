// SPDX-License-Identifier: GPL-3.0-or-later
#include "output.h"

#include <algorithm>
#include <cstdio>
#include <numeric>

static std::string readable(int64_t bytes) {
    char text[32];
    if (bytes >= 1000000000) snprintf(text, sizeof text, "%.1f GB", bytes / 1e9);
    else snprintf(text, sizeof text, "%d MB", static_cast<int>((bytes + 999999) / 1000000));
    return text;
}

Output::Output(int fd, Container container, double moveShare, const Progress& progress)
    : io_(fd, true), container_(container), moveShare_(container == Container::Mp4 ? moveShare : 0),
      progress_(progress) {
    AVFormatContext* ctx = nullptr;
    check(avformat_alloc_output_context2(&ctx, nullptr, muxerName(container), nullptr), "Output file");
    ctx_.reset(ctx);
    ctx->pb = io_.context();
    ctx->flags |= AVFMT_FLAG_CUSTOM_IO;
    ctx->opaque = this;
    ctx->io_open = openAgain;
    ctx->io_close2 = closeAgain;
    if (container == Container::Mp4)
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

void Output::start() { check(avformat_write_header(mux(), nullptr), "Starting the output file"); }

void Output::write(AVPacket* pkt) {
    packets_++;
    check(av_interleaved_write_frame(mux(), pkt), "Writing the output file");
}

void Output::report(double done) const { ::report(progress_, std::clamp(done, 0., 1.) * (1 - moveShare_)); }

void Output::finish() {
    // The index takes at most 32 bytes per packet; the media data itself is already on the disk.
    if (container_ == Container::Mp4) requireSpace(1000000 + 32 * packets_);
    const int result = av_write_trailer(mux());
    if (stopped_) std::rethrow_exception(stopped_);
    check(result, "Finishing the output file");
    avio_flush(mux()->pb);
    check(mux()->pb->error, "Writing the output file");
    ::report(progress_, 1);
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
