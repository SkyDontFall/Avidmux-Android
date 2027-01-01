// SPDX-License-Identifier: GPL-3.0-or-later
#include "soundwrite.h"

#include <algorithm>
#include <cmath>
#include <cstring>

extern "C" {
#include <libavutil/intreadwrite.h>
}

#include "flac.h"
#include "join.h"

namespace {

/** Cuts are off by up to half a packet, and may be off by less than 50 ms. */
constexpr int64_t LONGEST_PACKET = 99000000;

/** Most packets of these say only what has changed since the last complete one, up to 0.1 s before. */
bool startsOnlyAtKeys(AVCodecID codec) {
    return codec == AV_CODEC_ID_TRUEHD || codec == AV_CODEC_ID_MLP;
}

/** Copied sound may be missing for this long without anybody noticing. */
constexpr int64_t SHORT_GAP = 50000000;

/** The size of the ADTS header an AAC packet starts with, or 0. */
int adtsHeader(const AVPacket* pkt) {
    const uint8_t* d = pkt->data;
    if (pkt->size <= 9 || d[0] != 0xFF || (d[1] & 0xF6) != 0xF0) return 0;
    return d[1] & 1 ? 7 : 9;
}

void copyExtradata(AVCodecParameters* to, const AVCodecParameters* from) {
    to->extradata = static_cast<uint8_t*>(av_mallocz(from->extradata_size + AV_INPUT_BUFFER_PADDING_SIZE));
    if (!to->extradata) throw std::bad_alloc();
    memcpy(to->extradata, from->extradata, from->extradata_size);
    to->extradata_size = from->extradata_size;
}

/** The first stream that a track gets its sound from, or null. */
const AVStream* firstStream(const std::vector<Piece>& pieces) {
    for (auto& p : pieces)
        if (p.media) return p.media->soundStream(p.track);
    return nullptr;
}

AVStream* addStream(Output& out, const SoundTrack& track, const AVStream* from) {
    AVStream* to = avformat_new_stream(out.mux(), nullptr);
    if (!to) throw std::bad_alloc();
    if (from) to->disposition = from->disposition;
    if (track.isDefault) to->disposition |= AV_DISPOSITION_DEFAULT;
    else to->disposition &= ~AV_DISPOSITION_DEFAULT;
    if (from && !track.file) out.nameLike(to, from);
    if (!track.ownLanguage) av_dict_set(&to->metadata, "language", track.language.c_str(), 0);
    return to;
}

/**
 * Copies compressed sound. It can only be cut between packets, so at each cut it changes up to half a packet
 * early or late. The packets of the next piece follow without a gap or overlap, and each piece is lined up
 * with its own picture anew, so errors never add up, not even in players that ignore small gaps.
 */
class CopiedSound : public SoundWriter {
public:
    CopiedSound(Output& out, const SoundTrack& track, const Layout& layout) : out_(out), pieces_(piecesOf(track, layout)) {
        const AVStream* from = firstStream(pieces_);
        if (!from) throw Error("There is no sound to copy.");
        to_ = addStream(out, track, from);
        check(avcodec_parameters_copy(to_->codecpar, from->codecpar), "Audio track");
        const AVOutputFormat* format = out.mux()->oformat;
        if (!format->codec_tag || av_codec_get_id(format->codec_tag, from->codecpar->codec_tag) != from->codecpar->codec_id)
            to_->codecpar->codec_tag = 0;
        // MXF and some AVI files give a number of channels only. MP4 wants their places too, which are certain for one or two.
        AVChannelLayout& places = to_->codecpar->ch_layout;
        if (places.order == AV_CHANNEL_ORDER_UNSPEC && places.nb_channels <= 2) av_channel_layout_default(&places, places.nb_channels);
        to_->time_base = from->time_base;
        // What players leave out at the start of the source is not in an MKV file, whose sound begins with the first whole packet of the cut.
        if (out.container() == Container::Mkv) to_->codecpar->initial_padding = 0;
        if (out.container() == Container::Flac) {
            flac_ = std::make_unique<FlacCopy>(from->codecpar);
            flac_->describe(to_->codecpar);
        }
        const AVCodecID codec = from->codecpar->codec_id;
        if (out.container() == Container::Mp3) startWithin(529);  // what the header cannot express, a decoder's own delay
        if (out.container() == Container::Ogg && codec == AV_CODEC_ID_OPUS) startWithin(3840);  // 80 ms, as RFC 7845 advises
        // TS files describe AAC in a header on every packet, others once for the track. When both kinds
        // come together, the track gets the description and the headers go.
        if (from->codecpar->codec_id != AV_CODEC_ID_AAC) return;
        const AVCodecParameters* described = nullptr;
        bool bare = false;
        for (auto& p : pieces_) {
            const AVCodecParameters* par = p.media ? p.media->soundStream(p.track)->codecpar : nullptr;
            if (par && par->extradata_size) described = par;
            else bare = true;
        }
        if (!bare || !described) return;
        stripAdts_ = true;
        if (!to_->codecpar->extradata_size) copyExtradata(to_->codecpar, described);
    }

    void writeUntil(int64_t time) override {
        while (at_ < pieces_.size() && reached_ < time) {
            if (!open_) begin();
            const Piece& p = pieces_[at_];
            if (!done_ && p.media && packets_->next(pkt_.get())) {
                packet(p);
                av_packet_unref(pkt_.get());
            } else {
                at_++;
                open_ = false;
            }
        }
    }

    void finish() override {
        writeUntil(INT64_MAX);
        if (!flac_ || !flac_->samples()) return;
        // The header can only be completed now.
        flac_->describe(to_->codecpar);
        const AVCodecParameters* par = to_->codecpar;
        uint8_t* info = av_packet_new_side_data(pkt_.get(), AV_PKT_DATA_NEW_EXTRADATA, par->extradata_size);
        if (!info) throw std::bad_alloc();
        memcpy(info, par->extradata, par->extradata_size);
        pkt_->stream_index = to_->index;
        pkt_->pts = pkt_->dts = lastDts_ + 1;
        out_.write(pkt_.get());
    }

private:
    /**
     * For files without times whose header says how many samples to leave out at the start: begins with an earlier packet
     * and leaves out what comes too early, at least this much if there is that much.
     */
    void startWithin(int samples) {
        const Piece& p = pieces_[0];
        if (!p.media) return;
        AVCodecParameters* par = to_->codecpar;
        const AVStream* from = p.media->soundStream(p.track);
        auto packets = SoundPackets::of(p.media, p.track);
        packets->seek(p.from, p.from + p.length);
        const int rate = std::max(1, par->sample_rate);
        const int64_t wanted = p.out - av_rescale(samples, NANO.den, rate);
        int64_t best = INT64_MAX;
        for (; packets->next(pkt_.get()); av_packet_unref(pkt_.get())) {
            const int64_t time = packetTime(from, pkt_.get());
            if (time == AV_NOPTS_VALUE) continue;
            const int64_t at = p.out + time - p.from;
            // Rounded times may come a little late.
            if (at <= wanted + 50000 || best == INT64_MAX) best = at;
            if (at > wanted) break;
        }
        av_packet_unref(pkt_.get());
        if (best == INT64_MAX) return;
        firstAt_ = best;
        par->initial_padding = best < 0 ? static_cast<int>(av_rescale_rnd(-best, rate, NANO.den, AV_ROUND_NEAR_INF)) : 0;
        if (par->codec_id == AV_CODEC_ID_OPUS && par->extradata_size >= 19) {
            // OpusHead counts at 48 kHz whatever the rate.
            const auto skip = best < 0 ? av_rescale(-best, 48000, NANO.den) : 0;
            par->extradata[10] = static_cast<uint8_t>(skip);
            par->extradata[11] = static_cast<uint8_t>(skip >> 8);
        }
    }

    void begin() {
        const Piece& p = pieces_[at_];
        open_ = true;
        started_ = done_ = false;
        reached_ = INT64_MIN;
        if (!p.media) return;
        stream_ = p.media->soundStream(p.track);
        if (media_ != p.media.get() || track_ != p.track) packets_ = SoundPackets::of(p.media, p.track);
        media_ = p.media.get();
        track_ = p.track;
        packets_->seek(p.from, p.from + p.length);
    }

    void packet(const Piece& p) {
        AVPacket* pkt = pkt_.get();
        const int64_t time = packetTime(stream_, pkt);
        if (time == AV_NOPTS_VALUE) return;
        const int64_t length = packetLength(stream_, pkt);
        const int64_t at = p.out + time - p.from;
        reached_ = std::max(reached_, at);
        const bool isFirst = at_ == 0, isLast = at_ + 1 == pieces_.size();
        if (!started_) {
            if (startsOnlyAtKeys(stream_->codecpar->codec_id) && !(pkt->flags & AV_PKT_FLAG_KEY)) return;
            if (isFirst) {
                // MP4 can start a track part-way into a packet, so the one that spans the cut stays.
                // MKV cannot; there sound starts with the first whole packet. Files without times start with the
                // nearest one, unless their header can say more.
                const Container c = out_.container();
                if (firstAt_ != INT64_MAX ? at < firstAt_ : isMp4(c) ? at + length <= 0 : hasTimes(c) ? at < 0 : at < -length / 2) return;
                move_ = 0;
            } else {
                if (length > LONGEST_PACKET)
                    throw Error("The sound is stored in pieces that are too long to cut close enough to the picture. "
                                "Convert it instead.");
                // Follow on from the sound before. If that ended a little early, begin a little before the cut:
                // players that ignore small gaps would otherwise get further behind at each one.
                const bool joins = end_ >= p.out - std::max(length / 2, LONGEST_PACKET / 2 - length / 2);
                const int64_t base = joins ? end_ : p.out;
                if (at < base - length / 2) return;
                move_ = joins && at <= base + length / 2 ? base - at : 0;
            }
            started_ = true;
        }
        const int64_t place = at + move_;
        if (isLast ? at >= p.out + p.length : place + length / 2 >= p.out + p.length) {
            done_ = true;
            return;
        }
        end_ = place + length;
        // Padding marks belong to the ends of the original file, not to the middle of this one.
        if (pieces_.size() > 1) av_packet_side_data_remove(pkt->side_data, &pkt->side_data_elems, AV_PKT_DATA_SKIP_SAMPLES);
        if (out_.container() == Container::Mp3) {
            // The MP3 muxer takes both numbers of its header from here.
            av_packet_side_data_remove(pkt->side_data, &pkt->side_data_elems, AV_PKT_DATA_SKIP_SAMPLES);
            const int rate = std::max(1, to_->codecpar->sample_rate);
            const int64_t skip = lastDts_ == INT64_MIN ? to_->codecpar->initial_padding : 0;
            const int64_t discard = std::max<int64_t>(0, av_rescale(end_ - (p.out + p.length), rate, NANO.den));
            if (skip || (isLast && discard)) {
                uint8_t* d = av_packet_new_side_data(pkt, AV_PKT_DATA_SKIP_SAMPLES, 10);
                if (!d) throw std::bad_alloc();
                memset(d, 0, 10);
                AV_WL32(d, static_cast<uint32_t>(skip));
                AV_WL32(d + 4, static_cast<uint32_t>(isLast ? discard : 0));
            }
        }
        if (const int header = stripAdts_ ? adtsHeader(pkt) : 0) pkt->data += header, pkt->size -= header;
        if (flac_) flac_->renumber(pkt);
        pkt->pts = av_rescale_q(place, NANO, to_->time_base);
        // MKV counts in milliseconds, and TrueHD has packets shorter than that.
        if (lastDts_ != INT64_MIN) pkt->pts = std::max(pkt->pts, lastDts_ + (out_.mux()->oformat->flags & AVFMT_TS_NONSTRICT ? 0 : 1));
        pkt->dts = lastDts_ = pkt->pts;
        pkt->duration = pkt->duration > 0 ? av_rescale_q(pkt->duration, stream_->time_base, to_->time_base) : av_rescale_q(length, NANO, to_->time_base);
        pkt->stream_index = to_->index;
        pkt->pos = -1;
        out_.write(pkt);
    }

    Output& out_;
    std::vector<Piece> pieces_;
    size_t at_ = 0;
    bool open_ = false, started_ = false, done_ = false, stripAdts_ = false;
    AVStream* to_;
    std::unique_ptr<FlacCopy> flac_;
    const AVStream* stream_ = nullptr;
    const Media* media_ = nullptr;
    int track_ = -1;
    std::unique_ptr<SoundPackets> packets_;
    int64_t firstAt_ = INT64_MAX;  // of the first packet, where that was chosen in advance
    int64_t reached_ = INT64_MIN;
    int64_t end_ = 0;   // of the last packet written
    int64_t move_ = 0;  // how far this piece's packets are moved to join up
    int64_t lastDts_ = INT64_MIN;
    PacketPtr pkt_ = newPacket();
};

const AVCodec* encoderFor(const SoundTrack& t) {
    const char* name = nullptr;
    switch (t.codec) {
        case SoundCodec::Copy: break;
        case SoundCodec::Aac: name = "aac"; break;
        case SoundCodec::Ac3: name = "ac3"; break;
        case SoundCodec::Flac: name = "flac"; break;
        case SoundCodec::Pcm: name = t.bits > 16 ? "pcm_s24le" : "pcm_s16le"; break;
        case SoundCodec::Opus: name = "libopus"; break;
        case SoundCodec::Mp3: name = "libmp3lame"; break;
    }
    const AVCodec* codec = name ? avcodec_find_encoder_by_name(name) : nullptr;
    if (!codec) throw Error(std::string("This build has no ") + (name ? name : "such") + " encoder.");
    return codec;
}

/** Channel positions for this many channels, if possible those of the source. */
void chooseLayout(AVChannelLayout* to, const AVCodec* codec, int channels, const AVStream* from) {
    const AVChannelLayout* all = nullptr;
    int count = 0;
    avcodec_get_supported_config(nullptr, codec, AV_CODEC_CONFIG_CHANNEL_LAYOUT, 0, reinterpret_cast<const void**>(&all), &count);
    AVChannelLayout usual{};
    av_channel_layout_default(&usual, channels);
    auto takes = [&](const AVChannelLayout& l) {
        return l.nb_channels == channels &&
               (!all || std::any_of(all, all + count, [&](const AVChannelLayout& a) { return !av_channel_layout_compare(&a, &l); }));
    };
    const AVChannelLayout* best = &usual;
    if (!takes(usual) && from && takes(from->codecpar->ch_layout)) best = &from->codecpar->ch_layout;
    else if (!takes(usual))
        for (int i = 0; i < count; i++)
            if (all[i].nb_channels == channels) best = &all[i];
    check(av_channel_layout_copy(to, best), "Audio");
}

/** Decodes, processes and encodes. */
class ConvertedSound : public SoundWriter {
public:
    ConvertedSound(Output& out, const SoundTrack& track, const Layout& layout) : out_(out), length_(layout.length) {
        const AVCodec* codec = encoderFor(track);
        const AVStream* from = firstStream(piecesOf(track, layout));
        encoder_.reset(avcodec_alloc_context3(codec));
        AVCodecContext* c = encoder_.get();
        chooseLayout(&c->ch_layout, codec, track.channels, from);
        c->sample_rate = track.rate;
        c->time_base = {1, c->sample_rate};
        switch (track.codec) {
            case SoundCodec::Flac:
                c->sample_fmt = track.bits > 16 ? AV_SAMPLE_FMT_S32 : AV_SAMPLE_FMT_S16;
                c->bits_per_raw_sample = track.bits > 16 ? 24 : 16;
                break;
            case SoundCodec::Pcm: c->sample_fmt = track.bits > 16 ? AV_SAMPLE_FMT_S32 : AV_SAMPLE_FMT_S16; break;
            case SoundCodec::Opus: c->sample_fmt = AV_SAMPLE_FMT_FLT; break;
            default: c->sample_fmt = AV_SAMPLE_FMT_FLTP;
        }
        if (track.bitrate > 0) c->bit_rate = track.bitrate;
        if (out.mux()->oformat->flags & AVFMT_GLOBALHEADER) c->flags |= AV_CODEC_FLAG_GLOBAL_HEADER;
        if (const int err = avcodec_open2(c, codec, nullptr); err < 0)
            throw Error("The " + displayName(codec->id) + " encoder does not accept " + std::to_string(track.channels) + " channels at " +
                        std::to_string(track.rate) + " Hz (" + avError(err) + ").");
        size_ = c->frame_size > 0 ? c->frame_size : 2048;
        to_ = addStream(out, track, from);
        check(avcodec_parameters_from_context(to_->codecpar, c), "Audio track");
        to_->time_base = c->time_base;
        sound_ = std::make_unique<SoundStream>(track, layout, &c->ch_layout);
        for (int i = 0; i < c->ch_layout.nb_channels; i++) block_.emplace_back(size_);
        for (auto& b : block_) planes_.push_back(b.data());
        // An AC3 file cannot say that its encoder puts 256 samples in front. So as many are left out here, and the sound
        // fades in during these 5 ms instead of coming late from start to end.
        if (out.container() == Container::Ac3 && c->initial_padding > 0 && c->initial_padding <= size_) {
            samples_ = c->initial_padding;
            sound_->read(planes_.data(), 0, c->initial_padding);
        }
    }

    void writeUntil(int64_t time) override {
        const int64_t goal = av_rescale(std::min(time, length_), encoder_->sample_rate, NANO.den);
        while (samples_ < goal) {
            const int n = static_cast<int>(std::min<int64_t>(size_ - filled_, goal - samples_));
            sound_->read(planes_.data(), filled_, n);
            filled_ += n;
            samples_ += n;
            if (filled_ == size_) encode();
        }
    }

    void finish() override {
        writeUntil(length_);
        if (filled_) encode();
        send(nullptr);
    }

    SoundReport report() const override { return sound_->report(); }

private:
    template <class T>
    void pack(AVFrame* f, float scale, int shift) {
        const int channels = int(planes_.size());
        T* to = reinterpret_cast<T*>(f->data[0]);
        for (int i = 0; i < filled_; i++)
            for (int c = 0; c < channels; c++)
                *to++ = static_cast<T>(static_cast<T>(std::clamp<long long>(std::llrint(double(planes_[c][i]) * scale),
                                                                            -(long long)(scale), (long long)(scale) - 1))
                                       * (T(1) << shift));
    }

    void encode() {
        FramePtr f = newFrame();
        f->format = encoder_->sample_fmt;
        f->nb_samples = filled_;
        f->sample_rate = encoder_->sample_rate;
        check(av_channel_layout_copy(&f->ch_layout, &encoder_->ch_layout), "Audio");
        check(av_frame_get_buffer(f.get(), 0), "Audio");
        switch (encoder_->sample_fmt) {
            case AV_SAMPLE_FMT_S16: pack<int16_t>(f.get(), 32768.f, 0); break;
            case AV_SAMPLE_FMT_S32: pack<int32_t>(f.get(), 8388608.f, 8); break;
            case AV_SAMPLE_FMT_FLT: {
                float* to = reinterpret_cast<float*>(f->data[0]);
                for (int i = 0; i < filled_; i++)
                    for (const float* p : planes_) *to++ = p[i];
                break;
            }
            default:
                for (size_t c = 0; c < planes_.size(); c++) memcpy(f->extended_data[c], planes_[c], filled_ * sizeof(float));
        }
        f->pts = samples_ - filled_;
        filled_ = 0;
        send(f.get());
    }

    void send(const AVFrame* frame) {
        const char* what = "The audio encoder stopped";
        for (int err = AVERROR(EAGAIN); err == AVERROR(EAGAIN);) {
            err = avcodec_send_frame(encoder_.get(), frame);
            if (err != AVERROR(EAGAIN)) check(err, what);
            for (;;) {
                const int got = avcodec_receive_packet(encoder_.get(), pkt_.get());
                if (got == AVERROR(EAGAIN) || got == AVERROR_EOF) break;
                check(got, what);
                av_packet_rescale_ts(pkt_.get(), encoder_->time_base, to_->time_base);
                pkt_->stream_index = to_->index;
                out_.write(pkt_.get());
            }
        }
    }

    Output& out_;
    CodecPtr encoder_;
    AVStream* to_;
    std::unique_ptr<SoundStream> sound_;
    std::vector<std::vector<float>> block_;
    std::vector<float*> planes_;
    int size_, filled_ = 0;
    int64_t samples_ = 0, length_;
    PacketPtr pkt_ = newPacket();
};

std::string seconds(int64_t ns) {
    char text[32];
    snprintf(text, sizeof text, "%.1f s", double(ns) / 1e9);
    return text;
}

/** Where copied sound would leave a hole that players may skip, so that everything after it comes early. */
std::string gapProblem(const SoundTrack& track, const std::vector<Piece>& pieces, Container container) {
    // Without any change, sound that is missing in the source is missing in the copy, as ever.
    if (!track.file && !track.shift && hasTimes(container)) return "";
    // Only what a shift itself takes away counts against it.
    const int64_t shift = track.file || !hasTimes(container) ? 0 : track.shift;
    for (size_t i = 0; i < pieces.size(); i++) {
        const Piece& p = pieces[i];
        const Extent e = p.media->extent(p.track);
        auto missing = [&](int64_t time) { return std::clamp<int64_t>(time, 0, p.length); };
        const int64_t before = e.start - p.from, after = p.from + p.length - e.end;
        const int64_t newBefore = missing(before) - (shift ? missing(before - shift) : 0);
        const int64_t newAfter = missing(after) - (shift ? missing(after + shift) : 0);
        if (newBefore > SHORT_GAP && (i > 0 || !hasTimes(container)))
            return std::string("There would be ") + seconds(newBefore) + " without sound " + (i > 0 ? "at a cut" : "at the start") +
                   ". Copied sound cannot be silent there, and some players would skip the gap and lose sync.";
        if (newAfter > SHORT_GAP)
            return "The sound ends " + seconds(newAfter) + " before the picture" + (i + 1 < pieces.size() ? " at a cut" : "") +
                   ". Copied sound cannot be filled up with silence.";
    }
    return "";
}

}  // namespace

static bool isOneOf(AVCodecID codec, std::initializer_list<AVCodecID> all) {
    return std::find(all.begin(), all.end(), codec) != all.end();
}

bool canHold(Container container, AVCodecID codec) {
    switch (container) {
        case Container::Mp3: return codec == AV_CODEC_ID_MP3;
        case Container::Ac3: return codec == AV_CODEC_ID_AC3;
        case Container::Eac3: return codec == AV_CODEC_ID_EAC3;
        case Container::Flac: return codec == AV_CODEC_ID_FLAC;
        case Container::Ogg: return codec == AV_CODEC_ID_OPUS || codec == AV_CODEC_ID_VORBIS;
        case Container::M4a: return codec == AV_CODEC_ID_AAC;
        // For these FFmpeg only names its favorites, or would write what no player reads.
        case Container::Ts:
            return isOneOf(codec, {AV_CODEC_ID_H264, AV_CODEC_ID_HEVC, AV_CODEC_ID_MPEG1VIDEO, AV_CODEC_ID_MPEG2VIDEO, AV_CODEC_ID_MPEG4,
                                   AV_CODEC_ID_AAC, AV_CODEC_ID_AC3, AV_CODEC_ID_EAC3, AV_CODEC_ID_DTS, AV_CODEC_ID_MP2, AV_CODEC_ID_MP3,
                                   AV_CODEC_ID_OPUS});
        case Container::Mpg:
            return isOneOf(codec, {AV_CODEC_ID_MPEG1VIDEO, AV_CODEC_ID_MPEG2VIDEO, AV_CODEC_ID_AC3, AV_CODEC_ID_DTS, AV_CODEC_ID_MP2, AV_CODEC_ID_MP3});
        case Container::Flv:
            return isOneOf(codec, {AV_CODEC_ID_H264, AV_CODEC_ID_HEVC, AV_CODEC_ID_VP9, AV_CODEC_ID_AV1, AV_CODEC_ID_FLV1, AV_CODEC_ID_VP6F,
                                   AV_CODEC_ID_VP6A, AV_CODEC_ID_AAC, AV_CODEC_ID_MP3, AV_CODEC_ID_OPUS, AV_CODEC_ID_FLAC});
        case Container::Mov:
            if (isOneOf(codec, {AV_CODEC_ID_VP8, AV_CODEC_ID_VP9, AV_CODEC_ID_AV1, AV_CODEC_ID_OPUS, AV_CODEC_ID_FLAC, AV_CODEC_ID_MP2})) return false;
            break;
        case Container::RawH264: return codec == AV_CODEC_ID_H264;
        case Container::RawHevc: return codec == AV_CODEC_ID_HEVC;
        default: break;
    }
    // FFmpeg calls this experimental, and hardly any player reads it.
    if (isMp4(container) && codec == AV_CODEC_ID_TRUEHD) return false;
    const AVOutputFormat* format = av_guess_format(muxerName(container), nullptr, nullptr);
    return format && avformat_query_codec(format, codec, FF_COMPLIANCE_NORMAL) == 1;
}

Container soundFileFor(AVCodecID codec) {
    for (Container c : {Container::M4a, Container::Mp3, Container::Ac3, Container::Eac3, Container::Flac, Container::Ogg})
        if (canHold(c, codec)) return c;
    const char* name = avcodec_get_name(codec);
    return !strncmp(name, "pcm_", 4) && canHold(Container::Wav, codec) ? Container::Wav : Container::Mka;
}

std::string copyProblem(const SoundTrack& track, const Layout& layout, Container container, bool exact) {
    const auto pieces = piecesOf(track, layout);
    const AVStream* first = firstStream(pieces);
    if (!first) return "There is no sound to copy.";
    if (!track.parts.empty()) return "It is mixed from several tracks.";
    for (size_t i = 1; i < pieces.size(); i++)
        if (pieces[i].out < pieces[i - 1].out + pieces[i - 1].length) return "A transition mixes the sound of two parts.";
    if (pieces[0].out < 0) return "It begins in a transition.";
    const Source* own = nullptr;
    for (auto& p : pieces) {
        if (!p.media) return "Some parts have no sound and need silence.";
        if (!p.motion.isUsual()) return "A part has another speed or direction, so its sound has to be made again.";
        const AVStream* st = p.media->soundStream(p.track);
        if (!canHold(container, st->codecpar->codec_id))
            return std::string(label(container)) + " files cannot hold " + displayName(st->codecpar->codec_id) + " sound.";
        if (const int rate = st->codecpar->sample_rate; container == Container::Flv && st->codecpar->codec_id == AV_CODEC_ID_MP3 &&
                                                        rate != 44100 && rate != 22050 && rate != 11025)
            return "FLV files cannot hold MP3 sound with " + std::to_string(rate) + " Hz.";
        const auto* source = dynamic_cast<const Source*>(p.media.get());
        if (exact && own && source != own) return "The parts come from different videos, so their sound has to be converted to match.";
        own = source;
        if (auto difference = soundDifference(first->codecpar, st->codecpar); !difference.empty())
            return "The parts have different sound: " + difference + ".";
        if (pieces.size() > 1 && startsOnlyAtKeys(st->codecpar->codec_id))
            return displayName(st->codecpar->codec_id) + " sound can only start at certain places, so it could not be joined without a gap.";
    }
    if (pieces.size() > 1 || exact || track.file || track.shift) {
        std::vector<std::pair<const Media*, int>> seen;
        for (auto& p : pieces) {
            if (std::find(seen.begin(), seen.end(), std::pair(p.media.get(), p.track)) != seen.end()) continue;
            seen.emplace_back(p.media.get(), p.track);
            auto packets = SoundPackets::of(p.media, p.track);
            PacketPtr pkt = newPacket();
            for (int n = 0; n < 200 && packets->next(pkt.get()); n++, av_packet_unref(pkt.get()))
                if (packetLength(p.media->soundStream(p.track), pkt.get()) > LONGEST_PACKET)
                    return "This sound is stored in long pieces, so it could not be cut close enough to the picture.";
        }
    }
    return gapProblem(track, pieces, container);
}

SoundTracks::SoundTracks(Output& out, const std::vector<SoundTrack>& tracks, const Layout& layout) {
    for (auto& t : tracks) {
        if (t.codec == SoundCodec::Copy) writers_.push_back(std::make_unique<CopiedSound>(out, t, layout));
        else writers_.push_back(std::make_unique<ConvertedSound>(out, t, layout));
    }
}

void SoundTracks::writeUntil(int64_t time) {
    for (auto& w : writers_) w->writeUntil(time);
}

void SoundTracks::finish() {
    for (auto& w : writers_) w->finish();
}

SoundReport SoundTracks::report() const {
    SoundReport all;
    for (auto& w : writers_) {
        const SoundReport one = w->report();
        all.clipped += one.clipped, all.lowest = std::min(all.lowest, one.lowest);
    }
    return all;
}

SoundReport saveSound(const SoundTrack& track, const Layout& layout, Container container, int outFd, const Progress& progress) {
    Output out(outFd, container, 0.1, progress);
    SoundTracks sound(out, {track}, layout);
    out.start();
    constexpr int64_t STEP = NANO.den / 2;
    for (int64_t t = STEP; t < layout.length; t += STEP) {
        sound.writeUntil(t);
        out.report(double(t) / double(layout.length));
    }
    sound.finish();
    out.finish();
    return sound.report();
}

std::vector<int64_t> audioPacketHashes(const std::shared_ptr<const Media>& media, int track) {
    auto packets = SoundPackets::of(media, track);
    const bool aac = media->soundStream(track)->codecpar->codec_id == AV_CODEC_ID_AAC;
    std::vector<int64_t> hashes;
    PacketPtr pkt = newPacket();
    for (; packets->next(pkt.get()); av_packet_unref(pkt.get())) {
        const int header = aac ? adtsHeader(pkt.get()) : 0;
        hashes.push_back(static_cast<int64_t>(fnv1a(pkt->data + header, pkt->size - header)));
    }
    return hashes;
}

int64_t copiedBytes(const SoundTrack& track, const Layout& layout) {
    int64_t bytes = 0;
    const PacketPtr pkt = newPacket();
    for (auto& p : piecesOf(track, layout)) {
        if (!p.media) continue;
        const AVStream* stream = p.media->soundStream(p.track);
        const auto packets = SoundPackets::of(p.media, p.track);
        packets->seek(p.from, p.from + p.length);
        for (; packets->next(pkt.get()); av_packet_unref(pkt.get())) {
            const int64_t time = packetTime(stream, pkt.get());
            if (time == AV_NOPTS_VALUE) continue;
            if (time >= p.from + p.length) break;
            if (time + packetLength(stream, pkt.get()) > p.from) bytes += pkt->size;
        }
        av_packet_unref(pkt.get());
    }
    return bytes;
}
