// SPDX-License-Identifier: GPL-3.0-or-later
#pragma once

#include <string>
#include <vector>

#include "common.h"
#include "effects.h"

class Source;

/**
 * How one frame is moved so that the picture stays steady (G2): by x and y in shares of its width and height, turned by angle
 * (radians) around its middle, and made larger by zoom percent, so that no edge shows. As vid.stab's transforms.
 */
struct Steady {
    int64_t time;  // microseconds from the first frame of the video
    double x = 0, y = 0, angle = 0, zoom = 0;
    bool operator==(const Steady&) const = default;
};

/** The same as Steadying in Kotlin. */
struct Steadying {
    int shakiness = 5;
    int smoothing = 15;  // frames before and after that make the smooth path of the camera, as vid.stab's default
    bool zooms = true;
};

/**
 * Examines how the camera shakes in these frames, with vid.stab, and how each one has to move so that the camera moves smoothly. The
 * frames are made at most 640 pixels large for that, upright as players show them.
 */
std::vector<Steady> examineShake(const Source& source, int first, int last, const Progress& progress, const Steadying& how = {});

/** As a file holds them, one frame on each line: time x y angle zoom. */
std::string steadyText(const std::vector<Steady>& steps);
/** What steadyText() wrote. Throws Error if the file is not such a text. */
std::vector<Steady> readSteady(const std::string& path);

/** The step for the frame at this time: the last one at or before it, else the first. */
const Steady& steadyAt(const std::vector<Steady>& steps, int64_t time);

/** The frame moved by this step, in its own format: the same depth and planes. Outside the frame, its edge is repeated. */
FramePtr steadied(const AVFrame* f, const Steady& step);
