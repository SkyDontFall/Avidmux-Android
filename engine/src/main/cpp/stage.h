// SPDX-License-Identifier: GPL-3.0-or-later
#pragma once

#include <array>
#include <map>
#include <memory>

#include "decoder.h"
#include "effects.h"
#include "render.h"
#include "resample.h"
#include "steady.h"
#include "tone.h"

/** Makes frames whose memory is used again, as getting new memory takes longer than most of what is done with it. Not thread-safe. */
class FramePool {
public:
    /** The frame may live longer than this. */
    FramePtr get(AVPixelFormat format, int width, int height);

private:
    struct Free {
        void operator()(AVBufferPool* p) const { av_buffer_pool_uninit(&p); }
    };
    std::map<int, std::unique_ptr<AVBufferPool, Free>> pools_;  // by the number of bytes
};

/** What the samples of an output mean. */
struct Colors {
    AVColorSpace matrix = AVCOL_SPC_BT709;
    AVColorTransferCharacteristic curve = AVCOL_TRC_BT709;
    AVColorPrimaries primaries = AVCOL_PRI_BT709;
    bool fullRange = false;
    bool deep = false;  // 10 bits instead of 8

    /** Those of an output with this main video. Pictures become what players expect of a video; HDR ones keep their curve. */
    static Colors of(const Source& main);
    static Colors of(const Source& main, const AVFrame* first);

    /** Normal colors for an HDR main video: those of a video, or those of a picture such as JPEG. */
    enum class Convert { No, Video, Picture };
    /** The same after such a conversion. A main video that is not HDR stays as it is. */
    Colors converted(Convert how) const;

    bool operator==(const Colors&) const = default;
    bool isHdr() const { return ::isHdr(curve); }
    /** The samples that show this RGB color of a normal picture. HDR shows its white as bright as a sheet of paper. */
    std::array<int, 3> samplesOf(uint32_t rgb) const;
    /** The same for r, g and b from 0 to 1, not rounded. */
    std::array<double, 3> levelsOf(double r, double g, double b) const;
};

/**
 * The size of a video as players show it, with square pixels: they get more of the longer pixels rather than fewer of the
 * others. In even numbers, as the last row or column of an odd size is left out.
 */
Size seenSize(const Source& source);

/** Makes whole pictures of interlaced ones, one for each, with the frames before and after it. */
class Deinterlacer;
/** One of FFmpeg's filters for pictures, each from those around it (atadenoise) or alone (unsharp). */
class PictureFilter;
class ColorChange;
class Layer;

/**
 * Makes the finished frames of a segment with effects. Everything that shows or stores them gets them from here, so the
 * still picture is what an export holds before it is encoded. The order: HDR to normal colors, deinterlace, denoise, turn, change of sides, hidden
 * areas, colors, straighten, crop, zoom, fit into the output, sharpen, pictures and drawings, fades. Hidden areas and colors keep their place
 * after the turn, which only moves samples. Turning, cutting and moving alone keep every sample as it is; straightening, cropping, zooming and
 * fitting are calculated once, not step by step.
 * Not thread-safe.
 */
class TextLayer;

class Stage {
public:
    /** The decoder has to be the source's. Both must stay as long as this. */
    Stage(const Source& source, FrameDecoder& decoder, const Effects& effects, Size size, const Colors& colors);
    ~Stage();

    /** Frame n of the source: three planes of YUV 4:2:0, upright and with square pixels. Its buffers may be the decoder's. */
    FramePtr get(int n);

private:
    struct Place;
    FramePtr whole(int n);
    FramePtr plain(int n);
    FramePtr denoised(int n);
    FramePtr own(FramePtr f);
    FramePtr inColors(const AVFrame* f);
    FramePtr upright(FramePtr f);
    Place placeOf(int width, int height, Effects::Fill fill, Size size, const Effects::Zoom::Part& part) const;
    std::pair<double, double> colorPlace(const AVFrame* f) const;
    void fillBorders(const AVFrame* f, AVFrame* out);
    FramePtr fitted(FramePtr f, int64_t time);
    FramePtr faded(FramePtr f, int64_t time);

    const Source& source_;
    FrameDecoder& decoder_;
    const Effects effects_;
    const Size size_, seen_;
    const Colors colors_;
    FramePool pool_;
    SwsPtr sws_;
    Looks scaled_;  // the frames that sws_ is for
    std::unique_ptr<Deinterlacer> deinterlacer_;
    std::unique_ptr<PictureFilter> denoiser_, sharpener_;
    std::unique_ptr<ColorChange> look_;
    std::vector<Layer> layers_;
    std::unique_ptr<TextLayer> text_;
    FramePtr light_;  // says how bright an HDR video gets: what the frame that was decoded last says, without its picture
    std::vector<Steady> steady_;
    std::unique_ptr<ToneMapper> tones_;  // for an HDR video in a normal output
    struct Lines {
        Weights across[2], down[2];  // for brightness and for color
    } picture_, small_, large_;
};

/** Where the color samples lie among those of brightness, across and down: 0 at the first of a pair, 1 at the second. */
std::pair<double, double> storedColorPlace(const AVFrame* f);

/** Puts planes of YUV 4:2:0 into the layout that an encoder takes. */
FramePtr packed(FramePtr planes, AVPixelFormat format, FramePool& pool);
