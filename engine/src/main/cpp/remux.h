// SPDX-License-Identifier: GPL-3.0-or-later
#pragma once

#include "source.h"

/** Frames first..last of a source, inclusive, in display order. */
struct Segment {
    std::shared_ptr<const Source> source;
    int first, last;
};

enum class Container { Mp4, Mkv };

inline const char* muxerName(Container c) { return c == Container::Mp4 ? "mp4" : "matroska"; }

/** Empty if every track of the source can be copied into the container, else why not. */
std::string copyProblem(const Source& source, Container container);

/**
 * Joins the segments into a new file by copying compressed packets; nothing is decoded or encoded.
 * Segments must start on one of Source::copyStarts() and end on one of Source::copyEnds().
 */
void copySegments(const std::vector<Segment>& segments, Container container, int outFd,
                  const Progress& progress);

/**
 * Hash of each video packet a copy of this range keeps, in decode order. Independent of how the
 * container frames H.264 and HEVC, so a copy can be proven identical to its source.
 */
std::vector<int64_t> videoPacketHashes(const Source& source, int first, int last);

/** A packet far enough before the target that audio stored earlier in the file is not missed. */
int readFrom(const Source& source, int targetPacket);

/** Opens an output file; the muxer writes through a private duplicate of fd. */
Format openOutput(int fd, Container container);
/** Copies title, date and place, the tags people notice when they go missing. */
void copyMetadata(AVFormatContext* out, const AVFormatContext* in);
