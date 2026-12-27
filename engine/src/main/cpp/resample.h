// SPDX-License-Identifier: GPL-3.0-or-later
#pragma once

#include <cmath>
#include <cstdint>
#include <vector>

/**
 * Where the samples of a line come from: number i lies at scale * (i + 0.5) + shift - 0.5 of the source, which may be
 * between two samples. Only those from low to before high count, so that nothing gets in from outside of a crop.
 */
struct Axis {
    double scale = 1, shift = 0;
    int low = 0, high = 0, count = 0;

    bool operator==(const Axis&) const = default;
    /** Whether each sample is one of the source as it is. */
    bool exact() const { return scale == 1 && shift == std::floor(shift); }
};

/**
 * The axis for color samples that belongs to one for brightness. half says whether the source has one for each two of brightness, as the output does, and
 * place where they lie in the source and in the output.
 */
Axis colorAxis(const Axis& a, bool half, double place);

/** The weights of the source's samples for each sample of a line, bicubic. A smaller picture takes all samples into account. */
class Weights {
public:
    /** Does nothing if they are for this axis already. */
    void prepare(const Axis& axis);

    int count() const { return axis_.count; }
    int taps() const { return taps_; }
    const int* starts() const { return starts_.data(); }
    /** taps() for each sample. Their sum is UNIT. */
    const int16_t* values() const { return values_.data(); }
    static constexpr int BITS = 14, UNIT = 1 << BITS;

private:
    Axis axis_;
    int taps_ = 0;
    std::vector<int> starts_;
    std::vector<int16_t> values_;
};

/** Where the samples of a turned plane come from: sample (x, y) lies at (x0 + x·ax + y·bx, y0 + x·ay + y·by) of the source. */
struct Tilt {
    double x0 = 0, y0 = 0, ax = 1, ay = 0, bx = 0, by = 1;
    int width = 0, height = 0;  // of the source
};

/**
 * The same as resample() for a plane that is turned by any angle, over what dst holds: where the source ends, its samples
 * stay. dst is the first sample of the part that is made, which has count samples in each row.
 */
template <typename T>
void tilted(const uint8_t* src, int srcStride, const Tilt& tilt, uint8_t* dst, int dstStride, int count, int bits, int from, int to);

/** Makes a plane smooth in place: each sample becomes the mean of those around it, three times. */
template <typename T>
void blur(uint8_t* plane, int stride, int width, int height, int reach);

/** Makes the rows from to before to of a plane with 8 bits (T = uint8_t) or up to 14 (T = uint16_t) in each sample. */
template <typename T>
void resample(const uint8_t* src, int srcStride, const Weights& across, const Weights& down, uint8_t* dst, int dstStride, int bits, int from, int to);
