// SPDX-License-Identifier: GPL-3.0-or-later
#pragma once

#include <utility>
#include <vector>

#include "effects.h"
#include "render.h"

class Source;

/** Where an area went that follows something that moves, frame after frame. */
struct Followed {
    /** The middle of the area in each frame from the first on, in shares of the picture as players show it. */
    std::vector<std::pair<double, double>> middles;
    /** The frame in which the object was lost, or -1 if it was followed to the last frame. That frame has no middle. */
    int lost = -1;
};

/**
 * Follows what lies in the area in frame first, up to frame last, with a MOSSE correlation filter (Bolme and others, 2010) on
 * libavutil's Fourier transform. Where the filter is no longer sure, the object counts as lost and nothing is guessed after that.
 * The area counts in shares of the picture as players show it. Throws CancellationError when progress says so.
 */
Followed follow(const Source& source, int first, int last, const Effects::Area& area, const Progress& progress);

/** Below this peak to sidelobe ratio, the filter is not sure where the object is. Bolme and others found 7 for an object that is hidden. */
constexpr double SURE = 7;
