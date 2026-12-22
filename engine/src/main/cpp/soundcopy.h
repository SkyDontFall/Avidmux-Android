// SPDX-License-Identifier: GPL-3.0-or-later
#pragma once

#include "output.h"

/** Frames first..last of a source, inclusive, in display order. */
struct Segment {
    std::shared_ptr<const Source> source;
    int first, last;
};

/** Empty if the source's sound can be copied into the container and cut there, else why not. */
std::string soundProblem(const Source& source, Container container);

/**
 * Copies the compressed sound of consecutive segments. Sound can only be cut between packets, so at each
 * cut it changes up to half a packet early or late. The packets of the next segment follow without a
 * gap or overlap, and each segment is lined up with its own picture anew, so errors never add up, not
 * even in players that ignore small gaps.
 */
class SoundCopy {
public:
    /** Adds the audio tracks to the output. All sources must have the same ones, see joinProblem(). */
    SoundCopy(Output& out, const std::vector<std::shared_ptr<const Source>>& sources, size_t segmentCount);

    /** Starts the next segment. offset is where its first frame goes, in nanoseconds. */
    void begin(const Segment& segment, int64_t offset);
    /** Writes the sound due up to this time of the output, in nanoseconds. */
    void writeUntil(int64_t time);
    /** Writes the rest of the segment. */
    void end() { writeUntil(INT64_MAX); }

private:
    struct Track {
        AVStream* to;
        int64_t end = 0;    // of the last packet written
        int64_t shift = 0;  // how far this segment's packets are moved to join up
        bool started = false, done = false;
        bool stripAdts = false;
        int64_t lastDts = INT64_MIN;
    };
    bool allDone() const;
    void packet(Track& track, const AVStream* from, AVPacket* pkt);

    Output& out_;
    std::vector<Track> tracks_;
    size_t count_, index_ = 0;  // segments in all, and begun so far
    std::shared_ptr<const Source> source_;
    std::unique_ptr<PacketReader> reader_;
    std::vector<int> trackOf_;  // input stream -> track or -1
    int64_t offset_ = 0, start_ = 0, length_ = 0;
    int64_t reached_ = INT64_MIN;
    PacketPtr pkt_ = newPacket();
};

/** Hash of each packet of an audio track, without ADTS headers, so copies can be compared. */
std::vector<int64_t> audioPacketHashes(const Source& source, int track);
