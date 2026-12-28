// SPDX-License-Identifier: GPL-3.0-or-later
#pragma once

#include <vector>

#include "render.h"
#include "source.h"

class FramePool;

/** Whether these are the brightness steps of HDR10 or of HLG. */
inline bool isHdr(AVColorTransferCharacteristic curve) { return curve == AVCOL_TRC_SMPTE2084 || curve == AVCOL_TRC_ARIB_STD_B67; }

/** The light of normal white in HDR, in nits, as ITU-R BT.2408 says. */
constexpr double WHITE_NITS = 203;

/** The level from 0 to 1 that shows this light in HDR10 or HLG, and back. Light of 1 is the white of a normal picture. */
double hdrLevel(AVColorTransferCharacteristic curve, double light);
double hdrLight(AVColorTransferCharacteristic curve, double level);

/**
 * How bright an HDR video gets, in nits: one value for all of it, so that the picture does not flicker. For HDR10, what the
 * file says about its brightest pixel, else about the screen it was made on, else 1000. HLG is made for 1000 nits.
 */
double peakOf(const AVCodecParameters* par, const AVFrame* first);

/** Why this video cannot be converted, or nothing: Dolby Vision without a normal HDR picture has other colors than it says. */
std::string toneProblem(const AVCodecParameters* par);

/**
 * Makes normal pictures of HDR ones. White of 203 nits always gets the same level, 80 % of full white in light, whatever the
 * peak. What is brighter is compressed up to the peak, which is full white. Colors keep their hue. Not thread-safe.
 */
class ToneMapper {
public:
    /** With pictures, for JPEG and the like, which use the curve of sRGB. */
    ToneMapper(AVColorTransferCharacteristic curve, double peakNits, bool pictures);

    /** From any layout of YUV to planes of YUV 4:4:4 with 8 bits, in the colors and the range of BT.709. */
    FramePtr convert(const AVFrame* f, FramePool& pool);

private:
    /** Red, green and blue of BT.2020 as light, 1 for normal white, become those of BT.709 as light, 1 for full white. */
    void map(float& r, float& g, float& b) const;

    const bool hlg_;
    const float peak_, bend_;       // the peak as light, and how the curve bends above white
    std::vector<float> light_;      // for each of 65536 levels
    std::vector<float> level_;      // for the square root of light
    SwsPtr sws_;
    int width_ = 0, height_ = 0, format_ = -1;
};
