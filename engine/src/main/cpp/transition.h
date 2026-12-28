// SPDX-License-Identifier: GPL-3.0-or-later
#pragma once

#include "sound.h"
#include "stage.h"

/** A frame of the result: number k of this segment and, in a transition, with a share of more than 0 of number other of the next one. */
struct SeenFrame {
    size_t segment;
    int k;
    int64_t start, end;  // in the units of the caller
    int other = -1;
    double share = 0;
    bool last = false;
    int number = 0;  // in the result, from 0 on
};

/** Hands out all frames of the result in order. Everything that shows or stores an edit counts them like this. */
void eachSeen(const std::vector<Segment>& segments, AVRational base, const std::function<void(const SeenFrame&)>& use);

/**
 * The picture between two finished ones of the same size, share (from 0 to 1) of the way from a to b, which may be null at 0. Crossfade: the one becomes the
 * other. Wipe: an edge moves from left to right. Slide: b comes in from the right and pushes a out. Zoom: a grows to twice its size and
 * becomes b. Edges are at whole samples of color.
 */
FramePtr between(FramePtr a, const AVFrame* b, Transition::Kind kind, double share, FramePool& pool);
