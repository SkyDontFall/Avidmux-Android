// SPDX-License-Identifier: GPL-3.0-or-later
#pragma once

#include <cstdint>
#include <string>
#include <vector>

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

    /** FFmpeg's atadenoise with the frames around each one, and unsharp after the fit: how strong, from 0 for none to 100. */
    int denoise = 0, sharpen = 0;

    /** A part of the picture that nobody shall see, in shares of the picture as players show it, before it is turned. */
    struct Span {
        int64_t from = -1, to = -1;
        bool has(int64_t time) const { return (from < 0 || time >= from) && (to < 0 || time <= to); }
        bool operator==(const Span&) const = default;
    };

    struct Area {
        double left = 0, top = 0, width = 0, height = 0;
        /** Blurred, in large squares of one color, or filled from its edges, which suits logos. */
        enum class How { Blur, Pixelate, Fill } how = How::Blur;
        /**
         * Where its middle is at times of the source, if it follows something that moves: in shares, in the order of the times.
         * Between them it stays where it was last; before the first and after the last, it stays there.
         */
        struct Step {
            int64_t time;
            double x, y;
            bool operator==(const Step&) const = default;
        };
        std::vector<Step> path;
        /** When it is hidden, in times of the source (G1). */
        Span span;
        /** Where it is at this time. */
        Area at(int64_t time) const;
        bool operator==(const Area&) const = default;
    };
    std::vector<Area> hidden;

    /** Changes of the colors, from -100 to 100, and a 3D table of a .cube file, which comes first. */
    struct Look {
        int brightness = 0, contrast = 0, saturation = 0, warmth = 0;
        std::string lut;  // the path of the file
        bool on() const { return *this != Look{}; }
        bool operator==(const Look&) const = default;
    } look;

    /** The times of the source in which something is seen, from and to the frame that starts there. -1 is the start or the end of all. */
    /** A picture on top, such as a logo: its place and width in shares of the output, with the shape of the picture. */
    struct Picture {
        std::string file;
        double left = 0, top = 0, width = 0;
        int opacity = 100;  // percent
        Span span;
        bool operator==(const Picture&) const = default;
    };
    std::vector<Picture> pictures;

    /** A line, an arrow, a box, an oval or a free line on the output: points in shares of its width and height. */
    struct Drawing {
        enum class Kind { Line, Arrow, Box, Oval, Free } kind = Kind::Line;
        uint32_t color = 0;  // RGB
        int thickness = 5;   // thousandths of the shorter side of the output
        Span span;
        std::vector<std::pair<double, double>> points;
        bool operator==(const Drawing&) const = default;
    };
    std::vector<Drawing> drawings;

    /** Text that libass draws with the app's font: a title, a caption or a few words. */
    struct Text {
        std::string text;          // may have line breaks
        double x = 0.5, y = 0.9;   // the point that align names, in shares of the output
        int align = 2;             // as on a phone's keys: 1 is the lower left corner, 5 the middle, 9 the upper right corner
        int size = 60;             // the height of a line, in thousandths of the height of the output
        uint32_t color = 0xFFFFFF; // RGB
        enum class Edge { None, Outline, Box } edge = Edge::Outline;
        Span span;
        bool operator==(const Text&) const = default;
    };
    std::vector<Text> texts;

    /** Subtitles drawn into the picture: a text track of the source, or a file of its own. size is percent of what they say. */
    struct Burned {
        int track = -1;
        std::string file;
        int size = 100;
        bool on() const { return track >= 0 || !file.empty(); }
        bool operator==(const Burned&) const = default;
    } subtitles;

    /** The file of how each frame moves so that the picture stays steady, see steady.h (G2), or empty. */
    std::string steady;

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
