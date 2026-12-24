// SPDX-License-Identifier: GPL-3.0-or-later
#pragma once

#include "remux.h"

/** Why no encoder here makes video for this container, or empty. */
std::string encodeProblem(Container container);

/** What re-encoding will change that the user must know beforehand. Empty when nothing. */
std::vector<std::string> reencodeWarnings(const Source& main, const std::vector<Segment>& segments, Container container);

/** "h264" or "hevc": the source's own codec when it is one of these and the container can hold it, else H.264. */
const char* outputCodec(const Source& main, Container container);

/**
 * Decodes the segments and encodes them into one new file. Keeps every frame of each segment with its
 * own timing. The main video, which must be one of the sources, sets size, rotation and colors; frames of other
 * sources are fitted into it with black borders. Where the container cannot say that the picture is turned, it is turned
 * itself. The sound, the look and the extras are as for copySegments().
 */
int64_t reencodeSegments(const Source& main, const std::vector<Segment>& segments, const std::vector<SoundTrack>& tracks,
                         int64_t start, Container container, int outFd, const Progress& progress, const Look& look = {},
                         const Extras& extras = {});
