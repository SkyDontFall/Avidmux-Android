// SPDX-License-Identifier: GPL-3.0-or-later
#pragma once

#include "encoder.h"
#include "compose.h"
#include "remux.h"

/** Why no encoder here makes video for this container, or empty. */
std::string encodeProblem(Container container);

/** Why this video cannot be encoded like that, or empty. */
std::string encodeProblem(const Source& main, Container container, const VideoEncoding& encoding);

/** What re-encoding will change that the user must know beforehand. Empty when nothing. */
std::vector<std::string> reencodeWarnings(const Source& main, const std::vector<Segment>& segments, Container container,
                                          const VideoEncoding& encoding = {});

/** FFmpeg's name of the new codec. Without a choice, the source's own if it is H.264 or HEVC and the container can hold it. */
const char* outputCodec(const Source& main, Container container, const VideoEncoding& encoding = {});

/** Width and height of the new picture as it is seen. */
std::pair<int, int> outputSize(const Source& main, Container container, const VideoEncoding& encoding = {});

/**
 * Decodes the segments and encodes them into one new file. Keeps every frame of each segment with its
 * own timing. The main video, which must be one of the sources, sets size, rotation and colors; frames of other
 * sources are fitted into it with black borders. Where the container cannot say that the picture is turned, it is turned
 * itself. The sound, the look and the extras are as for copySegments(). Layers need a size of the picture.
 */
SoundReport reencodeSegments(const Source& main, const std::vector<Segment>& segments, const std::vector<SoundTrack>& tracks,
                             int64_t start, Container container, int outFd, const Progress& progress, const Look& look = {},
                             const Extras& extras = {}, const VideoEncoding& encoding = {}, const Overlay& overlay = {});
