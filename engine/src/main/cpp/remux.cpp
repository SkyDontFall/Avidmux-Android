// SPDX-License-Identifier: GPL-3.0-or-later
#include "remux.h"

#include <algorithm>

std::string copyProblem(const Source& source, Container container) {
    const AVOutputFormat* fmt = av_guess_format(muxerName(container), nullptr, nullptr);
    if (!fmt) return "This build cannot write that kind of file.";
    const AVFormatContext* in = source.format().ctx.get();
    for (unsigned i = 0; i < in->nb_streams; i++) {
        const AVCodecParameters* par = in->streams[i]->codecpar;
        const bool audio = par->codec_type == AVMEDIA_TYPE_AUDIO;
        if (!audio && int(i) != source.format().video) continue;
        if (avformat_query_codec(fmt, par->codec_id, FF_COMPLIANCE_NORMAL) != 1)
            return std::string(container == Container::Mp4 ? "MP4" : "MKV") + " files cannot hold " +
                   displayName(par->codec_id) + (audio ? " audio" : " video") + ".";
    }
    return "";
}

/** Packet index just past the last one a copy of frames ..last keeps. */
static int endPacket(const Source& s, int last) {
    const auto& packets = s.packets();
    if (last == s.frameCount() - 1) return static_cast<int>(packets.size());
    int highest = -1;
    for (int i = 0; i < int(packets.size()); i++) {
        if (packets[i].startable() && highest == last) return i;
        highest = std::max(highest, packets[i].frame);
    }
    throw Error("The end of the range is not a place this video can be cut without re-encoding.");
}

/** Whether a copy that starts on frame first keeps this packet. */
static bool keeps(const PacketEntry& p, int first) {
    // Frames shown before the start refer to data before the cut. Hidden packets (such as ones an
    // edit list skips) stay in place only when they follow the start.
    return p.frame >= first;
}

static void checkCut(const Segment& s, bool follows) {
    const auto &starts = follows ? s.source->joinStarts() : s.source->copyStarts(), &ends = s.source->copyEnds();
    if (!std::binary_search(starts.begin(), starts.end(), s.first))
        throw Error("The start of the range is not a place this video can be cut without re-encoding.");
    if (s.last < s.first || !std::binary_search(ends.begin(), ends.end(), s.last))
        throw Error("The end of the range is not a place this video can be cut without re-encoding.");
}

/** Adds a video track like the source's, with the parameters its packets need. */
static AVStream* addVideo(AVFormatContext* mux, const Source& like) {
    const AVStream* from = like.video();
    AVStream* to = avformat_new_stream(mux, nullptr);
    if (!to) throw std::bad_alloc();
    check(avcodec_parameters_copy(to->codecpar, like.videoParams()), "Video track");
    // Keep the source's tag (such as hvc1) where it is also valid in the output.
    if (av_codec_get_id(mux->oformat->codec_tag, to->codecpar->codec_tag) != to->codecpar->codec_id)
        to->codecpar->codec_tag = 0;
    to->time_base = from->time_base;
    to->avg_frame_rate = from->avg_frame_rate;
    to->r_frame_rate = from->r_frame_rate;
    to->sample_aspect_ratio = from->sample_aspect_ratio;
    to->disposition = from->disposition;
    av_dict_copy(&to->metadata, from->metadata, 0);
    av_dict_set(&to->metadata, "encoder", nullptr, 0);
    return to;
}

void copySegments(const std::vector<Segment>& segments, Container container, int outFd, const Progress& progress) {
    if (segments.empty()) throw Error("There is nothing to export.");
    const Source& first = *segments[0].source;
    int64_t total = 0, bytes = 0;
    for (auto& s : segments) {
        if (s.source.get() != &first)
            throw Error("Different videos cannot be joined without re-encoding.");
        checkCut(s, &s != &segments[0]);
        total += s.source->frameEnd(s.last) - s.source->frame(s.first).pts;
        for (auto& p : s.source->packets())
            if (p.frame >= s.first && p.frame <= s.last) bytes += p.size;
    }
    if (auto problem = copyProblem(first, container); !problem.empty()) throw Error(problem);

    Output out(outFd, container, 0.4, progress);
    out.requireSpace(bytes);
    copyMetadata(out.mux(), first.format().ctx.get());
    AVStream* to = addVideo(out.mux(), first);  // before the sound: some players expect that
    SoundCopy sound(out, first, segments.size());
    out.start();

    const AVRational tb = first.video()->time_base;
    int64_t offset = 0, lastDts = INT64_MIN;
    PacketReader reader(first, false);
    PacketPtr pkt = newPacket();
    for (auto& seg : segments) {
        const int startPacket = first.frames()[seg.first], stopPacket = endPacket(first, seg.last);
        const int64_t shift = offset - first.frame(seg.first).pts;
        sound.begin(seg, av_rescale_q(offset, tb, {1, 1000000000}));
        reader.seek(startPacket);
        int index;
        while (reader.next(pkt.get(), index) && index < stopPacket) {
            const PacketEntry& p = first.packets()[index];
            if (index < startPacket || !keeps(p, seg.first)) {
                av_packet_unref(pkt.get());
                continue;
            }
            pkt->pts = p.pts + shift;
            pkt->dts = p.dts + shift;
            pkt->duration = p.duration;
            pkt->flags = p.startable() ? pkt->flags | AV_PKT_FLAG_KEY : pkt->flags & ~AV_PKT_FLAG_KEY;
            const int64_t dts = pkt->dts;
            av_packet_rescale_ts(pkt.get(), tb, to->time_base);
            if (lastDts != INT64_MIN && pkt->dts <= lastDts) {
                pkt->dts = lastDts + 1;
                pkt->pts = std::max(pkt->pts, pkt->dts);
            }
            lastDts = pkt->dts;
            pkt->stream_index = to->index;
            pkt->pos = -1;
            out.write(pkt.get());
            sound.writeUntil(av_rescale_q(dts, tb, {1, 1000000000}));
            out.report(double(std::max<int64_t>(0, dts)) / double(total));
        }
        av_packet_unref(pkt.get());
        sound.end();
        offset += first.frameEnd(seg.last) - first.frame(seg.first).pts;
    }
    out.finish();
}

std::vector<int64_t> videoPacketHashes(const Source& s, int first, int last) {
    const int start = s.frames()[first], stop = endPacket(s, last);
    const AVCodecID codec = s.videoParams()->codec_id;
    const int lengthSize = nalLengthSize(s.videoParams());
    PacketReader reader(s, false);
    reader.seek(start);
    std::vector<int64_t> hashes;
    PacketPtr pkt = newPacket();
    int index;
    while (reader.next(pkt.get(), index)) {
        if (index >= stop) break;
        if (index >= start && keeps(s.packets()[index], first)) {
            uint64_t h = FNV_START;
            if (codec == AV_CODEC_ID_H264 || codec == AV_CODEC_ID_HEVC) {
                // Parameter sets and access unit delimiters may move to or from the file header.
                forEachNal(pkt->data, pkt->size, lengthSize, [&](const uint8_t* n, int size) {
                    const int type = codec == AV_CODEC_ID_H264 ? n[0] & 31 : n[0] >> 1 & 63;
                    if (codec == AV_CODEC_ID_H264 ? type >= 7 && type <= 9 : type >= 32 && type <= 35)
                        return;
                    while (size > 1 && n[size - 1] == 0) size--;
                    h = fnv1a(n, size, h);
                });
            } else {
                h = fnv1a(pkt->data, pkt->size);
            }
            hashes.push_back(static_cast<int64_t>(h));
        }
        av_packet_unref(pkt.get());
    }
    return hashes;
}
