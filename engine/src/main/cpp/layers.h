// SPDX-License-Identifier: GPL-3.0-or-later
#pragma once

#include <array>
#include <vector>

#include "stage.h"

/** Where an area lies in the picture after a turn by 0, 90, 180 or 270 degrees clockwise and then a change of sides, in shares. */
Effects::Area turnedArea(const Effects::Area& a, int turn, bool mirrored, bool flipped);

/** The part of a plane that an area covers: from left and top to before right and bottom. */
struct Box {
    int left, top, right, bottom;
};
/** For brightness, in a picture of this size whose colors have half the width and height as often as hs and vs say. */
Box boxOf(const Effects::Area& a, int width, int height, int hs, int vs);

/** How large the squares of a pixelated area and the reach of a blur are, for the shorter side of the picture. */
int squareOf(int shorter);
int reachOf(int shorter);

/**
 * Hides areas of planes of YUV in place. The areas count in the picture as players show it; f has been turned by turn
 * degrees and changed sides after that. Blur and squares see only the area, so nothing of it is left at its edges.
 */
void hideAreas(AVFrame* f, const std::vector<Effects::Area>& areas, int turn, bool mirrored, bool flipped);

/** A picture or a drawing on top of the finished picture, which is made once and put on each frame in which it is seen. */
class Layer {
public:
    /** Reads the picture file and fits it to its place in an output of this size. */
    static Layer picture(const Effects::Picture& p, Size output, const Colors& colors);
    static Layer drawing(const Effects::Drawing& d, Size output, const Colors& colors);
    /**
     * One color with a share of each pixel, as libass gives text: rows of stride bytes from 0 to 255, at any place in the output, and
     * opacity from 0 to 255 for all of it. What lies outside the output is left out.
     */
    static Layer shares(int left, int top, int width, int height, const uint8_t* alpha, int stride, int opacity, uint32_t rgb, Size output,
                        const Colors& colors);

    /** How much of each pixel it covers, from 0 to COVERED: distance from the middle of a pixel to the line, for those who check it. */
    static int coverOf(double distance, double thickness);
    static constexpr int BITS = 12, COVERED = 1 << BITS;

    Effects::Span span;
    /** Puts it on planes of YUV 4:2:0 with the depth of the output. */
    void put(AVFrame* f) const;

private:
    template <typename T>
    void putOn(AVFrame* f) const;

    int left_ = 0, top_ = 0, width_ = 0, height_ = 0;  // even, within the output
    FramePtr samples_;                                  // 4:2:0 in the output's colors, or nothing for one color
    std::array<int, 3> color_{};
    std::vector<uint16_t> cover_, colorCover_;  // for each pixel, and for each of its colors
};
