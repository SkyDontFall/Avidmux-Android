// SPDX-License-Identifier: GPL-3.0-or-later
#include "remux.h"

#include <algorithm>
#include <cstring>

#include "join.h"

std::string pictureProblem(const Source& source, Container container) {
    if (source.images()) return "An image sequence has to be encoded to become a video.";
    const AVCodecID codec = source.videoParams()->codec_id;
    const std::string files = std::string(label(container)) + " files ";
    if (!canHold(container, codec)) return files + "cannot hold " + displayName(codec) + " video.";
    if (storesLook(container) || isRaw(container)) return "";
    const std::string instead = " Re-encode it, or choose MP4, MOV or MKV.";
    if (source.rotation()) return files + "cannot say that this video is turned, so it would lie on its side." + instead;
    // Only the video itself can still tell players then.
    const AVRational own = source.videoParams()->sample_aspect_ratio;
    if (std::abs(av_q2d(pixelAspect(source)) / (own.num > 0 && own.den > 0 ? av_q2d(own) : 1) - 1) > 0.004)
        return files + "cannot store the shape of this video, so it would look squeezed." + instead;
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
    if (s.transition.length || s.skip || s.drop) throw Error("Transitions need re-encoding.");
    if (!s.motion.isUsual() || s.motion.still >= 0) throw Error("Another speed or direction needs re-encoding.");
    const auto &starts = follows ? s.source->joinStarts() : s.source->copyStarts(), &ends = s.source->copyEnds();
    if (!std::binary_search(starts.begin(), starts.end(), s.first))
        throw Error("The start of the range is not a place this video can be cut without re-encoding.");
    if (s.last < s.first || !std::binary_search(ends.begin(), ends.end(), s.last))
        throw Error("The end of the range is not a place this video can be cut without re-encoding.");
}

/** Adds a video track like the source's, with the parameters its packets need. */
static AVStream* addVideo(Output& out, const Source& like, AVRational timeBase, bool setsInStream) {
    AVFormatContext* mux = out.mux();
    const AVStream* from = like.video();
    AVStream* to = avformat_new_stream(mux, nullptr);
    if (!to) throw std::bad_alloc();
    AVCodecParameters* par = to->codecpar;
    check(avcodec_parameters_copy(par, like.videoParams()), "Video track");
    // Keep the source's tag (such as hvc1) where it is also valid in the output.
    if (av_codec_get_id(mux->oformat->codec_tag, par->codec_tag) != par->codec_id) par->codec_tag = 0;
    if (par->codec_tag == MKTAG('a', 'v', 'c', '3')) par->codec_tag = MKTAG('a', 'v', 'c', '1');
    // This tag tells MP4 players to look for parameter sets inside the stream. The one for H.264, avc3, is
    // left out: Android's own reader does not know it and finds no video, while decoders use the sets anyway.
    if (setsInStream && par->codec_id == AV_CODEC_ID_HEVC && isMp4(out.container()))
        par->codec_tag = MKTAG('h', 'e', 'v', '1');
    to->time_base = timeBase;
    to->avg_frame_rate = from->avg_frame_rate;
    to->r_frame_rate = from->r_frame_rate;
    // The file and the video may say different things. Players follow the file.
    to->sample_aspect_ratio = par->sample_aspect_ratio = pixelAspect(like);
    to->disposition = from->disposition;
    out.nameLike(to, from);
    // What a decoder must know first is in the header of other files, but here in the video.
    if (!hasHeader(out.container()) && par->codec_id == AV_CODEC_ID_MPEG4 && par->extradata_size) out.filter(to, "dump_extra");
    return to;
}

SoundReport copySegments(const std::vector<Segment>& segments, const std::vector<SoundTrack>& tracks, int64_t start,
                         Container container, int outFd, const Progress& progress, const Look& look, const Extras& extras) {
    if (segments.empty()) throw Error("There is nothing to export.");
    const Source& first = *segments[0].source;
    bool setsInStream = false;
    int64_t bytes = 0;
    std::vector<AVRational> bases;
    std::vector<std::shared_ptr<const Source>> sources;
    for (auto& s : segments) {
        checkCut(s, &s != &segments[0]);
        for (auto& p : s.source->packets())
            if (p.frame >= s.first && p.frame <= s.last) bytes += p.size;
        if (std::find(sources.begin(), sources.end(), s.source) != sources.end()) continue;
        sources.push_back(s.source);
        bases.push_back(s.source->video()->time_base);
        if (auto problem = pictureProblem(*s.source, container); !problem.empty()) throw Error(problem);
        if (auto problem = joinProblem(first, *s.source); !problem.empty())
            throw Error("These videos cannot be joined without re-encoding: " + problem + ".");
        setsInStream |= needsSetsInStream(first, *s.source);
    }
    const AVRational base = commonTimeBase(bases);
    auto lengthOf = [&](const Segment& s) {
        return av_rescale_q(s.source->frameEnd(s.last) - s.source->frame(s.first).pts, s.source->video()->time_base, base);
    };
    const Layout layout = Layout::of(segments, base, start);

    Output out(outFd, container, 0.4, progress);
    out.requireSpace(bytes);
    out.add(extras, layout.length);
    // Before the sound: some players expect that.
    AVStream* to = addVideo(out, first, base, setsInStream);
    if (!look.isPlain()) applyLook(to, look);
    SoundTracks sound(out, tracks, layout);
    SubtitleTracks texts(out, extras.subtitles, layout, to->codecpar->width, to->codecpar->height);
    out.start();

    const AVCodecID codec = first.videoParams()->codec_id;
    const int framing = nalLengthSize(first.videoParams());
    const bool needsSets = (codec == AV_CODEC_ID_H264 || codec == AV_CODEC_ID_HEVC) && !hasHeader(container);
    int64_t offset = 0, lastDts = INT64_MIN;
    std::unique_ptr<PacketReader> reader;
    const Source* open = nullptr;
    PacketPtr pkt = newPacket();
    for (auto& seg : segments) {
        const Source& from = *seg.source;
        if (open != &from) reader = std::make_unique<PacketReader>(from, false), open = &from;
        const AVRational tb = from.video()->time_base;
        const int startPacket = from.frames()[seg.first], stopPacket = endPacket(from, seg.last);
        const int64_t zero = from.frame(seg.first).pts;
        const int ownFraming = nalLengthSize(from.videoParams());
        auto place = [&](int64_t time) { return offset + av_rescale_q(time - zero, tb, base); };
        reader->seek(startPacket);
        int index, reached = -1;
        while (reader->next(pkt.get(), index) && index < stopPacket) {
            reached = std::max(reached, index);
            const PacketEntry& p = from.packets()[index];
            if (index < startPacket || !keeps(p, seg.first)) {
                av_packet_unref(pkt.get());
                continue;
            }
            const bool addSets = (setsInStream || needsSets) && p.startable();
            if (addSets || ownFraming != framing)
                rewriteNals(codec, pkt.get(), ownFraming, framing, addSets ? from.setsAt(index) : std::vector<std::string>());
            pkt->pts = place(p.pts);
            pkt->dts = place(p.dts);
            pkt->duration = av_rescale_q(p.duration, tb, base);
            pkt->flags = p.startable() ? pkt->flags | AV_PKT_FLAG_KEY : pkt->flags & ~AV_PKT_FLAG_KEY;
            const int64_t dts = pkt->dts;
            av_packet_rescale_ts(pkt.get(), base, to->time_base);
            if (lastDts != INT64_MIN && pkt->dts <= lastDts) {
                pkt->dts = lastDts + 1;
                pkt->pts = std::max(pkt->pts, pkt->dts);
            }
            lastDts = pkt->dts;
            pkt->stream_index = to->index;
            pkt->pos = -1;
            out.write(pkt.get());
            sound.writeUntil(av_rescale_q(dts, base, NANO));
            texts.writeUntil(av_rescale_q(dts, base, NANO));
            out.report(av_rescale_q(std::max<int64_t>(0, dts), base, NANO) / double(layout.length));
        }
        av_packet_unref(pkt.get());
        if (reached + 1 < stopPacket) throw Error("The file changed or could not be read the same way twice.");
        offset += lengthOf(seg);
    }
    sound.finish();
    texts.finish();
    out.finish();
    return sound.report();
}

/** How much of an MPEG-4 packet comes before its first group or frame. Containers may keep that elsewhere. */
static int mpeg4Header(const AVPacket* p) {
    for (int i = 0; i + 3 < p->size; i++)
        if (!p->data[i] && !p->data[i + 1] && p->data[i + 2] == 1 && (p->data[i + 3] == 0xB3 || p->data[i + 3] == 0xB6)) return i;
    return 0;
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
                    // So may the encoder's note about its settings and what HDR10 says about the brightness.
                    if (codec == AV_CODEC_ID_HEVC && type == 39 && size > 2 && (n[2] == 5 || n[2] == 137 || n[2] == 144)) return;
                    while (size > 1 && n[size - 1] == 0) size--;
                    h = fnv1a(n, size, h);
                });
            } else if (codec == AV_CODEC_ID_AV1) {
                // MP4 and MKV leave out the marks between frames, which other containers keep.
                forEachObu(pkt->data, pkt->size, [&](int type, const uint8_t* start, int, const uint8_t* end) {
                    if (type != 2 && type != 15) h = fnv1a(start, int(end - start), h);
                    return true;
                });
            } else {
                const int header = codec == AV_CODEC_ID_MPEG4 ? mpeg4Header(pkt.get()) : 0;
                h = fnv1a(pkt->data + header, pkt->size - header);
            }
            hashes.push_back(static_cast<int64_t>(h));
        }
        av_packet_unref(pkt.get());
    }
    return hashes;
}
