// SPDX-License-Identifier: GPL-3.0-or-later
#include "source.h"

#include <algorithm>
#include <climits>
#include <cmath>
#include <cstring>
#include <map>
#include <numeric>
#include <unistd.h>

/** Whether other frames wait for the next one of their kind before they are shown, and B-frames never do. */
static bool isMpegFamily(AVCodecID id) {
    return id == AV_CODEC_ID_MPEG4 || id == AV_CODEC_ID_MPEG1VIDEO || id == AV_CODEC_ID_MPEG2VIDEO || id == AV_CODEC_ID_VC1 || id == AV_CODEC_ID_WMV3;
}

int64_t playerStart(const Source& s) {
    const AVFormatContext* ctx = s.format().ctx.get();
    return !strncmp(ctx->iformat->name, "mpeg", 4) && ctx->start_time != AV_NOPTS_VALUE ? ctx->start_time : 0;
}

BsfPtr openUnpacker(const AVStream* st) {
    AVBSFContext* bsf = nullptr;
    check(av_bsf_alloc(av_bsf_get_by_name("mpeg4_unpack_bframes"), &bsf), "MPEG-4 unpacker");
    BsfPtr p(bsf);
    check(avcodec_parameters_copy(bsf->par_in, st->codecpar), "MPEG-4 unpacker");
    bsf->time_base_in = st->time_base;
    check(av_bsf_init(bsf), "MPEG-4 unpacker");
    return p;
}

/** One packet in, one packet out: the filter moves packed B-frames into their placeholders. */
static void unpack(AVBSFContext* bsf, AVPacket* pkt) {
    check(av_bsf_send_packet(bsf, pkt), "MPEG-4 unpacker");
    check(av_bsf_receive_packet(bsf, pkt), "MPEG-4 unpacker");
}

Media::Media(int fd) : fd_(dup(fd)) {
    if (fd_ < 0) throw Error("The file could not be opened.");
    try {
        size_ = openFile()->size();
    } catch (...) {
        close(fd_);
        throw;
    }
}

std::unique_ptr<FdIo> Media::openFile() const {
    auto io = std::make_unique<FdIo>(fd_, false);
    io->expectSize(size_);
    return io;
}

Media::~Media() {
    if (fd_ >= 0) close(fd_);
}

int Media::soundTracks() const {
    int n = 0;
    while (soundStream(n)) n++;
    return n;
}

/** Without these numbers FFmpeg found no sound in the track, or does not know its kind, so that it could not even be copied. */
static bool isSound(const AVCodecParameters* par) {
    return par->codec_type == AVMEDIA_TYPE_AUDIO && par->sample_rate > 0 && par->ch_layout.nb_channels > 0;
}

const AVStream* Media::soundStream(int track) const {
    if (track < 0) return nullptr;
    const AVFormatContext* ctx = format_.ctx.get();
    for (unsigned i = 0; i < ctx->nb_streams; i++)
        if (isSound(ctx->streams[i]->codecpar) && track-- == 0) return ctx->streams[i];
    return nullptr;
}

Source::Source(int fd, const Progress& progress) : Media(fd) {
    format_ = open();
    const AVStream* st = video();
    const char* name = format_.ctx->iformat->name;
    unpackBFrames_ = st->codecpar->codec_id == AV_CODEC_ID_MPEG4 && !strcmp(name, "avi");
    byteSeek_ = !strcmp(name, "mpegts") || !strcmp(name, "mpeg") || !strcmp(name, "flv");
    videoParams_.reset(avcodec_parameters_alloc());
    BsfPtr unpacker = unpackBFrames_ ? openUnpacker(st) : nullptr;
    check(avcodec_parameters_copy(videoParams_.get(), unpacker ? unpacker->par_out : st->codecpar), "Codec parameters");
    readPackets(progress);
    findCutPoints();
    measureSound();
}

Source::Source(std::shared_ptr<Images> images) : images_(images) {
    format_ = open();
    lookAtFirst(*images);
    AVStream* st = format_.videoStream();
    AVCodecParameters* par = st->codecpar;
    const AVFrame* look = images->look();
    par->width = look->width;
    par->height = look->height;
    par->format = look->format;
    par->color_range = look->color_range;
    par->color_space = look->colorspace;
    par->color_primaries = look->color_primaries;
    par->color_trc = look->color_trc;
    par->sample_aspect_ratio = st->sample_aspect_ratio = {1, 1};
    videoParams_.reset(avcodec_parameters_alloc());
    check(avcodec_parameters_copy(videoParams_.get(), par), "Codec parameters");
    // All of this is known without reading the pictures.
    for (int i = 0; i < images->count(); i++) {
        const int64_t at = i * images->length();
        packets_.push_back({at, at, images->length(), at, images->place(i), images->size(i), i, PacketEntry::Clean | PacketEntry::Reference});
        packetAt_.emplace(images->place(i), i);
        frames_.push_back(i);
    }
    findCutPoints();
}

void Source::lookAtFirst(Images& images) {
    const AVCodec* codec = softwareDecoder(images.codec());
    if (!codec) throw Error("This app cannot decode " + displayName(images.codec()) + " pictures.");
    CodecPtr c(avcodec_alloc_context3(codec));
    PacketPtr pkt = newPacket();
    FramePtr first = newFrame();
    Format f = open();
    if (!c || avcodec_parameters_to_context(c.get(), f.videoStream()->codecpar) < 0 || avcodec_open2(c.get(), codec, nullptr) < 0 ||
        f.read(pkt.get()) < 0 || avcodec_send_packet(c.get(), pkt.get()) < 0 || avcodec_send_packet(c.get(), nullptr) < 0 ||
        avcodec_receive_frame(c.get(), first.get()) < 0)
        throw Error("“" + images.name(0) + "” could not be decoded. The first picture is needed, as it sets the size.");
    images.setLook(first.get());
}

Format Source::open() const {
    Format f;
    f.io = images_ ? images_->read() : openFile();
    AVFormatContext* ctx = avformat_alloc_context();
    if (!ctx) throw std::bad_alloc();
    if (images_) {
        ctx->video_codec_id = images_->codec();
        ctx->fps_probe_size = 0;  // the rate is known
    }
    ctx->pb = f.io->context();
    ctx->flags |= AVFMT_FLAG_CUSTOM_IO;
    int err = avformat_open_input(&ctx, nullptr, nullptr, nullptr);  // frees ctx on failure
    if (err >= 0) f.ctx.reset(ctx);
    f.io->requireReadable();
    if (err == AVERROR_INVALIDDATA)
        throw Error("This is not a video file that this app can read, or it is damaged.");
    check(err, "Opening the file");
    if (ctx->iformat->flags & AVFMT_NOTIMESTAMPS)
        throw Error("This file is a raw stream, which does not say when each frame is shown. Put it into a container such as MKV first.");
    if (images_) {  // the header always says JPEG
        ctx->streams[0]->codecpar->codec_id = images_->codec();
        ctx->streams[0]->codecpar->codec_tag = 0;
    }
    err = avformat_find_stream_info(ctx, nullptr);
    f.io->requireReadable();
    check(err, "Reading the file");
    f.video = av_find_best_stream(ctx, AVMEDIA_TYPE_VIDEO, -1, -1, nullptr, 0);
    if (f.video < 0 || (f.videoStream()->disposition & AV_DISPOSITION_ATTACHED_PIC))
        throw Error("This file has no video that this app can decode.");
    if (f.videoStream()->codecpar->width <= 0)
        throw Error("The video's size could not be read. The file may be damaged.");
    AVCodecParameters* par = f.videoStream()->codecpar;
    // FFmpeg reads FLV files that do not name a color matrix as if they held RGB.
    const AVPixFmtDescriptor* pixels = av_pix_fmt_desc_get(static_cast<AVPixelFormat>(par->format));
    if (par->color_space == AVCOL_SPC_RGB && pixels && !(pixels->flags & AV_PIX_FMT_FLAG_RGB)) par->color_space = AVCOL_SPC_UNSPECIFIED;
    if (!softwareDecoder(par->codec_id)) {
        char tag[AV_FOURCC_MAX_STRING_SIZE];
        const std::string codec = par->codec_id ? displayName(par->codec_id) : av_fourcc_make_string(tag, par->codec_tag);
        throw Error("This app cannot decode " + codec + " video.");
    }
    return f;
}

const AVCodec* softwareDecoder(AVCodecID id) {
    // FFmpeg's own AV1 decoder needs hardware support, so dav1d does the decoding.
    const AVCodec* codec = id == AV_CODEC_ID_AV1 ? avcodec_find_decoder_by_name("libdav1d") : avcodec_find_decoder(id);
    return codec && codec->capabilities & AV_CODEC_CAP_HARDWARE ? nullptr : codec;
}

void Source::measureSound() {
    std::map<int, std::vector<int64_t>> times;  // of the packets of each stream in question
    for (int t = 0; const AVStream* st = soundStream(t); t++)
        if (st->codecpar->frame_size <= 1 && st->codecpar->sample_rate > 0 &&
            av_get_audio_frame_duration2(st->codecpar, 1000) <= 0) times[st->index];
    if (times.empty()) return;
    Format f = open();
    PacketPtr pkt = newPacket();
    size_t measured = 0;
    for (int n = 0; n < 2000 && measured < times.size() && f.read(pkt.get()) >= 0; n++, av_packet_unref(pkt.get())) {
        const auto it = times.find(pkt->stream_index);
        if (it == times.end()) continue;
        if (pkt->duration > 0) times.erase(it);  // the file says it
        else if (pkt->pts != AV_NOPTS_VALUE && it->second.size() < 33 && (it->second.push_back(pkt->pts), it->second.size() == 33)) measured++;
    }
    for (auto& [index, at] : times) {
        if (at.size() < 2) continue;
        const AVStream* st = format_.ctx->streams[index];
        const int64_t samples = av_rescale_q(at.back() - at.front(), st->time_base, {1, st->codecpar->sample_rate});
        st->codecpar->frame_size = static_cast<int>(std::clamp<int64_t>(samples / (int64_t(at.size()) - 1), 0, INT_MAX));
    }
}

int Source::packetAt(int64_t pos, int size) const {
    auto it = packetAt_.find(pos);
    if (it == packetAt_.end()) return -1;
    int found = -1;
    // Program streams put several small frames into one piece of the file.
    for (int i = it->second; i < int(packets_.size()) && packets_[i].pos == pos; i++)
        if (unpackBFrames_ || packets_[i].size == size) {
            if (found >= 0) return -1;
            found = i;
        }
    return found;
}

int Source::rotation() const {
    const AVCodecParameters* par = video()->codecpar;
    const AVPacketSideData* sd = av_packet_side_data_get(
        par->coded_side_data, par->nb_coded_side_data, AV_PKT_DATA_DISPLAYMATRIX);
    if (!sd) return 0;
    double ccw = av_display_rotation_get(reinterpret_cast<const int32_t*>(sd->data));
    if (std::isnan(ccw)) return 0;
    return ((static_cast<int>(std::lround(-ccw / 90)) % 4) + 4) % 4 * 90;
}

int Source::bitDepth() const {
    const AVPixFmtDescriptor* d =
        av_pix_fmt_desc_get(static_cast<AVPixelFormat>(video()->codecpar->format));
    return d ? d->comp[0].depth : 8;
}

int64_t Source::frameEnd(int n) const {
    if (n + 1 < frameCount()) return frame(n + 1).pts;
    return frame(n).pts + std::max<int64_t>(1, frame(n).duration);
}

void Source::noteSets(const AVPacket* pkt, int lengthSize) {
    const AVCodecID codec = video()->codecpar->codec_id;
    std::vector<std::string> found;
    bool sequence = false;
    forEachNal(pkt->data, pkt->size, lengthSize, [&](const uint8_t* n, int size) {
        if (!isParameterSet(codec, n)) return;
        while (size > 1 && n[size - 1] == 0) size--;
        sequence |= isSequenceSet(codec, n);
        found.emplace_back(reinterpret_cast<const char*>(n), size);
    });
    if (found.empty()) return;
    const auto& now = sets_.back().second;
    auto known = [&](const std::string& s) { return std::find(now.begin(), now.end(), s) != now.end(); };
    if (std::all_of(found.begin(), found.end(), known)) return;
    // New picture sets alone take the place of those with the same number, so the old ones may stay in front.
    if (!sequence) found.insert(found.begin(), now.begin(), now.end());
    sets_.push_back({static_cast<int>(packets_.size()), std::move(found)});
}

const std::vector<std::string>& Source::setsAt(int packet) const {
    size_t i = sets_.size() - 1;
    while (i > 0 && sets_[i].first > packet) i--;
    return sets_.at(i).second;
}

void Source::readPackets(const Progress& progress) {
    Format f = open();
    AVStream* st = f.videoStream();
    const AVCodecParameters* par = st->codecpar;
    std::map<int, std::shared_ptr<TextTrack>> texts;  // by stream
    // MP4 and others have an index, which finds sound wherever it is.
    const bool mayBeFar = !strncmp(f.ctx->iformat->name, "matroska", 8) || !strcmp(f.ctx->iformat->name, "mpegts");
    for (unsigned i = 0; i < f.ctx->nb_streams; i++)
        if (TextTrack::isText(f.ctx->streams[i])) texts[int(i)] = std::make_shared<TextTrack>(f.ctx->streams[i]);
        else if (int(i) != f.video && !(mayBeFar && f.ctx->streams[i]->codecpar->codec_type == AVMEDIA_TYPE_AUDIO)) f.ctx->streams[i]->discard = AVDISCARD_ALL;
    // In seconds: the newest picture and the newest sound so far, and how far sound lies before and after the picture of its time.
    double picture = NAN, sound = NAN, before = 0, after = 0;

    const bool nalCodec = par->codec_id == AV_CODEC_ID_H264 || par->codec_id == AV_CODEC_ID_HEVC;
    const int lengthSize = nalLengthSize(par);
    if (nalCodec) sets_.push_back({0, parameterSets(par)});
    const bool seekByPts = !strncmp(f.ctx->iformat->name, "matroska", 8);
    BsfPtr unpacker;
    if (unpackBFrames_) unpacker = openUnpacker(st);

    // FFmpeg's parser supplies picture order counts (used when timestamps are missing) and tells
    // which packets hold single fields.
    struct ParserClose {
        void operator()(AVCodecParserContext* p) const { av_parser_close(p); }
    };
    std::unique_ptr<AVCodecParserContext, ParserClose> parser;
    CodecPtr parserCodec(avcodec_alloc_context3(nullptr));
    if (nalCodec) {
        check(avcodec_parameters_to_context(parserCodec.get(), par), "Parser");
        parser.reset(av_parser_init(par->codec_id));
        if (parser) parser->flags |= PARSER_FLAG_COMPLETE_FRAMES;
    }

    std::vector<int64_t> order;  // decode-independent display order: epoch << 32 | order count
    int64_t epoch = 0;
    int lastField = AV_PICTURE_STRUCTURE_UNKNOWN;
    const double fileSize = double(std::max<int64_t>(1, f.io->size()));
    PacketPtr pkt = newPacket();
    for (int n = 0;; n++) {
        int err = f.read(pkt.get());
        if (err == AVERROR_EOF) break;
        if (err < 0) {
            if (packets_.empty()) check(err, "Reading the video");
            av_log(nullptr, AV_LOG_WARNING, "Stopped reading early: %s\n", avError(err).c_str());
            break;
        }
        if (n % 256 == 0) report(progress, std::min(1.0, avio_tell(f.ctx->pb) / fileSize));
        const int64_t time = pkt->dts != AV_NOPTS_VALUE ? pkt->dts : pkt->pts;
        const double at = time == AV_NOPTS_VALUE ? NAN : time * av_q2d(f.ctx->streams[pkt->stream_index]->time_base);
        if (pkt->stream_index != f.video) {
            if (mayBeFar && f.ctx->streams[pkt->stream_index]->codecpar->codec_type == AVMEDIA_TYPE_AUDIO) sound = std::fmax(sound, at), after = std::fmax(after, picture - at);
            if (auto t = texts.find(pkt->stream_index); t != texts.end()) t->second->add(f.ctx->streams[pkt->stream_index], pkt.get());
            av_packet_unref(pkt.get());
            continue;
        }
        picture = std::fmax(picture, at), before = std::fmax(before, sound - at);
        PacketEntry e{};
        e.pts = pkt->pts;
        e.dts = pkt->dts;
        e.duration = pkt->duration;
        e.seekTime = seekByPts && pkt->pts != AV_NOPTS_VALUE ? pkt->pts : pkt->dts;
        e.pos = pkt->pos;
        e.frame = -1;
        if (pkt->flags & (AV_PKT_FLAG_DISCARD | AV_PKT_FLAG_CORRUPT)) e.flags |= PacketEntry::Hidden;
        if (unpacker) unpack(unpacker.get(), pkt.get());
        e.size = pkt->size;

        PictureInfo info = inspectPicture(par, lengthSize, pkt.get());
        if (nalCodec) noteSets(pkt.get(), lengthSize);
        if (info.clean) e.flags |= PacketEntry::Clean;
        if (info.open) e.flags |= PacketEntry::Open;
        if (info.reference) e.flags |= PacketEntry::Reference;
        if (info.bidirectional) e.flags |= PacketEntry::Bidirectional;
        if (info.empty) e.flags |= PacketEntry::Hidden;

        int64_t count = 0;
        if (parser) {
            uint8_t* out;
            int outSize;
            av_parser_parse2(parser.get(), parserCodec.get(), &out, &outSize, pkt->data, pkt->size,
                             AV_NOPTS_VALUE, AV_NOPTS_VALUE, -1);
            if (info.clean) epoch++;
            count = parser->output_picture_number;
            int field = parser->picture_structure;
            bool single = field == AV_PICTURE_STRUCTURE_TOP_FIELD ||
                          field == AV_PICTURE_STRUCTURE_BOTTOM_FIELD;
            if (par->codec_id == AV_CODEC_ID_H264 && single) {
                bool second = lastField != AV_PICTURE_STRUCTURE_UNKNOWN && lastField != field;
                if (second) e.flags = (e.flags & ~(PacketEntry::Clean | PacketEntry::Open)) | PacketEntry::SecondField;
                lastField = second ? AV_PICTURE_STRUCTURE_UNKNOWN : field;
            } else {
                lastField = AV_PICTURE_STRUCTURE_UNKNOWN;
            }
        }
        order.push_back((epoch << 32) + count);
        if (e.pos >= 0) packetAt_.try_emplace(e.pos, static_cast<int>(packets_.size()));
        packets_.push_back(e);
        av_packet_unref(pkt.get());
    }
    if (packets_.empty()) throw Error("This file contains no video frames.");
    // shortcut: at most a minute, as wrong times in a damaged file would make each jump slow. Read all of it if real files need more.
    if (before > 2) soundBefore_ = int(std::min(59., before)) + 1;
    if (after > 4) soundAfter_ = int(std::min(59., after)) + 1;
    for (auto& [stream, text] : texts) {
        text->finish();
        texts_.push_back(text);
    }
    orderFrames(order);
    report(progress, 1);
}

void Source::orderFrames(const std::vector<int64_t>& order) {
    const AVStream* st = video();
    const int n = static_cast<int>(packets_.size());
    const AVRational rate = st->avg_frame_rate.num ? st->avg_frame_rate : AVRational{25, 1};
    const int64_t nominal = std::max<int64_t>(1, av_rescale_q(1, av_inv_q(rate), st->time_base));

    // Fill holes in the decode timestamps, which are only missing in damaged or odd files.
    int64_t last = AV_NOPTS_VALUE;
    for (auto& p : packets_) {
        if (p.dts == AV_NOPTS_VALUE)
            p.dts = last != AV_NOPTS_VALUE ? last + nominal : p.pts != AV_NOPTS_VALUE ? p.pts : 0;
        if (last != AV_NOPTS_VALUE && p.dts < last - av_rescale_q(1, {1, 1}, st->time_base))
            throw Error("The timestamps in this file jump backwards part-way through (for example "
                        "two recordings joined together). Files like this are not supported yet.");
        if (last != AV_NOPTS_VALUE && p.dts <= last) p.dts = last + 1;
        last = p.dts;
    }

    bool missing = std::any_of(packets_.begin(), packets_.end(), [](const PacketEntry& p) {
        return p.pts == AV_NOPTS_VALUE && !(p.flags & (PacketEntry::Hidden | PacketEntry::SecondField));
    });
    // Some programs, FFmpeg too, write H.264 to MXF as if every frame were shown as soon as it is decoded.
    if (!strcmp(format_.ctx->iformat->name, "mxf") && !std::is_sorted(order.begin(), order.end()))
        missing |= std::is_sorted(packets_.begin(), packets_.end(), [](const PacketEntry& a, const PacketEntry& b) { return a.pts < b.pts; });

    std::vector<int> shown;
    for (int i = 0; i < n; i++)
        if (!(packets_[i].flags & (PacketEntry::Hidden | PacketEntry::SecondField)))
            shown.push_back(i);

    if (missing) {
        // Work out the display order from the bitstream, then hand out the decode times in order.
        std::vector<int> display;
        if (isMpegFamily(st->codecpar->codec_id)) {
            int held = -1;
            for (int i : shown) {
                if (packets_[i].flags & PacketEntry::Bidirectional) {
                    display.push_back(i);
                } else {
                    if (held >= 0) display.push_back(held);
                    held = i;
                }
            }
            if (held >= 0) display.push_back(held);
        } else {
            display = shown;
            std::stable_sort(display.begin(), display.end(),
                             [&](int a, int b) { return order[a] < order[b]; });
        }
        std::vector<int64_t> times, late;
        for (int i : shown) times.push_back(packets_[i].dts);
        // These state most times, and those say how much later than decoded a frame is shown.
        const std::string format = format_.ctx->iformat->name;
        if (format == "mpeg" || format == "mpegts" || format == "asf")
            for (size_t i = 0; i < display.size(); i++)
                if (const int64_t pts = packets_[display[i]].pts; pts != AV_NOPTS_VALUE) late.push_back(pts - times[i]);
        const auto middle = late.begin() + late.size() / 2;
        std::nth_element(late.begin(), middle, late.end());
        const int64_t delay = late.empty() ? 0 : *middle;
        // Times that are there stay, and a frame without one follows the last that has one, as they were decoded.
        std::vector<int64_t> filled;
        for (int64_t i = 0, now = delay; !late.empty() && i < int64_t(display.size()); i++) {
            const int64_t pts = packets_[display[i]].pts;
            if (pts != AV_NOPTS_VALUE) now = pts - times[i];
            filled.push_back(times[i] + now);
        }
        // Unless they contradict the order that the video itself gives.
        const bool plausible = !filled.empty() && std::adjacent_find(filled.begin(), filled.end(), std::greater_equal<>()) == filled.end();
        for (size_t i = 0; i < display.size(); i++) packets_[display[i]].pts = plausible ? filled[i] : times[i] + delay;
        for (auto& p : packets_)
            if (p.flags & PacketEntry::Hidden) p.pts = p.dts + delay;
        shown = std::move(display);
    } else {
        std::stable_sort(shown.begin(), shown.end(),
                         [&](int a, int b) { return packets_[a].pts < packets_[b].pts; });
        for (size_t i = 1; i < shown.size(); i++)
            packets_[shown[i]].pts = std::max(packets_[shown[i]].pts, packets_[shown[i - 1]].pts + 1);
    }

    // Frames before the first point a decoder can start from can never be shown correctly.
    int first = 0;
    while (first < n && !packets_[first].startable()) first++;
    if (first < n && (first > 0 || !(packets_[0].flags & PacketEntry::Hidden))) {
        const int64_t begin = packets_[first].pts;
        const bool firstHidden = packets_[first].flags & PacketEntry::Hidden;
        if (!firstHidden)
            std::erase_if(shown, [&](int i) {
                if (i >= first && packets_[i].pts >= begin) return false;
                packets_[i].flags |= PacketEntry::Hidden;
                return true;
            });
    }
    if (shown.empty()) throw Error("This file contains no frames that can be shown.");

    frames_ = std::move(shown);
    for (int i = 0; i < frameCount(); i++) packets_[frames_[i]].frame = i;
    for (int i = 1; i < n; i++)
        if (packets_[i].flags & PacketEntry::SecondField) {
            packets_[i].pts = packets_[i - 1].pts;
            packets_[i].frame = packets_[i - 1].frame;
        }

    // Decode times must not be later than display times.
    int64_t shift = 0;
    for (auto& p : packets_)
        if (p.pts != AV_NOPTS_VALUE) shift = std::max(shift, p.dts - p.pts);
    for (auto& p : packets_) p.dts -= shift;

    // The container's duration of the last frame, else the length of the frame before it.
    PacketEntry& end = packets_[frames_.back()];
    if (end.duration <= 0)
        end.duration = frameCount() > 1 ? end.pts - frame(frameCount() - 2).pts : nominal;
    // In MP4 and MOV files, FFmpeg takes these codecs apart and loses the lengths that the file states. It guesses them
    // from the frame rate instead. The length of the whole video is right.
    const AVCodecID codec = st->codecpar->codec_id;
    if (!strncmp(format_.ctx->iformat->name, "mov", 3) && st->duration > 0 &&
        (codec == AV_CODEC_ID_VP8 || codec == AV_CODEC_ID_VP9 || codec == AV_CODEC_ID_MPEG1VIDEO || codec == AV_CODEC_ID_VC1)) {
        const int64_t rest = frame(0).pts + st->duration - end.pts;
        if (rest > 0 && av_q2d(st->time_base) * double(rest) < 10) end.duration = rest;
    }
}

int Source::decodeStart(int n) const {
    const int target = frames_[n];
    for (int i = target; i > 0; i--)
        if (packets_[i].startable() && packets_[i].pts <= packets_[target].pts) return i;
    return 0;
}

void Source::findCutPoints() {
    const int n = static_cast<int>(packets_.size());
    int highest = -1, shownBefore = 0;  // over all packets decoded before i
    for (int i = 0; i < n; i++) {
        const PacketEntry& p = packets_[i];
        if (p.startable()) {
            if (highest >= 0 && highest + 1 == shownBefore) copyEnds_.push_back(highest);
            if (p.frame >= 0 && highest < p.frame) {
                // Frames decoded after this one but shown before it refer to data before the cut and
                // get dropped. That is only safe if nothing that is kept refers to them.
                bool safe = true;
                for (int j = i + 1; j < n && !packets_[j].startable(); j++)
                    if (packets_[j].frame >= 0 && packets_[j].frame < p.frame &&
                        (packets_[j].flags & PacketEntry::Reference) &&
                        video()->codecpar->codec_id == AV_CODEC_ID_H264)
                        safe = false;
                if (safe || p.frame == 0) {
                    copyStarts_.push_back(p.frame);
                    // In H.264 and HEVC the numbering of pictures carries on across keyframes that are
                    // not IDR, and would not fit another segment's. An HEVC end of sequence before
                    // the join is no way out: it makes decoders drop frames they still hold back.
                    const AVCodecID codec = video()->codecpar->codec_id;
                    if ((p.flags & PacketEntry::Clean) || (codec != AV_CODEC_ID_H264 && codec != AV_CODEC_ID_HEVC))
                        joinStarts_.push_back(p.frame);
                }
            }
        }
        if (p.frame >= 0 && !(p.flags & PacketEntry::SecondField)) {
            highest = std::max(highest, p.frame);
            shownBefore++;
        }
    }
    if (copyEnds_.empty() || copyEnds_.back() != frameCount() - 1)
        copyEnds_.push_back(frameCount() - 1);
}

PacketReader::PacketReader(const Source& source, bool allStreams, int onlySound)
    : source_(source), allStreams_(allStreams), onlySound_(onlySound) {
    reopen();
}

void PacketReader::reopen() {
    format_ = source_.open();
    for (unsigned i = 0; i < format_.ctx->nb_streams; i++)
        if (int(i) != format_.video && (!allStreams_ || (onlySound_ >= 0 && int(i) != onlySound_)))
            format_.ctx->streams[i]->discard = AVDISCARD_ALL;
    if (source_.unpackBFrames()) unpack_ = openUnpacker(format_.videoStream());
    nextIndex_ = 0;
    pending_.reset();
}

bool PacketReader::readRaw(AVPacket* pkt) {
    int err = format_.read(pkt);
    if (err == AVERROR_EOF) return false;
    if (err < 0) {
        av_log(nullptr, AV_LOG_WARNING, "Stopped reading early: %s\n", avError(err).c_str());
        return false;
    }
    return true;
}

void PacketReader::skipVideo() {
    if (strncmp(format_.ctx->iformat->name, "mov", 3)) return;
    pending_.reset();
    format_.videoStream()->discard = AVDISCARD_ALL;
    skipping_ = true;
}

int readFrom(const Source& s, int target, int seconds) {
    const int64_t margin = av_rescale_q(seconds ? seconds : s.soundBefore(), {1, 1}, s.video()->time_base);
    const auto& p = s.packets();
    int i = target;
    while (i > 0 && (p[i].dts > p[target].dts - margin || !p[i].startable())) i--;
    return i;
}

void PacketReader::seek(int target) {
    format_.videoStream()->discard = AVDISCARD_DEFAULT;
    skipping_ = false;
    const auto& packets = source_.packets();
    // Land on a packet whose place in the file and size identify it.
    while (target > 0 && !(packets[target].startable() && source_.packetAt(packets[target].pos, packets[target].size) == target)) target--;
    if (target > 0) {
        const PacketEntry& t = packets[target];
        // Frames of a program stream may start in the middle of a piece of the file. Starting a piece earlier, the parser finds them whole.
        int from = target;
        if (!strcmp(format_.ctx->iformat->name, "mpeg"))
            while (from > 0 && packets[from].pos == t.pos) from--;
        int err = source_.byteSeek()
                      ? av_seek_frame(format_.ctx.get(), -1, packets[from].pos, AVSEEK_FLAG_BYTE)
                      : av_seek_frame(format_.ctx.get(), format_.video, t.seekTime,
                                      AVSEEK_FLAG_BACKWARD);
        if (err >= 0) {
            if (unpack_) av_bsf_flush(unpack_.get());
            // The first video packet read tells where the demuxer really landed. Other streams'
            // packets before it are dropped; callers seek early enough not to need them.
            PacketPtr pkt = newPacket();
            int unknown = 0;
            while (unknown < 100 && readRaw(pkt.get())) {
                if (pkt->stream_index != format_.video) {
                    av_packet_unref(pkt.get());
                    continue;
                }
                const int index = source_.packetAt(pkt->pos, pkt->size);
                // After a seek, the first one may lack its beginning.
                unknown += index < 0;
                if (index < 0 || (index < target && !packets[index].startable())) {
                    av_packet_unref(pkt.get());
                    continue;
                }
                if (index > target) break;
                nextIndex_ = index;
                pending_ = std::move(pkt);
                return;
            }
        }
    }
    reopen();  // always correct, only slower
}

bool PacketReader::next(AVPacket* pkt, int& index) {
    if (pending_) {
        av_packet_move_ref(pkt, pending_.get());
        pending_.reset();
    } else {
        // FFmpeg may still hold a frame that it read before it was told to skip the video.
        do {
            av_packet_unref(pkt);
            if (!readRaw(pkt)) return false;
        } while (skipping_ && pkt->stream_index == format_.video);
    }
    index = -1;
    if (pkt->stream_index != format_.video) return true;
    if (nextIndex_ >= int(source_.packets().size())) {
        av_packet_unref(pkt);
        return false;
    }
    index = nextIndex_++;
    const PacketEntry& e = source_.packets()[index];
    // In a program stream, FFmpeg's parser can be one piece of the file off, depending on where it started.
    const bool sameSize = !strcmp(format_.ctx->iformat->name, "mpeg") && pkt->size == e.size;
    if (pkt->pos >= 0 && e.pos >= 0 && pkt->pos != e.pos && !sameSize)
        throw Error("The file changed or could not be read the same way twice.");
    if (unpack_) unpack(unpack_.get(), pkt);
    pkt->flags &= ~AV_PKT_FLAG_DISCARD;
    return true;
}
