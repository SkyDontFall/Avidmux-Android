// SPDX-License-Identifier: GPL-3.0-or-later
#pragma once

#include "compose.h"

/** How a short video becomes an image file that plays, without sound: a GIF or an animated WebP. */
struct Animation {
    bool webp;
    int width, height;  // as it is seen
    double rate;        // frames per second, or 0 for every frame, up to 50 per second
    int plays;          // how often, or 0 for ever
    int quality;        // of WebP, 0 to 100, or above that without loss
    /** The size of the finished pictures before they become as small as the animation, and their colors. Zeros for segments without effects. */
    Size picture = {};
    Colors colors = {};
    Overlay overlay = {};
};

/** Writes the segments one after the other. Those of another shape than the picture get black borders. */
void writeAnimation(const std::vector<Segment>& segments, const Animation& animation, int fd, const Progress& progress);

/** About how many bytes that will take, found out with a few of the frames. Exact for very short ones. */
int64_t animationSize(const std::vector<Segment>& segments, const Animation& animation, const Progress& progress);
