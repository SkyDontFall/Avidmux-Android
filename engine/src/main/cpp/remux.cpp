// SPDX-License-Identifier: GPL-3.0-or-later
#include "remux.h"

#include <algorithm>

static std::string displayName(const AVCodecParameters* par) {
    const AVCodecDescriptor* d = avcodec_descriptor_get(par->codec_id);
    std::string s = d ? d->name : "unknown";
    std::transform(s.begin(), s.end(), s.begin(), ::toupper);
    return s;
}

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
                   displayName(par) + (audio ? " audio" : " video") + ".";
    }
    return "";
}

Format openOutput(int fd, Container container) {
    Format f;
    f.io = std::make_unique<FdIo>(fd, true);
    AVFormatContext* ctx = nullptr;
    check(avformat_alloc_output_context2(&ctx, nullptr, muxerName(container), nullptr), "Output file");
    // avformat_close_input does not fit muxers, but with custom I/O it frees the same things.
    f.ctx.reset(ctx);
    ctx->pb = f.io->context();
    ctx->flags |= AVFMT_FLAG_CUSTOM_IO;
    return f;
}

void copyMetadata(AVFormatContext* out, const AVFormatContext* in) {
    for (const char* key : {"title", "creation_time", "location", "comment", "artist"})
        if (auto* e = av_dict_get(in->metadata, key, nullptr, 0))
            av_dict_set(&out->metadata, key, e->value, 0);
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

static void checkCut(const Segment& s) {
    const auto &starts = s.source->copyStarts(), &ends = s.source->copyEnds();
    if (!std::binary_search(starts.begin(), starts.end(), s.first))
        throw Error("The start of the range is not a place this video can be cut without re-encoding.");
    if (s.last < s.first || !std::binary_search(ends.begin(), ends.end(), s.last))
        throw Error("The end of the range is not a place this video can be cut without re-encoding.");
}

/** A packet far enough before the target that audio stored earlier in the file is not missed. */
static int readFrom(const Source& s, int target) {
    const int64_t margin = av_rescale_q(3, {1, 1}, s.video()->time_base);
    const auto& p = s.packets();
    int i = target;
    while (i > 0 && (p[i].dts > p[target].dts - margin || !p[i].startable())) i--;
    return i;
}

void copySegments(const std::vector<Segment>& segments, Container container, int outFd,
                  const Progress& progress) {
    if (segments.empty()) throw Error("There is nothing to export.");
    const Source& first = *segments[0].source;
    for (auto& s : segments) {
        if (s.source.get() != &first)
            throw Error("Different videos cannot be joined without re-encoding.");
        checkCut(s);
    }
    if (auto problem = copyProblem(first, container); !problem.empty()) throw Error(problem);

    const AVFormatContext* in = first.format().ctx.get();
    Format out = openOutput(outFd, container);
    AVFormatContext* mux = out.ctx.get();
    copyMetadata(mux, in);
    std::vector<int> target(in->nb_streams, -1);
    // Video first, whatever its position was: some players expect that.
    for (int pass = 0; pass < 2; pass++) {
        for (unsigned i = 0; i < in->nb_streams; i++) {
            const AVStream* from = in->streams[i];
            const bool isVideo = int(i) == first.format().video;
            if (pass == 0 ? !isVideo : from->codecpar->codec_type != AVMEDIA_TYPE_AUDIO) continue;
            AVStream* to = avformat_new_stream(mux, nullptr);
            if (!to) throw std::bad_alloc();
            const AVCodecParameters* par = isVideo ? first.videoParams() : from->codecpar;
            check(avcodec_parameters_copy(to->codecpar, par), "Output track");
            // Keep the source's tag (such as hvc1) where it is also valid in the output.
            if (av_codec_get_id(mux->oformat->codec_tag, par->codec_tag) != par->codec_id)
                to->codecpar->codec_tag = 0;
            to->time_base = from->time_base;
            to->avg_frame_rate = from->avg_frame_rate;
            to->r_frame_rate = from->r_frame_rate;
            to->sample_aspect_ratio = from->sample_aspect_ratio;
            to->disposition = from->disposition;
            av_dict_copy(&to->metadata, from->metadata, 0);
            av_dict_set(&to->metadata, "encoder", nullptr, 0);
            target[i] = to->index;
        }
    }
    const AVRational tb = first.video()->time_base;
    check(avformat_write_header(mux, nullptr), "Starting the output file");

    int64_t total = 0, offset = 0;
    for (auto& s : segments) total += first.frameEnd(s.last) - first.frame(s.first).pts;
    std::vector<int64_t> lastDts(in->nb_streams, INT64_MIN);
    PacketReader reader(first, true);
    PacketPtr pkt = newPacket();
    for (auto& seg : segments) {
        const int startPacket = first.frames()[seg.first], stopPacket = endPacket(first, seg.last);
        const int64_t start = first.frame(seg.first).pts, end = first.frameEnd(seg.last);
        const int64_t shift = offset - start;
        std::vector<bool> done(in->nb_streams, true);
        for (unsigned i = 0; i < in->nb_streams; i++)
            done[i] = target[i] < 0;
        const int64_t patience = end + av_rescale_q(5, {1, 1}, tb);

        reader.seek(readFrom(first, startPacket));
        int index;
        while (std::find(done.begin(), done.end(), false) != done.end() &&
               reader.next(pkt.get(), index)) {
            const int i = pkt->stream_index;
            if (i >= int(target.size()) || target[i] < 0) {
                av_packet_unref(pkt.get());
                continue;
            }
            const AVRational from = in->streams[i]->time_base;
            bool keep;
            if (index >= 0) {
                const PacketEntry& p = first.packets()[index];
                if (index >= stopPacket - 1) done[i] = true;
                // Audio for this range should have turned up by now; the track must have ended.
                if (p.dts > patience) break;
                keep = index >= startPacket && index < stopPacket && keeps(p, seg.first);
                pkt->pts = p.pts + shift;
                pkt->dts = p.dts + shift;
                pkt->duration = p.duration;
                pkt->flags = p.startable() ? pkt->flags | AV_PKT_FLAG_KEY : pkt->flags & ~AV_PKT_FLAG_KEY;
                if (keep) report(progress, double(std::max<int64_t>(0, p.dts + shift)) / total);
            } else {
                if (pkt->pts == AV_NOPTS_VALUE) pkt->pts = pkt->dts;
                if (pkt->pts == AV_NOPTS_VALUE) {
                    av_packet_unref(pkt.get());
                    continue;
                }
                const int64_t begin = av_rescale_q(start, tb, from), stop = av_rescale_q(end, tb, from);
                if (pkt->pts >= stop) done[i] = true;
                // MP4 can start a track part-way into a packet, so the one that spans the cut stays.
                // MKV cannot; there audio starts with the first whole packet.
                const bool spans = container == Container::Mp4 && offset == 0;
                keep = pkt->pts < stop && (spans ? pkt->pts + pkt->duration > begin : pkt->pts >= begin);
                pkt->pts += av_rescale_q(shift, tb, from);
                pkt->dts = pkt->pts;
            }
            if (!keep) {
                av_packet_unref(pkt.get());
                continue;
            }
            const AVStream* to = mux->streams[target[i]];
            av_packet_rescale_ts(pkt.get(), from, to->time_base);
            if (lastDts[i] != INT64_MIN && pkt->dts <= lastDts[i]) {
                pkt->dts = lastDts[i] + 1;
                pkt->pts = std::max(pkt->pts, pkt->dts);
            }
            lastDts[i] = pkt->dts;
            pkt->stream_index = target[i];
            pkt->pos = -1;
            check(av_interleaved_write_frame(mux, pkt.get()), "Writing the output file");
        }
        av_packet_unref(pkt.get());
        offset += end - start;
    }
    check(av_write_trailer(mux), "Finishing the output file");
    check(mux->pb->error, "Writing the output file");
    report(progress, 1);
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
            uint64_t h = 14695981039346656037ull;  // FNV-1a
            auto add = [&](const uint8_t* d, int n) {
                for (int i = 0; i < n; i++) h = (h ^ d[i]) * 1099511628211ull;
            };
            if (codec == AV_CODEC_ID_H264 || codec == AV_CODEC_ID_HEVC) {
                // Parameter sets and access unit delimiters may move to or from the file header.
                forEachNal(pkt->data, pkt->size, lengthSize, [&](const uint8_t* n, int size) {
                    const int type = codec == AV_CODEC_ID_H264 ? n[0] & 31 : n[0] >> 1 & 63;
                    if (codec == AV_CODEC_ID_H264 ? type >= 7 && type <= 9 : type >= 32 && type <= 35)
                        return;
                    while (size > 1 && n[size - 1] == 0) size--;
                    add(n, size);
                });
            } else {
                add(pkt->data, pkt->size);
            }
            hashes.push_back(static_cast<int64_t>(h));
        }
        av_packet_unref(pkt.get());
    }
    return hashes;
}
