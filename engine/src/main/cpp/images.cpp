// SPDX-License-Identifier: GPL-3.0-or-later
#include "images.h"

#include <algorithm>
#include <cmath>
#include <cstring>
#include <fstream>
#include <iterator>
#include <unistd.h>

#include "render.h"

namespace {

/** Which kind of picture a file starts like. Its name may say something else. */
AVCodecID kindOf(const uint8_t* d, int size) {
    auto starts = [&](const char* with, int n, int at = 0) { return size >= at + n && !memcmp(d + at, with, n); };
    if (starts("\x89PNG\r\n\x1a\n", 8)) return AV_CODEC_ID_PNG;
    if (starts("\xFF\xD8\xFF", 3)) return AV_CODEC_ID_MJPEG;
    if (starts("RIFF", 4) && starts("WEBP", 4, 8)) return AV_CODEC_ID_WEBP;
    if (starts("BM", 2)) return AV_CODEC_ID_BMP;
    if (starts("II*\0", 4) || starts("MM\0*", 4)) return AV_CODEC_ID_TIFF;
    return AV_CODEC_ID_NONE;
}

/** Writes the boxes of a MOV file. */
struct Boxes {
    std::string data;

    void number(uint64_t v, int bytes) {
        for (int i = bytes - 1; i >= 0; i--) data.push_back(static_cast<char>(v >> (8 * i)));
    }
    void zeros(int n) { data.append(n, '\0'); }
    template <class F>
    void box(const char* type, F content) {
        const size_t at = data.size();
        zeros(4);
        data.append(type, 4);
        content();
        const uint32_t size = static_cast<uint32_t>(data.size() - at);
        for (int i = 0; i < 4; i++) data[at + i] = static_cast<char>(size >> (24 - 8 * i));
    }
};

/** What a MOV file has in front of the pictures: one track, all of them in one chunk. The size of the frame is left out. */
std::string mov(const std::vector<int64_t>& sizes, int timescale, int64_t length, int64_t total, int64_t firstPlace) {
    const uint64_t n = sizes.size();
    Boxes b;
    auto matrix = [&] { for (int i = 0; i < 9; i++) b.number(i == 8 ? 0x40000000 : i % 4 ? 0 : 0x10000, 4); };
    b.box("ftyp", [&] { b.data += "qt  "; b.zeros(4); b.data += "qt  "; });
    b.box("moov", [&] {
        b.box("mvhd", [&] {
            b.number(1, 1), b.zeros(3 + 16), b.number(timescale, 4), b.number(n * length, 8);
            b.number(0x10000, 4), b.number(0x100, 2), b.zeros(10), matrix(), b.zeros(24), b.number(2, 4);
        });
        b.box("trak", [&] {
            b.box("tkhd", [&] {
                b.number(1, 1), b.number(3, 3), b.zeros(16), b.number(1, 4), b.zeros(4), b.number(n * length, 8);
                b.zeros(16), matrix(), b.zeros(8);
            });
            b.box("mdia", [&] {
                b.box("mdhd", [&] { b.number(1, 1), b.zeros(3 + 16), b.number(timescale, 4), b.number(n * length, 8), b.number(0x55C4, 2), b.zeros(2); });
                b.box("hdlr", [&] { b.zeros(4); b.data += "mhlrvide"; b.zeros(13); });
                b.box("minf", [&] {
                    b.box("vmhd", [&] { b.number(1, 4), b.zeros(8); });
                    b.box("dinf", [&] { b.box("dref", [&] { b.zeros(4), b.number(1, 4), b.box("alis", [&] { b.number(1, 4); }); }); });
                    b.box("stbl", [&] {
                        b.box("stsd", [&] {
                            b.zeros(4), b.number(1, 4);
                            // The real codec is given to the demuxer separately.
                            b.box("jpeg", [&] {
                                b.zeros(6), b.number(1, 2), b.zeros(16), b.zeros(4), b.number(72 << 16, 4), b.number(72 << 16, 4);
                                b.zeros(4), b.number(1, 2), b.zeros(32), b.number(24, 2), b.number(0xFFFF, 2);
                            });
                        });
                        b.box("stts", [&] { b.zeros(4), b.number(1, 4), b.number(n, 4), b.number(length, 4); });
                        b.box("stsc", [&] { b.zeros(4), b.number(1, 4), b.number(1, 4), b.number(n, 4), b.number(1, 4); });
                        b.box("stsz", [&] { b.zeros(8), b.number(n, 4); for (int64_t s : sizes) b.number(s, 4); });
                        b.box("co64", [&] { b.zeros(4), b.number(1, 4), b.number(firstPlace, 8); });
                    });
                });
            });
        });
    });
    b.number(1, 4);
    b.data += "mdat";
    b.number(16 + total, 8);
    return b.data;
}

FramePtr picture(AVPixelFormat format, int w, int h) {
    FramePtr f = newFrame();
    f->format = format;
    f->width = w;
    f->height = h;
    check(av_frame_get_buffer(f.get(), 0), "Picture");
    return f;
}

constexpr int CAREFUL = SWS_BICUBIC | SWS_ACCURATE_RND | SWS_FULL_CHR_H_INT | SWS_FULL_CHR_H_INP;

FramePtr converted(const AVFrame* f, AVPixelFormat format, int w, int h, AVColorSpace matrix = AVCOL_SPC_RGB, bool fullRange = true) {
    FramePtr to = picture(format, w, h);
    const SwsPtr sws = openScaler(f, w, h, format, CAREFUL, matrix, fullRange);
    check(sws_scale(sws.get(), f->data, f->linesize, 0, f->height, to->data, to->linesize), "Converting a picture");
    return to;
}

/** Puts RGBA on black: what is transparent turns black, and nothing is transparent any more. */
template <typename T>
void onBlack(AVFrame* f) {
    constexpr uint32_t top = T(~T(0));
    for (int y = 0; y < f->height; y++) {
        T* p = reinterpret_cast<T*>(f->data[0] + int64_t(y) * f->linesize[0]);
        for (int x = 0; x < f->width; x++, p += 4) {
            for (int c = 0; c < 3; c++) p[c] = T((uint64_t(p[c]) * p[3] + top / 2) / top);
            p[3] = T(top);
        }
    }
}

/** Turns and mirrors packed pixels as this display matrix says, which is one of the 8 that Exif knows. */
FramePtr turned(const AVFrame* f, const int32_t* m, int bytes) {
    const int a = (m[0] > 0) - (m[0] < 0), b = (m[1] > 0) - (m[1] < 0), c = (m[3] > 0) - (m[3] < 0), d = (m[4] > 0) - (m[4] < 0);
    if (a * a + b * b != 1 || c * c + d * d != 1 || a * a + c * c != 1) return nullptr;
    const bool side = b;
    FramePtr to = picture(static_cast<AVPixelFormat>(f->format), side ? f->height : f->width, side ? f->width : f->height);
    const int left = a < 0 || c < 0 ? to->width - 1 : 0, up = b < 0 || d < 0 ? to->height - 1 : 0;
    for (int y = 0; y < f->height; y++) {
        const uint8_t* from = f->data[0] + int64_t(y) * f->linesize[0];
        for (int x = 0; x < f->width; x++, from += bytes)
            memcpy(to->data[0] + int64_t(up + x * b + y * d) * to->linesize[0] + int64_t(left + x * a + y * c) * bytes, from, bytes);
    }
    return to;
}

/** In which direction a picture is shown, if not as it is stored. */
const int32_t* directionOf(const AVFrame* f) {
    const AVFrameSideData* sd = av_frame_get_side_data(f, AV_FRAME_DATA_DISPLAYMATRIX);
    if (!sd || sd->size < 9 * sizeof(int32_t)) return nullptr;
    const auto* m = reinterpret_cast<const int32_t*>(sd->data);
    return m[0] > 0 && !m[1] && !m[3] && m[4] > 0 ? nullptr : m;
}

const AVPixFmtDescriptor* formatOf(const AVFrame* f) { return av_pix_fmt_desc_get(static_cast<AVPixelFormat>(f->format)); }

bool isYuv(const AVFrame* f) {
    const AVPixFmtDescriptor* d = formatOf(f);
    return d->nb_components >= 3 && !(d->flags & (AV_PIX_FMT_FLAG_RGB | AV_PIX_FMT_FLAG_PAL));
}

bool isDeep(const AVFrame* f) { return formatOf(f)->comp[0].depth > 8; }

/** Decoders of pictures without a color matrix do not always say that these use the full range. */
void stateRange(AVFrame* f) {
    if (isYuv(f)) return;
    f->color_range = AVCOL_RANGE_JPEG;
    if (formatOf(f)->flags & (AV_PIX_FMT_FLAG_RGB | AV_PIX_FMT_FLAG_PAL)) f->colorspace = AVCOL_SPC_RGB;
}

/** The picture as RGBA with 8 or 16 bits, upright and without transparency. */
FramePtr flat(const AVFrame* f) {
    const bool deep = isDeep(f);
    FramePtr rgba = converted(f, deep ? AV_PIX_FMT_RGBA64 : AV_PIX_FMT_RGBA, f->width, f->height);
    if (formatOf(f)->flags & (AV_PIX_FMT_FLAG_ALPHA | AV_PIX_FMT_FLAG_PAL)) deep ? onBlack<uint16_t>(rgba.get()) : onBlack<uint8_t>(rgba.get());
    if (const int32_t* m = directionOf(f))
        if (FramePtr upright = turned(rgba.get(), m, deep ? 8 : 4)) rgba = std::move(upright);
    rgba->color_range = AVCOL_RANGE_JPEG;
    rgba->colorspace = AVCOL_SPC_RGB;
    return rgba;
}

}  // namespace

class Images::Reader : public Io {
public:
    explicit Reader(const Images& images) : Io(false), images_(images) {}
    ~Reader() override { leave(); }

    int64_t size() const override { return images_.places_.back(); }

private:
    int readFrom(int64_t at, uint8_t* buf, int size) override {
        const auto& places = images_.places_;
        if (at < places.front()) {
            size = static_cast<int>(std::min<int64_t>(size, places.front() - at));
            memcpy(buf, images_.header_.data() + at, size);
            return size;
        }
        if (at >= places.back()) return 0;
        const int i = static_cast<int>(std::upper_bound(places.begin(), places.end(), at) - places.begin()) - 1;
        if (i != open_) {
            leave();
            open_ = i;
            const int fd = images_.openPicture(i);
            if (fd >= 0) {
                try {
                    file_ = std::make_unique<FdIo>(fd, false);
                } catch (const Error&) {
                    // A stream that cannot be rewound counts as missing.
                }
                close(fd);
            }
            // One that has changed since the folder was read may still look right in part.
            if (file_ && file_->size() != images_.sizes_[i]) file_.reset();
        }
        size = static_cast<int>(std::min<int64_t>(size, places[i + 1] - at));
        // Missing pictures must not keep anyone from using the others. Zeros are no picture, so decoding this one will fail.
        const int64_t from = at - places[i];
        const int n = file_ ? readPart(from, buf, size) : 0;
        if (n > 0) return n;
        file_.reset();
        memset(buf, 0, size);
        return size;
    }

    int readPart(int64_t from, uint8_t* buf, int size) {
        AVIOContext* io = file_->context();
        return avio_seek(io, from, SEEK_SET) < 0 ? 0 : avio_read(io, buf, size);
    }

    void leave() {
        file_.reset();
        open_ = -1;
    }

    const Images& images_;
    int open_ = -1;
    std::unique_ptr<FdIo> file_;
};

Images::Images(std::vector<std::string> names, std::vector<int64_t> sizes, AVRational rate, std::function<int(int)> open)
    : names_(std::move(names)), sizes_(std::move(sizes)), open_(std::move(open)) {
    if (sizes_.empty() || names_.size() != sizes_.size() || rate.num <= 0 || rate.den <= 0) throw Error("There are no pictures to open.");
    int64_t total = 0;
    for (size_t i = 0; i < sizes_.size(); i++) {
        if (sizes_[i] <= 0 || sizes_[i] >= INT32_MAX) throw Error("“" + names_[i] + "” is empty or too large.");
        total += sizes_[i];
    }
    // Fine enough to start sound and other videos where they belong.
    const int finer = std::max(1, 10000 / rate.num);
    timescale_ = rate.num * finer;
    length_ = int64_t(rate.den) * finer;
    const int64_t first = static_cast<int64_t>(mov(sizes_, timescale_, length_, total, 0).size());
    header_ = mov(sizes_, timescale_, length_, total, first);
    places_.reserve(sizes_.size() + 1);
    places_.push_back(first);
    for (int64_t s : sizes_) places_.push_back(places_.back() + s);

    uint8_t start[16] = {};
    const auto io = read();
    if (avio_seek(io->context(), first, SEEK_SET) >= 0) codec_ = kindOf(start, avio_read(io->context(), start, sizeof start));
    if (codec_ == AV_CODEC_ID_NONE) throw Error("“" + names_[0] + "” is not a PNG, JPEG, WebP, BMP or TIFF picture, or it cannot be read.");
}

int Images::openPicture(int i) const { return open_(i); }

std::unique_ptr<Io> Images::read() const { return std::make_unique<Reader>(*this); }

void Images::setLook(const AVFrame* first) {
    FramePtr f = newFrame();
    check(av_frame_ref(f.get(), first), "Picture");
    stateRange(f.get());
    const bool plain = isYuv(f.get()) && !(formatOf(f.get())->flags & AV_PIX_FMT_FLAG_ALPHA) && !directionOf(f.get());
    if (!plain) {
        const FramePtr rgba = flat(f.get());
        FramePtr rgb = picture(isDeep(f.get()) ? AV_PIX_FMT_RGB48 : AV_PIX_FMT_RGB24, rgba->width, rgba->height);
        rgb->color_primaries = f->color_primaries;
        rgb->color_trc = f->color_trc;
        rgb->colorspace = AVCOL_SPC_RGB;
        rgb->color_range = AVCOL_RANGE_JPEG;
        f = std::move(rgb);
    }
    look_ = newFrame();  // without the picture itself
    look_->width = f->width;
    look_->height = f->height;
    look_->format = f->format;
    look_->color_range = f->color_range;
    look_->colorspace = f->colorspace;
    look_->color_primaries = f->color_primaries;
    look_->color_trc = f->color_trc;
    look_->chroma_location = f->chroma_location;
}

FramePtr Images::fit(FramePtr f) const {
    const auto format = static_cast<AVPixelFormat>(look_->format);
    stateRange(f.get());
    const int64_t pts = f->pts;
    const bool same = f->width == look_->width && f->height == look_->height && f->format == format && !directionOf(f.get()) &&
                      isFullRange(f.get()) == isFullRange(look_.get()) && matrixOf(f.get()) == matrixOf(look_.get());
    if (!same) {
        FramePtr rgba = flat(f.get());
        if (rgba->width != look_->width || rgba->height != look_->height) {
            const double zoom = std::min(double(look_->width) / rgba->width, double(look_->height) / rgba->height);
            const int w = std::clamp(int(std::lround(rgba->width * zoom)), 1, look_->width), h = std::clamp(int(std::lround(rgba->height * zoom)), 1, look_->height);
            const auto kind = static_cast<AVPixelFormat>(rgba->format);
            const int bytes = kind == AV_PIX_FMT_RGBA ? 4 : 8;
            FramePtr small = w == rgba->width && h == rgba->height ? std::move(rgba) : converted(rgba.get(), kind, w, h);
            rgba = picture(kind, look_->width, look_->height);
            for (int y = 0; y < look_->height; y++) memset(rgba->data[0] + int64_t(y) * rgba->linesize[0], 0, size_t(look_->width) * bytes);
            for (int y = 0; y < h; y++)
                memcpy(rgba->data[0] + int64_t(y + (look_->height - h) / 2) * rgba->linesize[0] + int64_t((look_->width - w) / 2) * bytes,
                       small->data[0] + int64_t(y) * small->linesize[0], size_t(w) * bytes);
            rgba->color_range = AVCOL_RANGE_JPEG;
            rgba->colorspace = AVCOL_SPC_RGB;
        }
        f = converted(rgba.get(), format, look_->width, look_->height, look_->colorspace == AVCOL_SPC_RGB ? AVCOL_SPC_RGB : matrixOf(look_.get()),
                      isFullRange(look_.get()));
    }
    f->pts = pts;
    f->color_range = look_->color_range;
    f->colorspace = look_->colorspace;
    f->color_primaries = look_->color_primaries;
    f->color_trc = look_->color_trc;
    f->chroma_location = look_->chroma_location;
    f->sample_aspect_ratio = {1, 1};
    return f;
}

FramePtr rgbaOf(const AVFrame* f) {
    const FramePtr same(av_frame_clone(f));
    if (!same) throw std::bad_alloc();
    stateRange(same.get());
    return converted(same.get(), AV_PIX_FMT_RGBA, f->width, f->height);
}

FramePtr readPicture(const std::string& path) {
    const std::string name = path.substr(path.find_last_of("/\\") + 1);
    std::ifstream file(path, std::ios::binary);
    const std::string data((std::istreambuf_iterator<char>(file)), std::istreambuf_iterator<char>());
    if (!file.good() && !file.eof()) throw Error("The picture “" + name + "” cannot be read.");
    if (data.empty()) throw Error("The picture “" + name + "” is missing or empty.");
    const AVCodecID kind = kindOf(reinterpret_cast<const uint8_t*>(data.data()), static_cast<int>(data.size()));
    const AVCodec* codec = kind == AV_CODEC_ID_NONE ? nullptr : avcodec_find_decoder(kind);
    if (!codec) throw Error("“" + name + "” is not a picture that can be used: PNG, JPEG or WebP.");
    CodecPtr c(avcodec_alloc_context3(codec));
    if (!c) throw std::bad_alloc();
    check(avcodec_open2(c.get(), codec, nullptr), "Opening a picture");
    PacketPtr packet = newPacket();
    check(av_new_packet(packet.get(), static_cast<int>(data.size())), "Picture");
    memcpy(packet->data, data.data(), data.size());
    FramePtr f = newFrame();
    if (avcodec_send_packet(c.get(), packet.get()) < 0 || (avcodec_send_packet(c.get(), nullptr), avcodec_receive_frame(c.get(), f.get())) < 0)
        throw Error("The picture “" + name + "” could not be decoded.");
    FramePtr rgba = rgbaOf(f.get());
    if (const int32_t* m = directionOf(f.get()))
        if (FramePtr upright = turned(rgba.get(), m, 4)) rgba = std::move(upright);
    rgba->color_range = AVCOL_RANGE_JPEG;
    rgba->colorspace = AVCOL_SPC_RGB;
    return rgba;
}
