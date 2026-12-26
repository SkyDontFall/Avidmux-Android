// SPDX-License-Identifier: GPL-3.0-or-later
#include "output.h"

#include <algorithm>
#include <cmath>
#include <cstdio>
#include <cstring>
#include <numeric>

extern "C" {
#include <libavutil/intreadwrite.h>
}

static std::string readable(int64_t bytes) {
    char text[32];
    if (bytes >= 1000000000) snprintf(text, sizeof text, "%.1f GB", bytes / 1e9);
    else snprintf(text, sizeof text, "%d MB", static_cast<int>((bytes + 999999) / 1000000));
    return text;
}

Output::Output(int fd, Container container, double moveShare, const Progress& progress)
    : io_(fd, true), container_(container), moveShare_(isMp4(container) ? moveShare : 0),
      progress_(progress) {
    // There can be an earlier try in it.
    io_.empty();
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

/** Where a file was recorded, as in "+12.9716+077.5946/", with at least this many characters. Empty if this is no such text. */
static std::string placeText(const std::string& text, size_t least) {
    size_t at = 0;
    const auto number = [&] {
        const size_t start = at;
        if (at < text.size() && (text[at] == '+' || text[at] == '-')) at++;
        const size_t digits = at;
        while (at < text.size() && isdigit(static_cast<unsigned char>(text[at]))) at++;
        const bool any = at > digits;
        if (at < text.size() && text[at] == '.')
            do at++;
            while (at < text.size() && isdigit(static_cast<unsigned char>(text[at])));
        return any ? text.substr(start, at - start) : std::string();
    };
    const std::string north = number();
    std::string east = number();
    const std::string up = number();
    if (north.empty() || east.empty() || (at < text.size() && text[at] != '/')) return "";
    const size_t length = north.size() + east.size() + up.size() + 1;
    if (length < least) {
        // Digits that change nothing.
        std::string more(least - length, '0');
        if (east.find('.') == std::string::npos) more.insert(0, ".");
        east += more;
    }
    return north + east + up + "/";
}

/** What FFmpeg's own way to store a place takes beside the name of the place, less what the usual way takes beside its text. */
constexpr size_t SHORTEST_PLACE = 35 - 12;

void Output::add(const Extras& extras, int64_t length) {
    AVFormatContext* ctx = mux();
    trackNames_ = extras.trackNames;
    for (auto& [key, value] : extras.tags) {
        std::string text = value;
        if (isMp4(container_) && container_ != Container::Mov && key == "location") {
            place_ = placeText(value, SHORTEST_PLACE);
            if (place_.empty()) continue;
            text = place_ + std::string(place_.size() - SHORTEST_PLACE, '-');
        }
        check(av_dict_set(&ctx->metadata, key.c_str(), text.c_str(), 0), "Output file");
    }
    auto chapters = extras.chapters;
    if (chapters.empty()) return;
    // MP4 has no way to say that the first one starts later. Readers would move it to the start.
    if (isMp4(container_) && chapters[0].start > 0) chapters.insert(chapters.begin(), Extras::Chapter{0, ""});
    ctx->chapters = static_cast<AVChapter**>(av_calloc(chapters.size(), sizeof(AVChapter*)));
    if (!ctx->chapters) throw std::bad_alloc();
    for (size_t i = 0; i < chapters.size(); i++) {
        auto* c = static_cast<AVChapter*>(av_mallocz(sizeof(AVChapter)));
        if (!c) throw std::bad_alloc();
        ctx->chapters[ctx->nb_chapters++] = c;
        c->id = int64_t(i) + 1;
        // Files count chapters in milliseconds. Rounded up, they do not start in the frame before.
        c->time_base = {1, 1000};
        c->start = av_rescale_rnd(chapters[i].start, 1000, NANO.den, AV_ROUND_UP);
        c->end = av_rescale_rnd(i + 1 < chapters.size() ? chapters[i + 1].start : length, 1000, NANO.den, AV_ROUND_UP);
        check(av_dict_set(&c->metadata, "title", chapters[i].name.c_str(), 0), "Output file");
    }
}

void Output::nameLike(AVStream* to, const AVStream* from) const {
    const auto copy = [&](const char* key, const char* as) {
        const auto* e = av_dict_get(from->metadata, key, nullptr, 0);
        if (e && *e->value) av_dict_set(&to->metadata, as, e->value, 0);
    };
    copy("language", "language");
    if (!trackNames_) return;
    // MP4 has a word of its own for it.
    copy("name", "title");
    copy("title", "title");
}

/** Where the content of an MP4 box with this name starts and ends, which is in another one. [number] counts those with the same name. */
std::pair<int64_t, int64_t> Output::box(std::pair<int64_t, int64_t> in, const char* name, int number) {
    for (uint8_t head[16]; in.first + 8 <= in.second;) {
        if (io_.readFrom(in.first, head, sizeof head) < 8) break;
        int64_t size = AV_RB32(head), inside = 8;
        if (size == 1) size = int64_t(AV_RB64(head + 8)), inside = 16;
        if (size < inside) break;
        if (!memcmp(head + 4, name, 4) && !number--) return {in.first + inside, in.first + size};
        in.first += size;
    }
    throw Error("The output file could not be finished.");
}

/**
 * FFmpeg writes the place where an MP4 video was recorded in a way that Android and most programs do not know. This turns
 * it into the way that cameras use, which takes as many bytes, as the text was made for that.
 */
void Output::writePlace() {
    const auto loci = box(box(box({0, io_.size()}, "moov"), "udta"), "loci");
    std::string text = "\xA9xyz";
    text += char(place_.size() >> 8);
    text += char(place_.size());
    text += "\x15\xC7" + place_;  // for texts without a language
    if (int64_t(text.size()) != loci.second - loci.first + 4) throw Error("The place could not be stored in the file.");
    check(io_.writeTo(loci.first - 4, reinterpret_cast<const uint8_t*>(text.data()), int(text.size())), "Finishing the output file");
}

/** FFmpeg turns the first subtitle track of an MP4 file on if none is meant to be. */
void Output::turnOffTexts() {
    for (unsigned i = 0; i < mux()->nb_streams; i++) {
        const AVStream* st = mux()->streams[i];
        if (st->codecpar->codec_type != AVMEDIA_TYPE_SUBTITLE || st->disposition & AV_DISPOSITION_DEFAULT) continue;
        const int64_t flags = box(box(box({0, io_.size()}, "moov"), "trak", int(i)), "tkhd").first + 3;
        uint8_t last = 0;
        if (io_.readFrom(flags, &last, 1) != 1) throw Error("The output file could not be finished.");
        last &= 0xFE;
        check(io_.writeTo(flags, &last, 1), "Finishing the output file");
    }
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
    if (!place_.empty()) writePlace();
    if (isMp4(container_)) turnOffTexts();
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
