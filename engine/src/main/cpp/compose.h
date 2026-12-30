// SPDX-License-Identifier: GPL-3.0-or-later
#pragma once

#include <optional>

#include "sound.h"
#include "stage.h"

/** What lies over the edited video, the same as LayerContent and LayerStyle in Kotlin. Times are microseconds of the edit. */
struct LayerPlan {
    enum class Kind { Video, Image, Animation, Text } kind = Kind::Image;
    int64_t start = 0, length = 0;
    size_t segment = 0;      // of LayerPlans::videos
    std::string file;        // of an image or an animation
    bool repeats = false;    // else its last picture stays
    Effects::Text text;      // only what it says and how large, in which color and with which edge

    enum class Easing { Even, Start, End, Both };
    struct Point {
        int64_t at;  // after the start of the layer
        double value;
        Easing easing;  // of the way to the next point
    };
    /** In order of time. Before the first point and after the last one, their value goes on. */
    using Moving = std::vector<Point>;
    /** The same as Moving.at in Kotlin. */
    static double valueAt(const Moving& m, int64_t time);
    /** The middle in shares of the output, how large it is, how far it is turned clockwise in degrees, and the opacity in percent. */
    Moving x{{0, 0.5, {}}}, y{{0, 0.5, {}}}, scale{{0, 1, {}}}, turn{{0, 0, {}}}, opacity{{0, 100, {}}};

    struct Part {
        double left = 0, top = 0, width = 1, height = 1;
    } crop;
    struct Key {
        uint32_t color;  // RGB
        int strength, softness;
        double red = 0, blue = 0;  // how much they count in the brightness, or 0 for those of the output
    };
    std::optional<Key> key;
    struct Mask {
        enum class Shape { Rectangle, Circle, Vignette } shape;
        Part box;
        int softness;
    };
    std::optional<Mask> mask;
    enum class Blend { Normal, Multiply, Screen, Overlay } blend = Blend::Normal;

    bool isSeen(int64_t time) const { return time >= start && time < start + length; }
    /** Whether its picture can be another one at another time. */
    bool moves() const;
};

/** All layers that are seen, the lowest first. */
struct LayerPlans {
    std::vector<Segment> videos;
    std::vector<LayerPlan> layers;

    /** Whether any of them looks different at two times between these, so that a picture which stays needs to be made again. */
    bool changeWithin(int64_t from, int64_t to) const;
    /** Reads what LayersOnTop in Kotlin writes: a line for each layer, and after it a line for each thing that is not as usual. */
    static LayerPlans parse(const std::string& text, std::vector<Segment> videos);
};

class Animated;

/** What a layer without a video shows, as pictures for playing, where the GPU does all the rest. Not thread-safe, but numberAt() never has to wait. */
class LayerPicture {
public:
    /** Text is as large as in an output of this size that is made larger by scale. */
    LayerPicture(const LayerPlan& plan, Size output, double scale);
    ~LayerPicture();

    Size size() const { return size_; }
    /** How long all pictures of an animation take, in microseconds, or 0. */
    int64_t length() const;
    /** Which picture is seen at this time after the start of the layer. */
    int numberAt(int64_t time) const;
    /** RGBA whose colors are multiplied with alpha, in this size. */
    FramePtr get(int n, Size size);

private:
    const bool repeats_;
    std::unique_ptr<Animated> animated_;
    FramePtr still_;
    Size size_;
};

/** Layers over an export, with the time in the edit of each frame that eachSeen() hands out, in microseconds. */
struct Overlay {
    std::shared_ptr<const LayerPlans> plans;  // null if there are none
    std::vector<int64_t> times;
};

/**
 * Puts layers on finished pictures. Everything that shows or stores an edit gets them from here. The order for one layer: its picture, key color,
 * crop, mask, place with scale and turn, opacity, blend. A layer that stays where it is, not turned, begins at a whole pair of samples and has its picture
 * made in the size in which it is seen, so its samples stay as they are. Not thread-safe.
 */
class Compositor {
public:
    /** The plans must stay as long as this. */
    Compositor(const LayerPlans& plans, Size size, const Colors& colors);
    ~Compositor();

    /** The picture with the layers that are seen at this time. f is YUV 4:2:0 in these colors and this size, and is copied if something else uses it. */
    FramePtr put(FramePtr f, int64_t time);

private:
    struct Sheet;
    struct Content;
    class Curves;
    void add(AVFrame* f, Content& c, int64_t time);

    const LayerPlans& plans_;
    const Size size_;
    const Colors colors_;
    FramePool pool_;
    std::unique_ptr<Curves> curves_;                    // for blending in HDR
    std::map<size_t, std::unique_ptr<Content>> open_;  // of the layers that are seen now
};
