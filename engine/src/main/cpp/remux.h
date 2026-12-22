// SPDX-License-Identifier: GPL-3.0-or-later
#pragma once

#include "soundcopy.h"

/** Empty if every track of the source can be copied into the container, else why not. */
std::string copyProblem(const Source& source, Container container);

/**
 * Joins the segments into a new file by copying compressed packets; nothing is decoded or encoded.
 * All sources must pass joinProblem(). Segments must start on one of Source::copyStarts(), or joinStarts() after
 * another segment, and end on one of Source::copyEnds().
 */
void copySegments(const std::vector<Segment>& segments, Container container, int outFd,
                  const Progress& progress);

/**
 * Hash of each video packet a copy of this range keeps, in decode order. Independent of how the
 * container frames H.264 and HEVC, so a copy can be proven identical to its source.
 */
std::vector<int64_t> videoPacketHashes(const Source& source, int first, int last);
