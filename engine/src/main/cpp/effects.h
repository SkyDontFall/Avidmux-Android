// SPDX-License-Identifier: GPL-3.0-or-later
#pragma once

#include <cstdint>
#include <string>

/** Width and height of a picture. */
struct Size {
    int width = 0, height = 0;
    bool operator==(const Size&) const = default;
};

/**
 * What is done to the picture of a segment, the same as Effects in Kotlin. The times are those of the source, in
 * microseconds from its first frame on, so a cut never changes how a frame looks. The order is always the same, see Stage.
 */
struct Effects {
    /** Clockwise, in addition to what players do: 0, 90, 180 or 270. After that, left and right or top and bottom change places. */
    int turn = 0;
    bool mirrored = false, flipped = false;

    /** FFmpeg's bwdif makes a whole picture of each two half ones, before everything else. */
    bool deinterlaced = false;

    /** Straightens the picture: clockwise around its middle, in tenths of a degree. What lies outside of it then is a border. */
    int tilt = 0;

    /** The part that stays, in even numbers and pixels of the turned picture, see seenSize(). Without a width, all of it stays. */
    struct Crop {
        int left = 0, top = 0, width = 0, height = 0;
        bool operator==(const Crop&) const = default;
    } crop;

    /** What happens where the picture has another shape than the output: it gets borders, loses its edges, or changes its shape. */
    enum class Fill { Borders, Cut, Stretch } fill = Fill::Borders;

    /** What borders show: a color, or the picture itself, large and blurred. */
    uint32_t border = 0;  // RGB
    bool blurred = false;

    /**
     * Part of what would be visible, moving evenly from one place to another between two times. In shares of the width and the
     * height, so that the shape stays the same.
     */
    struct Zoom {
        struct Part {
            double left = 0, top = 0, size = 1;
            bool operator==(const Part&) const = default;
        } start, end;
        int64_t from = 0, to = 0;
        bool on() const { return start != Part{} || end != Part{}; }
        Part at(int64_t time) const;
        bool operator==(const Zoom&) const = default;
    } zoom;

    /** The picture comes out of a color, or goes into it, between two times. */
    struct Fade {
        int64_t from = 0, to = 0;
        uint32_t color = 0;  // RGB
        bool on() const { return to > from; }
        bool operator==(const Fade&) const = default;
    } fadeIn, fadeOut;

    bool operator==(const Effects&) const = default;
    bool none() const { return *this == Effects{}; }

    /** Reads what Effects.toNative() in Kotlin writes: one effect in each line, a name and numbers. */
    static Effects parse(const std::string& text);
};
