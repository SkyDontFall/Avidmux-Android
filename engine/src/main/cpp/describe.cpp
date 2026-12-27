// SPDX-License-Identifier: GPL-3.0-or-later
#include "describe.h"

#include <algorithm>
#include <cstdio>
#include <cstring>

#include "decoder.h"
#include "output.h"

extern "C" {
#include <libavutil/dovi_meta.h>
#include <libavutil/mastering_display_metadata.h>
}

/** The length of the UTF-8 character that starts here and its value, or 0 if there is none. */
static int utf8At(const std::string& s, size_t i, uint32_t& value) {
    const auto at = [&](size_t n) { return n < s.size() ? static_cast<unsigned char>(s[n]) : 0u; };
    const unsigned first = at(i);
    const int length = first < 0x80 ? 1 : first >> 5 == 6 ? 2 : first >> 4 == 14 ? 3 : first >> 3 == 30 ? 4 : 0;
    if (!length) return 0;
    value = length == 1 ? first : first & (0x7F >> length);
    for (int n = 1; n < length; n++) {
        if ((at(i + n) & 0xC0) != 0x80) return 0;
        value = value << 6 | (at(i + n) & 0x3F);
    }
    constexpr uint32_t LEAST[] = {0, 0, 0x80, 0x800, 0x10000};
    return value < LEAST[length] || value > 0x10FFFF || (value >= 0xD800 && value < 0xE000) ? 0 : length;
}

std::string quote(const std::string& s) {
    // The characters 0x80 to 0x9F of Windows-1252. The others have the numbers of Unicode.
    constexpr uint16_t WINDOWS[] = {0x20AC, 0x81,   0x201A, 0x0192, 0x201E, 0x2026, 0x2020, 0x2021, 0x02C6, 0x2030, 0x0160,
                                    0x2039, 0x0152, 0x8D,   0x017D, 0x8F,   0x90,   0x2018, 0x2019, 0x201C, 0x201D, 0x2022,
                                    0x2013, 0x2014, 0x02DC, 0x2122, 0x0161, 0x203A, 0x0153, 0x9D,   0x017E, 0x0178};
    uint32_t c = 0;
    bool utf8 = true;
    for (size_t i = 0; i < s.size() && utf8;) {
        const int n = utf8At(s, i, c);
        utf8 = n > 0;
        i += size_t(n);
    }
    std::string r = "\"";
    for (size_t i = 0; i < s.size();) {
        if (utf8) i += size_t(utf8At(s, i, c));
        else c = static_cast<unsigned char>(s[i++]), c = c >= 0x80 && c < 0xA0 ? WINDOWS[c - 0x80] : c;
        char hex[16];
        if (c == '"' || c == '\\') (r += '\\') += char(c);
        else if (c >= 32 && c < 127) r += char(c);
        else if (c < 0x10000) r += (snprintf(hex, sizeof hex, "\\u%04x", unsigned(c)), hex);
        else r += (snprintf(hex, sizeof hex, "\\u%04x\\u%04x", unsigned(0xD7C0 + (c >> 10)), unsigned(0xDC00 | (c & 0x3FF))), hex);
    }
    return r + '"';
}

/** Collects the fields of a JSON object, or the entries of a list. */
struct Json {
    std::string text;
    Json& raw(const char* key, const std::string& value) {
        if (!text.empty()) text += ',';
        if (key) text += '"' + std::string(key) + "\":";
        text += value;
        return *this;
    }
    Json& put(const char* key, const char* value) { return raw(key, quote(value ? value : "")); }
    Json& put(const char* key, const std::string& value) { return raw(key, quote(value)); }
    Json& put(const char* key, bool value) { return raw(key, value ? "true" : "false"); }
    Json& put(const char* key, int value) { return raw(key, std::to_string(value)); }
    Json& put(const char* key, int64_t value) { return raw(key, std::to_string(value)); }
    Json& put(const char* key, double value) { return raw(key, std::to_string(value)); }
    Json& add(const Json& object) { return raw(nullptr, object.object()); }
    std::string object() const { return '{' + text + '}'; }
    std::string list() const { return '[' + text + ']'; }
};

static const char* tagOf(const AVDictionary* tags, const char* key) {
    const AVDictionaryEntry* e = av_dict_get(tags, key, nullptr, 0);
    return e ? e->value : "";
}

/** The name of a track. MP4 has its own word for that. */
static const char* nameOf(const AVStream* st) {
    const char* title = tagOf(st->metadata, "title");
    return *title ? title : tagOf(st->metadata, "name");
}

/** The audio tracks as a JSON array. */
static std::string describeTracks(const Media& media) {
    Json all;
    for (int t = 0; const AVStream* a = media.soundStream(t); t++) {
        const AVCodecParameters* par = a->codecpar;
        char layout[64] = "";
        av_channel_layout_describe(&par->ch_layout, layout, sizeof layout);
        const AVCodecDescriptor* kind = avcodec_descriptor_get(par->codec_id);
        const bool lossless = kind && !(kind->props & AV_CODEC_PROP_LOSSY);
        Json one;
        one.put("codec", avcodec_get_name(par->codec_id)).put("channels", par->ch_layout.nb_channels).put("sampleRate", par->sample_rate);
        one.put("language", tagOf(a->metadata, "language")).put("layout", layout).put("bitrate", std::max<int64_t>(0, par->bit_rate));
        one.put("bits", !lossless ? 0 : par->bits_per_raw_sample > 0 ? par->bits_per_raw_sample : par->bits_per_coded_sample);
        one.put("default", (a->disposition & AV_DISPOSITION_DEFAULT) != 0).put("name", nameOf(a));
        all.add(one);
    }
    return all.list();
}

/** Whether this track only holds the names or pictures of the chapters, which are known already. */
static bool isForChapters(const AVFormatContext* ctx, const AVStream* st) {
    return ctx->nb_chapters && (st->codecpar->codec_id == AV_CODEC_ID_BIN_DATA || st->disposition & AV_DISPOSITION_TIMED_THUMBNAILS);
}

/** Says how much text there is, how it starts, whether it has a place in it, and something that is the same for the same styles. */
static void describeCues(Json& to, const TextTrack& track) {
    to.put("cues", int(track.cues().size())).put("begin", track.cues().empty() ? "" : track.plain(track.cues()[0])).put("place", track.tellsPlace());
    const AVCodecParameters* par = track.params();
    const std::string styles(reinterpret_cast<const char*>(par->extradata), size_t(par->extradata_size));
    to.put("styles", styles.empty() ? "" : std::to_string(std::hash<std::string>{}(styles)));
}

std::string describeSubtitles(const TextTrack& track) {
    Json all;
    describeCues(all.put("codec", avcodec_get_name(track.params()->codec_id)), track);
    return all.object();
}

/** All tracks but the video and the sound: subtitles, data, pictures and more videos. */
static std::string describeOthers(const Source& s) {
    const AVFormatContext* ctx = s.format().ctx.get();
    std::vector<const AVStream*> known{s.video()};
    for (int t = 0; const AVStream* a = s.soundStream(t); t++) known.push_back(a);
    Json all;
    size_t text = 0;
    for (unsigned i = 0; i < ctx->nb_streams; i++) {
        const AVStream* st = ctx->streams[i];
        const TextTrack* cues = TextTrack::isText(st) && text < s.texts().size() ? s.texts()[text++].get() : nullptr;
        if (std::find(known.begin(), known.end(), st) != known.end() || isForChapters(ctx, st)) continue;
        const AVCodecParameters* par = st->codecpar;
        const AVCodecDescriptor* kind = avcodec_descriptor_get(par->codec_id);
        const char* type = av_get_media_type_string(par->codec_type);
        std::string mark;
        for (int n = 0; n < 4; n++)
            if (const char c = char(par->codec_tag >> 8 * n); c >= 32 && c < 127) mark += c;
        Json one;
        one.put("type", st->disposition & AV_DISPOSITION_ATTACHED_PIC ? "picture" : type ? type : "unknown");
        one.put("codec", kind ? kind->name : "").put("mark", mark).put("default", (st->disposition & AV_DISPOSITION_DEFAULT) != 0);
        if (cues) describeCues(one, *cues);
        one.put("language", tagOf(st->metadata, "language")).put("name", nameOf(st)).put("file", tagOf(st->metadata, "filename"));
        all.add(one);
    }
    return all.list();
}

/** What the file says about itself, and about its tracks, which have numbers from 0 on. */
static std::string describeTags(const AVFormatContext* ctx) {
    Json all;
    const auto collect = [&](const AVDictionary* tags, int track) {
        for (const AVDictionaryEntry* e = nullptr; (e = av_dict_iterate(tags, e));)
            if (*e->value) all.add(Json().put("key", e->key).put("value", e->value).put("track", track));
    };
    collect(ctx->metadata, -1);
    for (unsigned i = 0; i < ctx->nb_programs; i++) collect(ctx->programs[i]->metadata, -1);
    for (unsigned i = 0; i < ctx->nb_streams; i++)
        if (!isForChapters(ctx, ctx->streams[i])) collect(ctx->streams[i]->metadata, int(i));
    return all.list();
}

/** When each chapter starts, in microseconds after frame 0, and its name. */
static std::string describeChapters(const Source& s) {
    const AVFormatContext* ctx = s.format().ctx.get();
    const int64_t zero = av_rescale_q(s.frame(0).pts, s.video()->time_base, AV_TIME_BASE_Q);
    Json all;
    for (unsigned i = 0; i < ctx->nb_chapters; i++) {
        const AVChapter* c = ctx->chapters[i];
        all.add(Json().put("startUs", av_rescale_q(c->start, c->time_base, AV_TIME_BASE_Q) - zero).put("name", tagOf(c->metadata, "title")));
    }
    return all.list();
}

std::string describe(const Source& s) {
    const AVFormatContext* ctx = s.format().ctx.get();
    const AVStream* st = s.video();
    const AVCodecParameters* par = st->codecpar;
    int64_t bytes = 0;
    for (auto& p : s.packets()) bytes += p.size;
    const double seconds = (s.frameEnd(s.frameCount() - 1) - s.frame(0).pts) * av_q2d(st->time_base);
    // Where frame 0 sits on ExoPlayer's clock.
    const int64_t offset = av_rescale_q(s.frame(0).pts, st->time_base, AV_TIME_BASE_Q) - playerStart(s);
    const char* transfer = av_color_transfer_name(par->color_trc);
    Json all;
    all.put("container", s.images() ? "images" : ctx->iformat->name).put("codec", avcodec_get_name(par->codec_id));
    all.put("width", par->width).put("height", par->height).put("rotation", s.rotation()).put("pixelAspect", av_q2d(pixelAspect(s)));
    all.put("bitDepth", s.bitDepth()).put("transfer", transfer ? transfer : "unknown").put("profile", par->profile);
    // What the file says, without looking at a picture.
    all.put("interlaced", par->field_order > AV_FIELD_PROGRESSIVE);
    all.put("pixels", av_get_pix_fmt_name(static_cast<AVPixelFormat>(par->format)));
    all.put("videoBitrate", int64_t(seconds > 0 ? bytes * 8 / seconds : 0)).put("playerOffsetUs", offset);
    all.raw("audio", describeTracks(s)).raw("others", describeOthers(s)).raw("tags", describeTags(ctx)).raw("chapters", describeChapters(s));
    return all.object();
}

std::string describeSound(const Media& media) {
    int64_t longest = 0;
    for (int t = 0; t < media.soundTracks(); t++) longest = std::max(longest, media.extent(t).end - media.extent(t).start);
    return Json().put("durationUs", longest / 1000).raw("audio", describeTracks(media)).object();
}

/** The level as the standards write it, such as 4.1. */
static std::string levelText(const AVCodecParameters* par) {
    if (par->level <= 0) return "";
    char text[16] = "";
    switch (par->codec_id) {
        case AV_CODEC_ID_H264: snprintf(text, sizeof text, "%g", par->level / 10.); break;
        case AV_CODEC_ID_HEVC: snprintf(text, sizeof text, "%g", par->level / 30.); break;
        case AV_CODEC_ID_AV1: snprintf(text, sizeof text, "%d.%d", 2 + (par->level >> 2), par->level & 3); break;
        default: break;
    }
    return text;
}

std::string describeDetails(const Source& s) {
    const AVFormatContext* ctx = s.format().ctx.get();
    const AVCodecParameters* par = s.video()->codecpar;
    const auto text = [](const char* name) { return name && strcmp(name, "unknown") && strcmp(name, "unspecified") ? name : ""; };
    Json all;
    all.put("format", s.images() ? "" : ctx->iformat->long_name);
    all.put("profile", avcodec_profile_name(par->codec_id, par->profile)).put("level", levelText(par));

    // The frame knows best, as not every file repeats what the video says.
    FrameDecoder decoder(s);
    const AVFrame* f = decoder.get(0);
    all.put("pixels", av_get_pix_fmt_name(static_cast<AVPixelFormat>(f->format)));
    all.put("range", text(av_color_range_name(f->color_range))).put("primaries", text(av_color_primaries_name(f->color_primaries)));
    all.put("transfer", text(av_color_transfer_name(f->color_trc))).put("matrix", text(av_color_space_name(f->colorspace)));
    all.put("interlaced", (f->flags & AV_FRAME_FLAG_INTERLACED) != 0);
    all.put("hdr10plus", av_frame_get_side_data(f, AV_FRAME_DATA_DYNAMIC_HDR_PLUS) != nullptr);

    const auto fromFile = [&](AVPacketSideDataType type, size_t size) -> const uint8_t* {
        const auto* sd = av_packet_side_data_get(par->coded_side_data, par->nb_coded_side_data, type);
        return sd && sd->size >= size ? sd->data : nullptr;
    };
    const auto fromFrame = [&](AVFrameSideDataType type) -> const uint8_t* {
        const auto* sd = av_frame_get_side_data(f, type);
        return sd ? sd->data : nullptr;
    };
    const uint8_t* screen = fromFile(AV_PKT_DATA_MASTERING_DISPLAY_METADATA, 1);
    if (!screen) screen = fromFrame(AV_FRAME_DATA_MASTERING_DISPLAY_METADATA);
    if (const auto* m = reinterpret_cast<const AVMasteringDisplayMetadata*>(screen); m && m->has_luminance)
        all.put("screenMax", av_q2d(m->max_luminance)).put("screenMin", av_q2d(m->min_luminance));
    const uint8_t* light = fromFile(AV_PKT_DATA_CONTENT_LIGHT_LEVEL, 1);
    if (!light) light = fromFrame(AV_FRAME_DATA_CONTENT_LIGHT_LEVEL);
    if (const auto* l = reinterpret_cast<const AVContentLightMetadata*>(light); l && l->MaxCLL)
        all.put("brightest", int(l->MaxCLL)).put("average", int(l->MaxFALL));
    if (const auto* d = reinterpret_cast<const AVDOVIDecoderConfigurationRecord*>(fromFile(AV_PKT_DATA_DOVI_CONF, 9)))
        all.put("dolbyVision", int(d->dv_profile)).put("dolbyBase", int(d->dv_bl_signal_compatibility_id));

    Json sounds;
    for (int t = 0; const AVStream* a = s.soundStream(t); t++) sounds.put(nullptr, avcodec_profile_name(a->codecpar->codec_id, a->codecpar->profile));
    return all.raw("sounds", sounds.list()).object();
}
