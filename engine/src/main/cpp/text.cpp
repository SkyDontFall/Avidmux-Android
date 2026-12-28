// SPDX-License-Identifier: GPL-3.0-or-later
#include "text.h"

#include <algorithm>
#include <cmath>
#include <cstdarg>
#include <cstring>
#include <fstream>
#include <iterator>
#include <locale>
#include <mutex>
#include <sstream>

#include "layers.h"
#include "source.h"
#include "subtitles.h"

extern "C" {
#include <ass/ass.h>
}

namespace {

std::mutex fontLock;
std::shared_ptr<const std::string> theFont;
/** The family name in the font file. Text that asks for another font gets this one. */
constexpr const char* FAMILY = "Noto Sans";

std::shared_ptr<const std::string> font() {
    std::lock_guard lock(fontLock);
    return theFont;
}

std::string readAll(const std::string& path) {
    std::ifstream in(path, std::ios::binary);
    if (!in) throw Error("The subtitle file cannot be read.");
    return {std::istreambuf_iterator<char>(in), std::istreambuf_iterator<char>()};
}

/** The text of a line of ASS: line breaks as \N, braces and backslashes as text. */
std::string escaped(const std::string& text) {
    std::string out;
    for (const char c : text) {
        if (c == '\n') out += "\\N";
        else if (c == '{' || c == '}') out += '\\', out += c;
        // An invisible word joiner after it, so that it does not start \N, \n or \h.
        else if (c == '\\') out += "\\\u2060";
        else if (c != '\r') out += c;
    }
    return out;
}

/** BGR, as ASS writes colors. */
unsigned bgr(uint32_t rgb) { return (rgb & 0xFF) << 16 | (rgb & 0xFF00) | (rgb >> 16 & 0xFF); }

}  // namespace

void useFont(std::string data) {
    auto f = std::make_shared<const std::string>(std::move(data));
    std::lock_guard lock(fontLock);
    theFont = std::move(f);
}

bool hasFont() { return font() != nullptr; }

double fontSizeOf(int size, double height) { return size * height / 1000.; }

std::string textScript(const std::vector<const Effects::Text*>& texts, Size output, double height) {
    std::ostringstream s;
    s.imbue(std::locale::classic());
    s << "[Script Info]\nScriptType: v4.00+\nPlayResX: " << output.width << "\nPlayResY: " << output.height
      << "\nScaledBorderAndShadow: yes\nWrapStyle: 0\n\n[V4+ Styles]\n"
      << "Format: Name, Fontname, Fontsize, PrimaryColour, SecondaryColour, OutlineColour, BackColour, Bold, Italic, Underline, StrikeOut, "
         "ScaleX, ScaleY, Spacing, Angle, BorderStyle, Outline, Shadow, Alignment, MarginL, MarginR, MarginV, Encoding\n"
      << "Style: Line," << FAMILY << ",50,&H00FFFFFF,&H00FFFFFF,&H00000000,&H00000000,0,0,0,0,100,100,0,0,1,0,0,2,0,0,0,1\n"
      // A box behind the text, of black that lets a third of the picture through.
      << "Style: Box," << FAMILY << ",50,&H00FFFFFF,&H00FFFFFF,&H55000000,&H55000000,0,0,0,0,100,100,0,0,3,0,0,2,0,0,0,1\n\n"
      << "[Events]\nFormat: Layer, Start, End, Style, Name, MarginL, MarginR, MarginV, Effect, Text\n";
    for (size_t i = 0; i < texts.size(); i++) {
        const Effects::Text& t = *texts[i];
        const double size = fontSizeOf(t.size, height ? height : output.height);
        const double edge = t.edge == Effects::Text::Edge::Outline ? std::max(1., size * 0.05) : t.edge == Effects::Text::Edge::Box ? size * 0.2 : 0;
        char color[16];
        snprintf(color, sizeof color, "%06X", bgr(t.color));
        s << "Dialogue: " << i << ",0:00:00.00,9:59:59.00," << (t.edge == Effects::Text::Edge::Box ? "Box" : "Line") << ",,0,0,0,,{\\an" << t.align
          << "\\pos(" << t.x * output.width << "," << t.y * output.height << ")\\fs" << size << "\\c&H" << color << "&\\bord" << edge << "}"
          << escaped(t.text) << "\n";
    }
    return s.str();
}

struct TextLayer::Library {
    ASS_Library* library = nullptr;
    ASS_Renderer* texts = nullptr;
    ASS_Renderer* subtitles = nullptr;
    ~Library() {
        if (texts) ass_renderer_done(texts);
        if (subtitles) ass_renderer_done(subtitles);
        if (library) ass_library_done(library);
    }
};

static ASS_Renderer* rendererFor(ASS_Library* library, Size size, double scale) {
    ASS_Renderer* r = ass_renderer_init(library);
    if (!r) throw std::bad_alloc();
    ass_set_frame_size(r, size.width, size.height);
    ass_set_storage_size(r, size.width, size.height);
    ass_set_shaper(r, ASS_SHAPING_COMPLEX);
    ass_set_hinting(r, ASS_HINTING_NONE);
    ass_set_font_scale(r, scale);
    ass_set_fonts(r, nullptr, FAMILY, ASS_FONTPROVIDER_NONE, nullptr, 0);
    return r;
}

std::unique_ptr<TextLayer::Library> TextLayer::open() {
    const auto data = font();
    if (!data) throw Error("The font for text is missing.");
    auto lib = std::make_unique<Library>();
    lib->library = ass_library_init();
    if (!lib->library) throw std::bad_alloc();
    ass_set_message_cb(lib->library, [](int, const char*, va_list, void*) {}, nullptr);
    ass_add_font(lib->library, FAMILY, data->data(), int(data->size()));
    return lib;
}

FramePtr TextLayer::picture(const Effects::Text& text, Size output, double scale) {
    // Lines break where they do in the output, but text may be higher than that, as it can move through it.
    // shortcut: what is more than 4 outputs high is cut off, draw long texts in parts if somebody needs them.
    const Size all{std::max(2, 2 * int(std::lround(output.width * scale / 2))), std::max(2, 4 * 2 * int(std::lround(output.height * scale / 2)))};
    const auto lib = open();
    lib->texts = rendererFor(lib->library, all, 1);
    std::string script = textScript({&text}, all, output.height * scale);
    const std::unique_ptr<ASS_Track, void (*)(ASS_Track*)> track(ass_read_memory(lib->library, script.data(), script.size(), nullptr), ass_free_track);
    if (!track) throw Error("The text cannot be drawn.");
    const ASS_Image* images = ass_render_frame(lib->texts, track.get(), 0, nullptr);
    int w = 1, h = 1;  // from the middle
    for (const ASS_Image* i = images; i; i = i->next)
        if (i->w > 0 && i->h > 0)
            w = std::max({w, all.width / 2 - i->dst_x, i->dst_x + i->w - all.width / 2}), h = std::max({h, all.height / 2 - i->dst_y, i->dst_y + i->h - all.height / 2});
    // The middle of the output is at an even place, so the corner has to be at one too, or the text would move by a sample.
    w += w % 2, h += h % 2;
    FramePtr f = newFrame();
    f->format = AV_PIX_FMT_RGBA, f->width = 2 * w, f->height = 2 * h, f->color_range = AVCOL_RANGE_JPEG, f->colorspace = AVCOL_SPC_RGB;
    check(av_frame_get_buffer(f.get(), 0), "Text");
    memset(f->data[0], 0, size_t(f->linesize[0]) * f->height);
    for (const ASS_Image* i = images; i; i = i->next) {
        const int color[4] = {int(i->color >> 24), int(i->color >> 16 & 255), int(i->color >> 8 & 255), 255}, opacity = 255 - int(i->color & 255);
        for (int y = 0; y < i->h; y++) {
            uint8_t* px = f->data[0] + int64_t(i->dst_y + y - (all.height / 2 - h)) * f->linesize[0] + 4 * int64_t(i->dst_x - (all.width / 2 - w));
            for (int x = 0; x < i->w; x++, px += 4) {
                const int share = i->bitmap[int64_t(y) * i->stride + x] * opacity;
                for (int c = 0; c < 4; c++) px[c] = uint8_t((px[c] * (65025 - share) + color[c] * share + 32512) / 65025);
            }
        }
    }
    return f;
}

TextLayer::TextLayer(const Effects& effects, const Source& source, Size output, const Colors& colors)
    : size_(output), colors_(colors), texts_(effects.texts), shown_(effects.texts.size(), false) {
    if (texts_.empty() && !effects.subtitles.on()) return;
    if (effects.subtitles.on() && (effects.subtitles.size < 10 || effects.subtitles.size > 400)) throw Error("Subtitles can be from 10 to 400 percent large.");
    lib_ = open();
    if (!texts_.empty()) lib_->texts = rendererFor(lib_->library, output, 1);
    if (!effects.subtitles.on()) return;
    std::shared_ptr<const TextTrack> track;
    if (!effects.subtitles.file.empty()) {
        track = TextTrack::read(readAll(effects.subtitles.file));
        // As for a subtitle file that is written into the output: its times count as the player counts.
        offset_ = playerStart(source) * 1000;
    } else if (effects.subtitles.track < int(source.texts().size())) track = source.texts()[size_t(effects.subtitles.track)];
    else throw Error("The video has no such subtitles.");
    lib_->subtitles = rendererFor(lib_->library, output, effects.subtitles.size / 100.);
    subtitles_ = ass_new_track(lib_->library);
    if (!subtitles_) throw std::bad_alloc();
    TextDecoder decoder(*track);
    std::string header = decoder.header();
    ass_process_codec_private(subtitles_, header.data(), int(header.size()));
    for (const Cue& cue : track->cues()) {
        const long long start = cue.start / 1000000, length = (cue.end - cue.start) / 1000000;
        for (std::string& line : decoder.decode(cue)) ass_process_chunk(subtitles_, line.data(), int(line.size()), start, length);
    }
}

TextLayer::~TextLayer() {
    if (textTrack_) ass_free_track(textTrack_);
    if (subtitles_) ass_free_track(subtitles_);
}

void TextLayer::putImages(AVFrame* f, const ASS_Image* images) const {
    for (const ASS_Image* i = images; i; i = i->next)
        if (i->w > 0 && i->h > 0)
            Layer::shares(i->dst_x, i->dst_y, i->w, i->h, i->bitmap, i->stride, 255 - int(i->color & 0xFF), i->color >> 8, size_, colors_).put(f);
}

bool TextLayer::put(AVFrame* f, int64_t time, int64_t pts) {
    bool drew = false;
    if (!texts_.empty()) {
        std::vector<bool> shown(texts_.size());
        std::vector<const Effects::Text*> now;
        for (size_t i = 0; i < texts_.size(); i++)
            if ((shown[i] = texts_[i].span.has(time))) now.push_back(&texts_[i]);
        // The track changes only where a text starts or ends.
        if (shown != shown_ || !textTrack_) {
            if (textTrack_) ass_free_track(textTrack_), textTrack_ = nullptr;
            std::string script = textScript(now, size_);
            textTrack_ = ass_read_memory(lib_->library, script.data(), script.size(), nullptr);
            if (!textTrack_) throw Error("The text cannot be drawn.");
            shown_ = shown;
        }
        if (!now.empty()) {
            const ASS_Image* images = ass_render_frame(lib_->texts, textTrack_, 0, nullptr);
            putImages(f, images);
            drew = images != nullptr;
        }
    }
    if (subtitles_ && pts - offset_ >= 0) {
        const ASS_Image* images = ass_render_frame(lib_->subtitles, subtitles_, (pts - offset_) / 1000000, nullptr);
        putImages(f, images);
        drew = drew || images;
    }
    return drew;
}
