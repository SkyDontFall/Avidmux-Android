// SPDX-License-Identifier: GPL-3.0-or-later
#include "sound.h"

#include <algorithm>
#include <cstring>

#include "output.h"

extern "C" {
#include <libavutil/avstring.h>
#include <libavutil/opt.h>
}

int64_t packetLength(const AVStream* st, const AVPacket* pkt) {
    // Containers round durations and shorten the one of a padded last packet, so the codec's own length counts
    // unless the file states a longer one (HE-AAC).
    const AVCodecParameters* par = st->codecpar;
    const int64_t stated = av_rescale_q(std::max<int64_t>(0, pkt->duration), st->time_base, NANO);
    const int samples = av_get_audio_frame_duration2(const_cast<AVCodecParameters*>(par), pkt->size);
    if (samples <= 0 || par->sample_rate <= 0) return stated;
    const int64_t own = av_rescale(samples, NANO.den, par->sample_rate);
    return stated > own + 2000000 ? stated : own;
}

int64_t packetTime(const AVStream* st, const AVPacket* pkt) {
    const int64_t t = pkt->pts != AV_NOPTS_VALUE ? pkt->pts : pkt->dts;
    return t == AV_NOPTS_VALUE ? t : av_rescale_q(t, st->time_base, NANO);
}

namespace {

constexpr int64_t SECOND = NANO.den;

class VideoSound : public SoundPackets {
public:
    VideoSound(std::shared_ptr<const Source> source, int track)
        : source_(std::move(source)), stream_(source_->soundStream(track)->index), reader_(*source_, true, stream_) {}

    void seek(int64_t from, int64_t until) override {
        const AVRational tb = source_->video()->time_base;
        const int64_t at = av_rescale_q(from, NANO, tb);
        const auto& frames = source_->frames();
        auto after = std::upper_bound(frames.begin(), frames.end(), at,
                                      [&](int64_t t, int packet) { return t < source_->packets()[packet].pts; });
        const int frame = after == frames.begin() ? *after : *std::prev(after);
        reader_.seek(readFrom(*source_, frame));
        reader_.skipVideo();
        // Sound for this time should have turned up well before; else the track has ended.
        const int64_t more = source_->soundAfter() * SECOND;
        last_ = until < INT64_MAX - more ? until + more : until;
    }

    bool next(AVPacket* pkt) override {
        for (int index; reader_.next(pkt, index); av_packet_unref(pkt)) {
            if (index >= 0) {
                if (av_rescale_q(source_->packets()[index].dts, source_->video()->time_base, NANO) > last_) break;
            } else if (pkt->stream_index == stream_) {
                return true;
            }
        }
        av_packet_unref(pkt);
        return false;
    }

private:
    std::shared_ptr<const Source> source_;
    int stream_;
    PacketReader reader_;
    int64_t last_ = INT64_MAX;
};

class FileSound : public SoundPackets {
public:
    FileSound(std::shared_ptr<const SoundFile> file, int track)
        : file_(std::move(file)), track_(track), stream_(file_->soundStream(track)->index) {
        reopen();
    }

    void seek(int64_t from, int64_t) override {
        const auto& points = file_->points(track_);
        // Far enough before for a demuxer that lands a little late.
        auto after = std::upper_bound(points.begin(), points.end(), from - SECOND,
                                      [](int64_t t, const SoundFile::Point& p) { return t < p.time; });
        if (file_->seeking() == SoundFile::Seeking::None || after == points.begin()) return reopen();
        const auto& point = *std::prev(after);
        AVFormatContext* ctx = format_.ctx.get();
        const bool byPosition = file_->seeking() == SoundFile::Seeking::Position;
        const int err = byPosition ? av_seek_frame(ctx, -1, point.position, AVSEEK_FLAG_BYTE)
                                   : av_seek_frame(ctx, stream_, av_rescale_q(point.time, NANO, ctx->streams[stream_]->time_base),
                                                   AVSEEK_FLAG_BACKWARD);
        pending_ = newPacket();
        // A place that cannot be right means the file's index is wrong or missing.
        if (err < 0 || !read(pending_.get()) || packetTime(ctx->streams[stream_], pending_.get()) == AV_NOPTS_VALUE ||
            packetTime(ctx->streams[stream_], pending_.get()) > from - SECOND / 2)
            reopen();
    }

    bool next(AVPacket* pkt) override {
        if (!pending_) return read(pkt);
        av_packet_move_ref(pkt, pending_.get());
        pending_.reset();
        return true;
    }

private:
    void reopen() {
        pending_.reset();
        format_ = file_->open();
        for (unsigned i = 0; i < format_.ctx->nb_streams; i++)
            if (int(i) != stream_) format_.ctx->streams[i]->discard = AVDISCARD_ALL;
    }

    bool read(AVPacket* pkt) {
        for (; format_.read(pkt) >= 0; av_packet_unref(pkt))
            if (pkt->stream_index == stream_) return true;
        return false;
    }

    std::shared_ptr<const SoundFile> file_;
    int track_, stream_;
    Format format_;
    PacketPtr pending_;
};

}  // namespace

std::unique_ptr<SoundPackets> SoundPackets::of(const std::shared_ptr<const Media>& media, int track) {
    if (!media->soundStream(track)) throw Error("The file has no such audio track.");
    if (auto video = std::dynamic_pointer_cast<const Source>(media)) return std::make_unique<VideoSound>(video, track);
    return std::make_unique<FileSound>(std::dynamic_pointer_cast<const SoundFile>(media), track);
}

SoundFile::SoundFile(int fd, const Progress& progress) : Media(fd) {
    format_ = open();
    const std::string name = format_.ctx->iformat->name;
    // The time stamps of the first kind are only counted by FFmpeg, and it would guess places from the bitrate.
    seeking_ = name == "mp3" || name == "aac" || name == "ac3" || name == "eac3" ? Seeking::None
               : name == "mpegts"                                               ? Seeking::Position
                                                                                : Seeking::Time;
    tracks_.resize(soundTracks());
    std::unordered_map<int, int> trackOf;
    for (size_t t = 0; t < tracks_.size(); t++) trackOf[soundStream(static_cast<int>(t))->index] = static_cast<int>(t);

    Format f = open();
    for (unsigned i = 0; i < f.ctx->nb_streams; i++)
        if (!trackOf.count(static_cast<int>(i))) f.ctx->streams[i]->discard = AVDISCARD_ALL;
    const double size = double(std::max<int64_t>(1, f.io->size()));
    PacketPtr pkt = newPacket();
    for (int n = 0; f.read(pkt.get()) >= 0; av_packet_unref(pkt.get())) {
        if (n++ % 256 == 0) report(progress, std::min(1.0, avio_tell(f.ctx->pb) / size));
        const auto found = trackOf.find(pkt->stream_index);
        if (found == trackOf.end()) continue;
        const AVStream* st = f.ctx->streams[pkt->stream_index];
        const int64_t time = packetTime(st, pkt.get());
        if (time == AV_NOPTS_VALUE) continue;
        Track& t = tracks_[found->second];
        if (t.points.empty() || time >= t.points.back().time + SECOND) t.points.push_back({time, pkt->pos});
        int64_t length = pkt->duration > 0 ? av_rescale_q(pkt->duration, st->time_base, NANO) : packetLength(st, pkt.get());
        size_t bytes = 0;
        // Holds the samples to skip at the start and at the end.
        if (const uint8_t* skip = av_packet_get_side_data(pkt.get(), AV_PKT_DATA_SKIP_SAMPLES, &bytes); skip && bytes >= 10) {
            const int64_t atEnd = skip[4] | skip[5] << 8 | skip[6] << 16 | int64_t(skip[7]) << 24;
            if (atEnd) length = packetLength(st, pkt.get()) - av_rescale(atEnd, SECOND, std::max(1, st->codecpar->sample_rate));
        }
        t.extent.end = std::max(t.extent.end, time + length);
    }
    for (size_t t = 0; t < tracks_.size(); t++) {
        if (tracks_[t].points.empty()) throw Error("An audio track of this file is empty.");
        tracks_[t].extent.start = firstSample(static_cast<int>(t));
        tracks_[t].extent.end = std::max(tracks_[t].extent.end, tracks_[t].extent.start);
    }
    report(progress, 1);
}

Format SoundFile::open() const {
    Format f;
    f.io = openFile();
    AVFormatContext* ctx = avformat_alloc_context();
    if (!ctx) throw std::bad_alloc();
    ctx->pb = f.io->context();
    ctx->flags |= AVFMT_FLAG_CUSTOM_IO;
    int err = avformat_open_input(&ctx, nullptr, nullptr, nullptr);  // frees ctx on failure
    if (err >= 0) f.ctx.reset(ctx);
    f.io->requireReadable();
    if (err == AVERROR_INVALIDDATA) throw Error("This is not an audio file this app can read, or it is damaged.");
    check(err, "Opening the file");
    // PCM can be cut anywhere, but FFmpeg reads up to 0.1 s of a WAV file at a time, and copies consist of whole packets.
    if (const AVCodecParameters* par = ctx->nb_streams ? ctx->streams[0]->codecpar : nullptr;
        par && av_match_name("wav", ctx->iformat->name) && av_get_exact_bits_per_sample(par->codec_id) > 0 && par->block_align > 0)
        av_opt_set_int(ctx->priv_data, "max_size", std::max<int64_t>(1024, int64_t(par->sample_rate) / 50 * par->block_align), 0);
    err = avformat_find_stream_info(ctx, nullptr);
    f.io->requireReadable();
    check(err, "Reading the file");
    int found = 0;
    for (unsigned i = 0; i < ctx->nb_streams; i++) {
        const AVCodecParameters* par = ctx->streams[i]->codecpar;
        if (par->codec_type != AVMEDIA_TYPE_AUDIO) continue;
        if (par->codec_id == AV_CODEC_ID_NONE || par->sample_rate <= 0 || par->ch_layout.nb_channels <= 0)
            throw Error("This file has sound in a format this app does not know.");
        found++;
    }
    if (!found) throw Error("This file has no sound.");
    return f;
}

/** When the first real sample is due. Decoders leave out the delay that the file states. */
int64_t SoundFile::firstSample(int track) const {
    const int64_t start = tracks_[track].points[0].time;
    const AVStream* st = soundStream(track);
    const AVCodec* codec = avcodec_find_decoder(st->codecpar->codec_id);
    if (!codec) return start;
    CodecPtr c(avcodec_alloc_context3(codec));
    check(avcodec_parameters_to_context(c.get(), st->codecpar), "Audio decoder");
    c->pkt_timebase = st->time_base;
    if (avcodec_open2(c.get(), codec, nullptr) < 0) return start;
    Format f = open();
    PacketPtr pkt = newPacket();
    FramePtr frame = newFrame();
    for (int tries = 0; tries < 50 && f.read(pkt.get()) >= 0; av_packet_unref(pkt.get())) {
        if (pkt->stream_index != st->index) continue;
        tries++;
        avcodec_send_packet(c.get(), pkt.get());
        if (avcodec_receive_frame(c.get(), frame.get()) >= 0)
            return frame->best_effort_timestamp == AV_NOPTS_VALUE ? start : av_rescale_q(frame->best_effort_timestamp, st->time_base, NANO);
    }
    return start;
}

Extent Source::extent(int track) const {
    std::lock_guard lock(extentsLock_);
    if (auto known = extents_.find(track); known != extents_.end()) return known->second;
    const AVStream* st = soundStream(track);
    Extent e{INT64_MAX, INT64_MIN};
    PacketReader reader(*this, true, st->index);
    PacketPtr pkt = newPacket();
    auto look = [&](int packets) {
        const int wanted = packets;
        for (int index; packets > 0 && reader.next(pkt.get(), index); av_packet_unref(pkt.get())) {
            const int64_t time = index < 0 && pkt->stream_index == st->index ? packetTime(st, pkt.get()) : AV_NOPTS_VALUE;
            if (time == AV_NOPTS_VALUE) continue;
            e.start = std::min(e.start, time);
            e.end = std::max(e.end, time + packetLength(st, pkt.get()));
            packets--;
        }
        av_packet_unref(pkt.get());
        return packets < wanted;
    };
    // The sound may end long before the picture, so this looks further and further before the end.
    bool found = !look(1);
    for (int seconds = 3; !found; seconds *= 2) {
        const int from = readFrom(*this, frames_.back(), seconds);
        reader.seek(from);
        reader.skipVideo();
        found = look(INT_MAX) || from == 0;
    }
    if (e.start > e.end) e = {0, 0};
    return extents_[track] = e;
}

std::vector<int64_t> beginsOf(const std::vector<Segment>& segments, AVRational base) {
    if (segments.empty()) return {0};
    std::vector<int64_t> begins;
    int64_t at = -av_rescale_q(segments.front().skip, NANO, base);
    for (size_t i = 0; i < segments.size(); i++) {
        const int64_t shared = av_rescale_q(segments[i].transition.length, NANO, base), rounding = av_rescale_q(2000000, NANO, base);
        // Only two at once are ever seen and heard.
        if (shared && (!i || shared < 0 || shared > segments[i].length(base) + rounding || (i > 1 && begins[i - 2] + segments[i - 2].length(base) > at - shared + rounding)))
            throw Error("A transition does not fit between its neighbors.");
        begins.push_back(at -= shared);
        at += segments[i].length(base);
    }
    begins.push_back(at - av_rescale_q(segments.back().drop, NANO, base));
    if ((segments.front().skip || segments.back().drop) && begins.back() <= 0) throw Error("The range is not valid.");
    return begins;
}

Layout Layout::of(const std::vector<Segment>& segments, AVRational base, int64_t start) {
    Layout l;
    l.start = start;
    for (auto& s : segments) {
        s.motion.check();
        if ((s.motion.hold && s.count() != 1) || s.motion.still >= s.source->frameCount()) throw Error("This frame cannot be frozen.");
    }
    const auto begins = beginsOf(segments, base);
    for (size_t i = 0; i < segments.size(); i++) {
        const int64_t out = av_rescale_q(begins[i], base, NANO);
        l.parts.push_back({segments[i], out, av_rescale_q(begins[i] + segments[i].length(base), base, NANO) - out});
    }
    l.length = av_rescale_q(begins.back(), base, NANO);
    return l;
}

std::vector<Piece> piecesOf(const SoundTrack& track, const Layout& layout) {
    if (track.file) {
        // The file starts at the time of the shift in the edited video, and plays at its tempo from there on.
        Piece p{0, layout.length, track.file, track.track, track.file->extent(track.track).start + av_rescale(layout.start - track.shift, track.tempo, 100)};
        if (track.tempo != 100) p.motion.speed = track.tempo, p.motion.keepsPitch = true, p.motion.check();
        return {p};
    }
    std::vector<Piece> v;
    const auto add = [&](const Layout::Part& p) {
        const Source& s = *p.segment.source;
        const int have = s.soundTracks();
        Piece piece{p.out, p.length, nullptr, 0, 0, p.segment.motion, p.segment.startPlace()};
        if (have && !piece.motion.hold && !piece.motion.silent) {
            piece.media = p.segment.source;
            // A video with fewer tracks gives its last one.
            piece.track = std::min(track.track, have - 1);
            piece.from = av_rescale_q(piece.motion.reversed ? s.frameEnd(p.segment.last) : s.frame(p.segment.first).pts, s.video()->time_base, NANO) - track.shift;
        }
        v.push_back(std::move(piece));
    };
    if (track.layer) {
        const Layout alone = Layout::of({*track.layer}, NANO);
        const int64_t end = track.begins + alone.length;
        if (track.begins > 0) v.push_back({0, track.begins, nullptr, 0, 0});
        add({*track.layer, track.begins, alone.length});
        if (end < layout.length) v.push_back({end, layout.length - end, nullptr, 0, 0});
    } else {
        for (auto& p : layout.parts) add(p);
    }
    return v;
}
