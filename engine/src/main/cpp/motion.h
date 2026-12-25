// SPDX-License-Identifier: GPL-3.0-or-later
#pragma once

#include "source.h"

/** How the frames of a segment follow each other. Normal playing is what the defaults say. */
struct Motion {
    /** In percent, from 25 to 400. */
    int speed = 100;
    /** Whether its own sound stays as high as it is at another speed. */
    bool keepsPitch = true;
    /** Between these times of the source, in nanoseconds since its first frame, the speed goes evenly from speed to endSpeed. No ramp if both are the same. */
    int64_t rampStart = 0, rampEnd = 0;
    int endSpeed = 100;
    /** From the last frame to the first one. A ramp stays where it is in the source. */
    bool reversed = false;
    /** Without its own sound. */
    bool silent = false;
    /** If not -1, the picture of this frame of the source stays while the sound goes on. */
    int still = -1;
    /** If not 0, there is a single frame, which is shown for so many nanoseconds without sound. */
    int64_t hold = 0;

    bool hasRamp() const { return rampEnd > rampStart; }
    /** Whether the sound is played from the start to the end as it is. */
    bool isUsual() const { return speed == 100 && !hasRamp() && !reversed && !silent && !hold; }
    /** Throws if this cannot be played. */
    void check() const;

    /** With a ramp: how long it takes from the start of the ramp to this place, negative before it, and the other way round. In nanoseconds. */
    double timeOf(double place) const;
    double placeOf(double time) const;
};
