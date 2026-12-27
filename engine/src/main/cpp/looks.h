// SPDX-License-Identifier: GPL-3.0-or-later
#pragma once

#include <array>
#include <vector>

#include "stage.h"

/** A 3D table of a .cube file: size³ colors, red changing fastest, for colors from low to high. */
struct Cube {
    int size = 0;
    std::vector<float> rgb;
    double low[3] = {0, 0, 0}, high[3] = {1, 1, 1};

    /** What the color becomes, tetrahedral between the points as FFmpeg's lut3d does it. */
    void apply(double rgb[3]) const;
    /** Reads a 3D .cube file of up to 65 points on each side, or says why it cannot. */
    static Cube read(const std::string& path);
    static constexpr int MOST = 65;
};

/**
 * What a normal color (r, g, b from 0 to 1, as it is stored, not as light) becomes: first the table, then warmth, brightness,
 * contrast and saturation. kr and kb are the weights of red and blue in the brightness. The same as Look in Kotlin.
 */
void changeColor(const Effects::Look& look, const Cube* cube, double kr, double kb, double rgb[3]);

/**
 * The changes of the colors, calculated for each sample: to RGB, changed, and back. A table in YUV would be quicker, but it is
 * wrong by several levels near the edges of the colors that RGB can have. FFmpeg's lut3d would need two conversions of each
 * frame and a file. A brightness sample gets the colors of its pair, colors the mean brightness of theirs.
 */
class ColorChange {
public:
    ColorChange(const Effects::Look& look, const Colors& colors);
    ~ColorChange();
    /** Changes planes of YUV with the depth of the output in place. */
    void apply(AVFrame* f) const;

private:
    template <typename T>
    void applyTo(AVFrame* f) const;

    std::unique_ptr<Cube> cube_;
    double kr_, kb_, kg_;
    float a_[3][3], b_[3];  // the changes after the table: rgb · a + b
    bool full_, deep_;
};
