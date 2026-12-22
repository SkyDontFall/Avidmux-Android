// SPDX-License-Identifier: GPL-3.0-or-later
#include "soundcopy.h"

#include <algorithm>
#include <cstring>

namespace {

constexpr AVRational NANO{1, 1000000000};
/** Cuts are off by up to half a packet, and may be off by less than 50 ms. */
constexpr int64_t LONGEST_PACKET = 99000000;

bool isAudio(const AVStream* st) { return st->codecpar->codec_type == AVMEDIA_TYPE_AUDIO; }

/**
 * How long a decoder plays this packet, in nanoseconds. Containers round durations and shorten the one of
 * a padded last packet, so the codec's own length counts unless the file states a longer one (HE-AAC).
 */
int64_t packetLength(const AVStream* st, const AVPacket* pkt) {
    const AVCodecParameters* par = st->codecpar;
    const int64_t stated = av_rescale_q(std::max<int64_t>(0, pkt->duration), st->time_base, NANO);
    const int samples = av_get_audio_frame_duration2(const_cast<AVCodecParameters*>(par), pkt->size);
    if (samples <= 0 || par->sample_rate <= 0) return stated;
    const int64_t own = av_rescale(samples, NANO.den, par->sample_rate);
    return stated > own + 2000000 ? stated : own;
}

/** The size of the ADTS header an AAC packet starts with, or 0. */
int adtsHeader(const AVPacket* pkt) {
    const uint8_t* d = pkt->data;
    if (pkt->size <= 9 || d[0] != 0xFF || (d[1] & 0xF6) != 0xF0) return 0;
    return d[1] & 1 ? 7 : 9;
}

const AVCodecParameters* audioTrack(const Source& s, int track) {
    const AVFormatContext* in = s.format().ctx.get();
    for (unsigned i = 0; i < in->nb_streams; i++)
        if (isAudio(in->streams[i]) && track-- == 0) return in->streams[i]->codecpar;
    return nullptr;
}

void copyExtradata(AVCodecParameters* to, const AVCodecParameters* from) {
    to->extradata = static_cast<uint8_t*>(av_mallocz(from->extradata_size + AV_INPUT_BUFFER_PADDING_SIZE));
    if (!to->extradata) throw std::bad_alloc();
    memcpy(to->extradata, from->extradata, from->extradata_size);
    to->extradata_size = from->extradata_size;
}

}  // namespace

std::string soundProblem(const Source& source, Container container) {
    const AVOutputFormat* format = av_guess_format(muxerName(container), nullptr, nullptr);
    const AVFormatContext* in = source.format().ctx.get();
    int tracks = 0;
    for (unsigned i = 0; i < in->nb_streams; i++) {
        if (!isAudio(in->streams[i])) continue;
        tracks++;
        const AVCodecID codec = in->streams[i]->codecpar->codec_id;
        if (!format || avformat_query_codec(format, codec, FF_COMPLIANCE_NORMAL) != 1)
            return std::string(container == Container::Mp4 ? "MP4" : "MKV") + " files cannot hold this video's " +
                   displayName(codec) + " sound.";
    }
    if (!tracks) return "This video has no sound.";
    PacketReader reader(source, true);
    PacketPtr pkt = newPacket();
    int index;
    for (int seen = 0; seen < 200 * tracks && reader.next(pkt.get(), index);) {
        const AVStream* st = in->streams[pkt->stream_index];
        if (index < 0 && isAudio(st)) {
            seen++;
            if (packetLength(st, pkt.get()) > LONGEST_PACKET)
                return "This video's sound is stored in long pieces, so it could not be cut close enough to the picture.";
        }
        av_packet_unref(pkt.get());
    }
    return "";
}

SoundCopy::SoundCopy(Output& out, const std::vector<std::shared_ptr<const Source>>& sources, size_t segmentCount)
    : out_(out), count_(segmentCount) {
    const AVFormatContext* in = sources[0]->format().ctx.get();
    for (unsigned i = 0; i < in->nb_streams; i++) {
        const AVStream* from = in->streams[i];
        if (!isAudio(from)) continue;
        AVStream* to = avformat_new_stream(out.mux(), nullptr);
        if (!to) throw std::bad_alloc();
        check(avcodec_parameters_copy(to->codecpar, from->codecpar), "Audio track");
        if (av_codec_get_id(out.mux()->oformat->codec_tag, from->codecpar->codec_tag) != from->codecpar->codec_id)
            to->codecpar->codec_tag = 0;
        to->time_base = from->time_base;
        to->disposition = from->disposition;
        av_dict_copy(&to->metadata, from->metadata, 0);
        av_dict_set(&to->metadata, "encoder", nullptr, 0);
        tracks_.push_back({.to = to});
        // TS files describe AAC in a header on every packet, others once for the track. When both kinds
        // come together, the track gets the description and the headers go.
        if (from->codecpar->codec_id != AV_CODEC_ID_AAC) continue;
        const AVCodecParameters* described = nullptr;
        bool bare = false;
        for (auto& s : sources) {
            const AVCodecParameters* par = audioTrack(*s, static_cast<int>(tracks_.size()) - 1);
            if (par && par->extradata_size) described = par;
            else bare = true;
        }
        if (!bare || !described) continue;
        tracks_.back().stripAdts = true;
        if (!to->codecpar->extradata_size) copyExtradata(to->codecpar, described);
    }
}

bool SoundCopy::allDone() const {
    return std::all_of(tracks_.begin(), tracks_.end(), [](const Track& t) { return t.done; });
}

void SoundCopy::begin(const Segment& s, int64_t offset) {
    index_++;
    if (tracks_.empty()) return;
    const AVRational tb = s.source->video()->time_base;
    const int64_t first = s.source->frame(s.first).pts;
    offset_ = offset;
    start_ = av_rescale_q(first, tb, NANO);
    length_ = av_rescale_q(s.source->frameEnd(s.last) - first, tb, NANO);
    reached_ = INT64_MIN;
    if (source_ != s.source) {
        source_ = s.source;
        reader_ = std::make_unique<PacketReader>(*source_, true);
        trackOf_.assign(source_->format().ctx->nb_streams, -1);
        int t = 0;
        for (size_t i = 0; i < trackOf_.size(); i++)
            if (isAudio(source_->format().ctx->streams[i])) trackOf_[i] = t++;
        if (t != static_cast<int>(tracks_.size())) throw Error("The videos do not have the same audio tracks.");
    }
    reader_->seek(readFrom(*source_, source_->frames()[s.first]));
    reader_->skipVideo();
    for (Track& t : tracks_) t.started = t.done = false;
}

void SoundCopy::writeUntil(int64_t time) {
    while (reached_ < time && !allDone()) {
        int index;
        if (!reader_->next(pkt_.get(), index)) {
            for (Track& t : tracks_) t.done = true;
            break;
        }
        const AVStream* from = source_->format().ctx->streams[pkt_->stream_index];
        const int track = trackOf_[pkt_->stream_index];
        if (index >= 0) {
            // Sound for this segment should have turned up by now; the track must have ended.
            const int64_t at = av_rescale_q(source_->packets()[index].dts, from->time_base, NANO) - start_;
            if (at > length_ + 5 * int64_t(NANO.den))
                for (Track& t : tracks_) t.done = true;
        } else if (track >= 0 && !tracks_[track].done) {
            packet(tracks_[track], from, pkt_.get());
        }
        av_packet_unref(pkt_.get());
    }
}

void SoundCopy::packet(Track& t, const AVStream* from, AVPacket* pkt) {
    if (pkt->pts == AV_NOPTS_VALUE) pkt->pts = pkt->dts;
    if (pkt->pts == AV_NOPTS_VALUE) return;
    const int64_t length = packetLength(from, pkt);
    const int64_t at = offset_ + av_rescale_q(pkt->pts, from->time_base, NANO) - start_;
    reached_ = std::max(reached_, at);
    const bool isFirst = index_ == 1, isLast = index_ == count_;
    if (!t.started) {
        if (isFirst) {
            // MP4 can start a track part-way into a packet, so the one that spans the cut stays.
            // MKV cannot; there sound starts with the first whole packet.
            if (out_.container() == Container::Mp4 ? at + length <= 0 : at < 0) return;
            t.shift = 0;
        } else {
            if (length > LONGEST_PACKET)
                throw Error("The sound is stored in pieces that are too long to cut close enough to the picture. "
                            "Export with re-encoding and AAC sound instead.");
            // Follow on from the sound before. If that ended a little early, begin a little before the cut:
            // players that ignore small gaps would otherwise get further behind at each one.
            const bool joins = t.end >= offset_ - std::max(length / 2, LONGEST_PACKET / 2 - length / 2);
            const int64_t base = joins ? t.end : offset_;
            if (at < base - length / 2) return;
            t.shift = joins && at <= base + length / 2 ? base - at : 0;
        }
        t.started = true;
    }
    const int64_t place = at + t.shift;
    if (isLast ? at >= offset_ + length_ : place + length / 2 >= offset_ + length_) {
        t.done = true;
        return;
    }
    t.end = place + length;
    // Padding marks belong to the ends of the original file, not to the middle of this one.
    if (count_ > 1) av_packet_side_data_remove(pkt->side_data, &pkt->side_data_elems, AV_PKT_DATA_SKIP_SAMPLES);
    if (const int header = t.stripAdts ? adtsHeader(pkt) : 0) pkt->data += header, pkt->size -= header;
    pkt->pts = av_rescale_q(place, NANO, t.to->time_base);
    if (t.lastDts != INT64_MIN) pkt->pts = std::max(pkt->pts, t.lastDts + 1);
    pkt->dts = t.lastDts = pkt->pts;
    pkt->duration = av_rescale_q(pkt->duration, from->time_base, t.to->time_base);
    pkt->stream_index = t.to->index;
    pkt->pos = -1;
    out_.write(pkt);
}

std::vector<int64_t> audioPacketHashes(const Source& source, int track) {
    PacketReader reader(source, true);
    const AVFormatContext* in = source.format().ctx.get();
    int stream = -1;
    for (unsigned i = 0; i < in->nb_streams && stream < 0; i++)
        if (isAudio(in->streams[i]) && track-- == 0) stream = static_cast<int>(i);
    std::vector<int64_t> hashes;
    PacketPtr pkt = newPacket();
    for (int index; reader.next(pkt.get(), index); av_packet_unref(pkt.get())) {
        if (pkt->stream_index != stream) continue;
        const int header = in->streams[stream]->codecpar->codec_id == AV_CODEC_ID_AAC ? adtsHeader(pkt.get()) : 0;
        hashes.push_back(static_cast<int64_t>(fnv1a(pkt->data + header, pkt->size - header)));
    }
    return hashes;
}
