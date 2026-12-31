// SPDX-License-Identifier: GPL-3.0-or-later
#include "subtitles.h"

#include <algorithm>
#include <cstring>
#include <set>
#include <unordered_map>

#include "fd_io.h"
#include "output.h"
#include "sound.h"

constexpr AVRational MILLI{1, 1000};
/** Words beside the place in what drones and dashboard cameras write. */
constexpr const char* PLACES[] = {"gps", "latitude", "longitude", "lat:", "lat=", "$gp", "$gn"};
/** How long text stays that does not say so, unless another one follows. */
constexpr int64_t USUAL_LENGTH = 5000000000;

bool TextTrack::isText(const AVStream* st) {
    const AVCodecDescriptor* d = avcodec_descriptor_get(st->codecpar->codec_id);
    return st->codecpar->codec_type == AVMEDIA_TYPE_SUBTITLE && d && d->props & AV_CODEC_PROP_TEXT_SUB && avcodec_find_decoder(d->id);
}

TextTrack::TextTrack(const AVStream* st) : params_(avcodec_parameters_alloc()) {
    if (!params_) throw std::bad_alloc();
    check(avcodec_parameters_copy(params_.get(), st->codecpar), "Subtitles");
}

void TextTrack::add(const AVStream* st, const AVPacket* pkt) {
    if (pkt->pts == AV_NOPTS_VALUE) return;
    const int64_t start = av_rescale_q(pkt->pts, st->time_base, NANO);
    if (!cues_.empty() && cues_.back().end == INT64_MAX) cues_.back().end = std::max(cues_.back().start, std::min(start, cues_.back().start + USUAL_LENGTH));
    // MP4 fills the time without text with empty ones.
    if (pkt->size <= (params_->codec_id == AV_CODEC_ID_MOV_TEXT ? 2 : 0)) return;
    if (params_->codec_id == AV_CODEC_ID_MOV_TEXT && !pkt->data[0] && !pkt->data[1]) return;
    cues_.push_back({start, pkt->duration > 0 ? start + av_rescale_q(pkt->duration, st->time_base, NANO) : INT64_MAX,
                     std::string(reinterpret_cast<const char*>(pkt->data), size_t(pkt->size))});
}

void TextTrack::finish() {
    if (!cues_.empty() && cues_.back().end == INT64_MAX) cues_.back().end = cues_.back().start + USUAL_LENGTH;
    std::stable_sort(cues_.begin(), cues_.end(), [](const Cue& a, const Cue& b) { return a.start < b.start; });
}

namespace {

/** A file that is in memory. */
class TextIo : public Io {
public:
    explicit TextIo(const std::string& text) : Io(false), text_(text) {}
    int64_t size() const override { return int64_t(text_.size()); }

private:
    int readFrom(int64_t at, uint8_t* buf, int size) override {
        const auto n = std::clamp<int64_t>(int64_t(text_.size()) - at, 0, size);
        if (n > 0) memcpy(buf, text_.data() + at, size_t(n));
        return int(n);
    }
    const std::string& text_;
};

}  // namespace

std::shared_ptr<const TextTrack> TextTrack::read(const std::string& text) {
    TextIo io(text);
    AVFormatContext* f = avformat_alloc_context();
    if (!f) throw std::bad_alloc();
    f->pb = io.context();
    f->flags |= AVFMT_FLAG_CUSTOM_IO;
    f->format_whitelist = av_strdup("srt,ass,webvtt");
    const std::unique_ptr<AVFormatContext*, void (*)(AVFormatContext**)> close(&f, avformat_close_input);
    if (avformat_open_input(&f, "", nullptr, nullptr) < 0 || f->nb_streams != 1 || !isText(f->streams[0]))
        throw Error("It has no subtitles that this app can read. It reads SRT and ASS files.");
    auto track = std::make_shared<TextTrack>(f->streams[0]);
    for (PacketPtr pkt = newPacket(); av_read_frame(f, pkt.get()) >= 0; av_packet_unref(pkt.get())) track->add(f->streams[0], pkt.get());
    track->finish();
    if (track->cues_.empty()) throw Error("There is no text in it.");
    return track;
}

TextDecoder::TextDecoder(const TextTrack& track) {
    const AVCodec* codec = avcodec_find_decoder(track.params()->codec_id);
    if (!codec) throw Error("This app cannot read these subtitles.");
    codec_.reset(avcodec_alloc_context3(codec));
    if (!codec_) throw std::bad_alloc();
    check(avcodec_parameters_to_context(codec_.get(), track.params()), "Subtitles");
    codec_->pkt_timebase = MILLI;
    // Text that is not UTF-8 stays as it is.
    codec_->sub_charenc_mode = FF_SUB_CHARENC_MODE_IGNORE;
    check(avcodec_open2(codec_.get(), codec, nullptr), "Subtitles");
}

std::string TextDecoder::header() const {
    return codec_->subtitle_header ? std::string(reinterpret_cast<const char*>(codec_->subtitle_header), size_t(codec_->subtitle_header_size)) : "";
}

std::vector<std::string> TextDecoder::decode(const Cue& cue) {
    check(av_new_packet(packet_.get(), int(cue.data.size())), "Subtitles");
    memcpy(packet_->data, cue.data.data(), cue.data.size());
    packet_->pts = av_rescale_q(cue.start, NANO, MILLI);
    packet_->duration = av_rescale_q(cue.end - cue.start, NANO, MILLI);
    AVSubtitle sub{};
    int got = 0;
    // Damaged text is left out.
    const int err = avcodec_decode_subtitle2(codec_.get(), &sub, &got, packet_.get());
    av_packet_unref(packet_.get());
    std::vector<std::string> lines;
    if (err >= 0 && got)
        for (unsigned i = 0; i < sub.num_rects; i++)
            if (sub.rects[i]->ass) lines.emplace_back(sub.rects[i]->ass);
    if (got) avsubtitle_free(&sub);
    return lines;
}

/** Without the eight fields before the text of an ASS line, without styles, and with spaces for line breaks. */
static std::string plainText(const std::string& line) {
    size_t at = 0;
    for (int n = 0; n < 8 && at != std::string::npos; n++) at = line.find(',', at ? at + 1 : 0);
    std::string text;
    int depth = 0;
    for (size_t i = at == std::string::npos ? 0 : at + 1; i < line.size(); i++) {
        if (line[i] == '{') depth++;
        else if (line[i] == '}' && depth) depth--;
        else if (depth) continue;
        else if (line[i] == '\\' && i + 1 < line.size() && strchr("Nnh", line[i + 1])) text += ' ', i++;
        else text += line[i];
    }
    return text;
}

std::string TextTrack::plain(const Cue& cue) const {
    std::string all;
    for (auto& line : TextDecoder(*this).decode(cue)) all += (all.empty() ? "" : " ") + plainText(line);
    return all;
}

bool TextTrack::tellsPlace() const {
    return std::any_of(cues_.begin(), cues_.end(), [](const Cue& cue) {
        std::string text = cue.data;
        std::transform(text.begin(), text.end(), text.begin(), [](unsigned char c) { return char(tolower(c)); });
        // Spoken words can be about a place, too, but then there are no such numbers.
        int fine = 0, veryFine = 0;
        for (size_t at = text.find_first_of(".,"); at != std::string::npos; at = text.find_first_of(".,", at + 1)) {
            if (!at || !isdigit(static_cast<unsigned char>(text[at - 1]))) continue;
            size_t digits = 0;
            while (at + 1 + digits < text.size() && isdigit(static_cast<unsigned char>(text[at + 1 + digits]))) digits++;
            fine += digits >= 2;
            veryFine += digits >= 4;
        }
        const bool named = std::any_of(std::begin(PLACES), std::end(PLACES), [&](const char* word) { return text.find(word) != std::string::npos; });
        return veryFine >= 2 || (named && (fine || text.find("\u00b0") != std::string::npos));
    });
}

bool holdsText(const Output& out) { return isMp4(out.container()) || out.container() == Container::Mkv; }

struct SubtitleTracks::Track {
    struct Ready {
        int64_t start, end;  // milliseconds in the output
        std::string data;
    };
    AVStream* stream;
    std::vector<Ready> texts;
    size_t next = 0;
};

namespace {

/** A cue where the result shows it, in milliseconds. */
struct Shown {
    int64_t start, end;
    const Cue* cue;
    const TextTrack* track;
};

int64_t toMilli(int64_t nanoseconds) { return av_rescale_q(nanoseconds, NANO, MILLI); }

/** What is left of the cues after the cuts. */
std::vector<Shown> shownIn(const Subtitles& track, const Layout& layout) {
    std::vector<Shown> all;
    std::unordered_map<const Cue*, size_t> latest;  // where each cue was last put in `all`
    for (auto& part : layout.parts) {
        const Source& s = *part.segment.source;
        const TextTrack* text = nullptr;
        const int64_t whole = av_rescale_q(s.frameEnd(part.segment.last) - s.frame(part.segment.first).pts, s.video()->time_base, NANO);
        int64_t zero = av_rescale_q(s.frame(part.segment.first).pts, s.video()->time_base, NANO);
        if (!track.added.empty()) {
            const auto of = std::find_if(track.added.begin(), track.added.end(), [&](auto& a) { return a.of.get() == &s; });
            if (of == track.added.end()) continue;
            text = of->text.get();
            zero -= playerStart(s) * 1000;
        } else {
            if (track.number >= int(s.texts().size())) continue;
            text = s.texts()[size_t(track.number)].get();
        }
        for (auto& cue : text->cues()) {
            // Without an end, it stays to the end of the segment.
            const int64_t begins = std::clamp<int64_t>(cue.start - zero, 0, whole), ends = std::clamp<int64_t>(cue.end == INT64_MAX ? whole : cue.end - zero, 0, whole);
            if (ends <= begins) continue;
            int64_t from = 0, until = part.length;
            if (part.segment.motion.hold) {
                // Only what is seen with the frozen frame.
                if (begins > 0) continue;
            } else {
                from = part.segment.timeAt(begins), until = part.segment.timeAt(ends);
                if (from > until) std::swap(from, until);
                until = std::min(part.length, until);
            }
            const Shown one{toMilli(std::max<int64_t>(0, part.out + from)), toMilli(std::min(layout.length, part.out + until)), &cue, text};
            if (until <= from || one.end <= one.start) continue;
            // Text that goes on across a cut is still one, and in a transition it can be there twice.
            const auto before = latest.find(&cue);
            if (before != latest.end() && one.start - all[before->second].end <= 1) {
                all[before->second].end = std::max(all[before->second].end, one.end);
            } else {
                latest[&cue] = all.size();
                all.push_back(one);
            }
        }
    }
    for (auto& [text, of] : track.added) {
        if (of) continue;
        for (auto& cue : text->cues()) {
            const int64_t from = std::max<int64_t>(0, cue.start - layout.start), until = cue.end == INT64_MAX ? layout.length : std::min(layout.length, cue.end - layout.start);
            if (from < until && toMilli(from) < toMilli(until)) all.push_back({toMilli(from), toMilli(until), &cue, text.get()});
        }
    }
    std::stable_sort(all.begin(), all.end(), [](const Shown& a, const Shown& b) { return a.start < b.start; });
    return all;
}

bool alike(const AVCodecParameters* a, const AVCodecParameters* b) {
    return a->codec_id == b->codec_id && a->extradata_size == b->extradata_size && (!a->extradata_size || !memcmp(a->extradata, b->extradata, size_t(a->extradata_size)));
}

/** Writes lines of ASS as another codec does. */
class TextEncoder {
public:
    TextEncoder(AVCodecID id, const std::string& header, int width, int height) {
        const AVCodec* codec = avcodec_find_encoder(id);
        if (!codec) throw Error("This build cannot write such subtitles.");
        codec_.reset(avcodec_alloc_context3(codec));
        if (!codec_) throw std::bad_alloc();
        codec_->time_base = MILLI;
        codec_->width = width;
        codec_->height = height;
        codec_->subtitle_header = static_cast<uint8_t*>(av_mallocz(header.size() + 1));
        if (!codec_->subtitle_header) throw std::bad_alloc();
        memcpy(codec_->subtitle_header, header.data(), header.size());
        codec_->subtitle_header_size = int(header.size());
        check(avcodec_open2(codec_.get(), codec, nullptr), "Subtitles");
    }
    const AVCodecContext* context() const { return codec_.get(); }

    std::string encode(std::vector<std::string> lines) {
        // Each line of ASS is a text of its own, but here they become one.
        for (size_t i = 0; i + 1 < lines.size(); i++) lines[i] += "\\N";
        std::vector<AVSubtitleRect> rects(lines.size());
        std::vector<AVSubtitleRect*> pointers;
        for (size_t i = 0; i < lines.size(); i++) {
            rects[i].type = SUBTITLE_ASS;
            rects[i].ass = lines[i].data();
            pointers.push_back(&rects[i]);
        }
        AVSubtitle sub{};
        sub.num_rects = unsigned(pointers.size());
        sub.rects = pointers.data();
        const int size = lines.empty() ? 0 : avcodec_encode_subtitle(codec_.get(), buffer_.data(), int(buffer_.size()), &sub);
        return size > 0 ? std::string(reinterpret_cast<const char*>(buffer_.data()), size_t(size)) : "";
    }

private:
    CodecPtr codec_;
    std::vector<uint8_t> buffer_ = std::vector<uint8_t>(1 << 18);
};

/** ASS numbers its lines, and players take two with the same number for one. */
std::string renumbered(const std::string& line, size_t number) {
    const size_t comma = line.find(',');
    return comma == std::string::npos ? line : std::to_string(number) + line.substr(comma);
}

/** The fonts that a video brings for its ASS subtitles, unless the output has them already. */
void copyFonts(Output& out, const Source& from, std::set<std::string>& known) {
    const AVFormatContext* f = from.format().ctx.get();
    for (unsigned i = 0; i < f->nb_streams; i++) {
        const AVStream* st = f->streams[i];
        const auto *name = av_dict_get(st->metadata, "filename", nullptr, 0), *type = av_dict_get(st->metadata, "mimetype", nullptr, 0);
        if (st->codecpar->codec_type != AVMEDIA_TYPE_ATTACHMENT || !name || !type || !strstr(type->value, "font") || !known.insert(name->value).second) continue;
        AVStream* to = avformat_new_stream(out.mux(), nullptr);
        if (!to) throw std::bad_alloc();
        check(avcodec_parameters_copy(to->codecpar, st->codecpar), "Fonts");
        av_dict_set(&to->metadata, "filename", name->value, 0);
        av_dict_set(&to->metadata, "mimetype", type->value, 0);
    }
}

}  // namespace

SubtitleTracks::~SubtitleTracks() = default;

SubtitleTracks::SubtitleTracks(Output& out, const std::vector<Subtitles>& tracks, const Layout& layout, int width, int height) : out_(out) {
    if (!holdsText(out)) return;
    const bool mp4 = isMp4(out.container());
    std::set<std::string> fonts;
    std::set<const Source*> styled;
    for (auto& wanted : tracks) {
        const auto shown = shownIn(wanted, layout);
        if (shown.empty()) continue;
        const AVCodecParameters* first = shown[0].track->params();
        const bool same = std::all_of(shown.begin(), shown.end(), [&](const Shown& s) { return alike(s.track->params(), first); });
        const bool copies = same && (mp4 ? first->codec_id == AV_CODEC_ID_MOV_TEXT : first->codec_id == AV_CODEC_ID_ASS || first->codec_id == AV_CODEC_ID_SUBRIP);

        std::vector<std::pair<const TextTrack*, std::unique_ptr<TextDecoder>>> decoders;
        const auto linesOf = [&](const Shown& s) {
            auto d = std::find_if(decoders.begin(), decoders.end(), [&](auto& e) { return e.first == s.track; });
            if (d == decoders.end()) d = decoders.insert(d, {s.track, std::make_unique<TextDecoder>(*s.track)});
            return d->second->decode(*s.cue);
        };
        std::unique_ptr<TextEncoder> encoder;
        const auto encoded = [&](const std::vector<const Shown*>& texts) {
            std::vector<std::string> lines;
            for (const Shown* s : texts)
                for (auto& line : linesOf(*s)) lines.push_back(line);
            return encoder->encode(lines);
        };
        if (!copies) encoder = std::make_unique<TextEncoder>(mp4 ? AV_CODEC_ID_MOV_TEXT : AV_CODEC_ID_SUBRIP, TextDecoder(*shown[0].track).header(), width, height);

        Track track{};
        if (!mp4) {
            for (auto& s : shown) {
                std::string data = !copies ? encoded({&s}) : first->codec_id == AV_CODEC_ID_ASS ? renumbered(s.cue->data, track.texts.size()) : s.cue->data;
                if (!data.empty()) track.texts.push_back({s.start, s.end, std::move(data)});
            }
        } else {
            // MP4 shows one text at a time, and an empty one while there is none.
            std::set<int64_t> changes{0};
            for (auto& s : shown) changes.insert({s.start, s.end});
            std::vector<const Shown*> now;
            auto next = shown.begin();
            for (auto at = changes.begin(); std::next(at) != changes.end(); ++at) {
                std::erase_if(now, [&](const Shown* s) { return s->end <= *at; });
                for (; next != shown.end() && next->start <= *at; ++next) now.push_back(&*next);
                std::string data = now.empty() ? "" : copies && now.size() == 1 ? now[0]->cue->data : "";
                if (data.empty() && !now.empty()) {
                    if (!encoder) encoder = std::make_unique<TextEncoder>(AV_CODEC_ID_MOV_TEXT, TextDecoder(*shown[0].track).header(), width, height);
                    data = encoded(now);
                }
                track.texts.push_back({*at, *std::next(at), data.empty() ? std::string(2, '\0') : data});
            }
        }
        if (track.texts.empty()) continue;

        AVStream* to = track.stream = avformat_new_stream(out.mux(), nullptr);
        if (!to) throw std::bad_alloc();
        if (copies) check(avcodec_parameters_copy(to->codecpar, first), "Subtitles");
        else check(avcodec_parameters_from_context(to->codecpar, encoder->context()), "Subtitles");
        to->codecpar->codec_tag = 0;
        to->time_base = MILLI;
        to->disposition = wanted.isDefault ? AV_DISPOSITION_DEFAULT : 0;
        if (!wanted.language.empty()) av_dict_set(&to->metadata, "language", wanted.language.c_str(), 0);
        if (!wanted.name.empty()) av_dict_set(&to->metadata, "title", wanted.name.c_str(), 0);
        if (!mp4 && copies && first->codec_id == AV_CODEC_ID_ASS && wanted.added.empty())
            for (auto& part : layout.parts) styled.insert(part.segment.source.get());
        tracks_.push_back(std::move(track));
    }
    for (const Source* s : styled) copyFonts(out, *s, fonts);
}

void SubtitleTracks::writeUntil(int64_t time) {
    PacketPtr pkt;
    for (auto& t : tracks_)
        for (; t.next < t.texts.size() && av_rescale_q(t.texts[t.next].start, MILLI, NANO) <= time; t.next++) {
            const auto& text = t.texts[t.next];
            if (!pkt) pkt = newPacket();
            check(av_new_packet(pkt.get(), int(text.data.size())), "Subtitles");
            memcpy(pkt->data, text.data.data(), text.data.size());
            pkt->pts = pkt->dts = text.start;
            pkt->duration = text.end - text.start;
            pkt->flags |= AV_PKT_FLAG_KEY;
            av_packet_rescale_ts(pkt.get(), MILLI, t.stream->time_base);
            pkt->stream_index = t.stream->index;
            out_.write(pkt.get());
        }
}
