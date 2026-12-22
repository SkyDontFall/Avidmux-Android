// SPDX-License-Identifier: GPL-3.0-or-later
#pragma once

#include "remux.h"

/** What re-encoding will change that the user must know beforehand. Empty when nothing. */
std::vector<std::string> reencodeWarnings(const Source& main, const std::vector<Segment>& segments);

/** "h264" or "hevc": the source's own codec when it is one of these, else H.264. */
const char* outputCodec(const Source& main);

/**
 * Decodes the segments and encodes them into one new file. Keeps every frame of each segment with its
 * own timing. The main video, which must be one of the sources, sets size, rotation, colors and
 * audio format; frames of other sources are fitted into it with black borders.
 */
void reencodeSegments(const Source& main, const std::vector<Segment>& segments, Container container, int outFd,
                      const Progress& progress);
