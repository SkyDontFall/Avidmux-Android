// SPDX-License-Identifier: GPL-3.0-or-later
#pragma once

#include "soundwrite.h"

/** Empty if the picture of the source can be copied into the container, else why not. Raw streams lose how it is turned. */
std::string pictureProblem(const Source& source, Container container);

/**
 * Joins the segments into a new file by copying the compressed picture. The sound is copied or converted, as each
 * track says. start is when in the edited video the export begins. Returns the number of clipped samples.
 * All sources must pass joinProblem(). Segments must start on one of Source::copyStarts(), or joinStarts() after
 * another segment, and end on one of Source::copyEnds(). The container must store the look, unless that is plain.
 */
SoundReport copySegments(const std::vector<Segment>& segments, const std::vector<SoundTrack>& tracks, int64_t start,
                         Container container, int outFd, const Progress& progress, const Look& look = {},
                     const Extras& extras = {});

/**
 * Hash of each video packet a copy of this range keeps, in decode order. Independent of how the
 * container frames H.264 and HEVC, so a copy can be proven identical to its source.
 */
std::vector<int64_t> videoPacketHashes(const Source& source, int first, int last);
