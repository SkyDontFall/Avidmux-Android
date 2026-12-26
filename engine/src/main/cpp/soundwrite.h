// SPDX-License-Identifier: GPL-3.0-or-later
#pragma once

#include "audio.h"
#include "output.h"

/** Writes one audio track of the output, copied or converted. */
class SoundWriter {
public:
    virtual ~SoundWriter() = default;
    /** Writes the sound due up to this time of the output, in nanoseconds. */
    virtual void writeUntil(int64_t time) = 0;
    /** Writes the rest. */
    virtual void finish() = 0;
    /** Samples that were cut off because the gain was too high. */
    virtual int64_t clipped() const { return 0; }
};

/** All audio tracks of an output. Both ways to write the picture drive this alongside. */
class SoundTracks {
public:
    /** Adds the tracks to the output, which must not have been started. */
    SoundTracks(Output& out, const std::vector<SoundTrack>& tracks, const Layout& layout);
    void writeUntil(int64_t time);
    void finish();
    int64_t clipped() const;

private:
    std::vector<std::unique_ptr<SoundWriter>> writers_;
};

/**
 * Why this track cannot be copied into the container, or empty if it can. exact means that cuts can be
 * anywhere, not only where the picture can be copied too. May read a little of the files.
 */
std::string copyProblem(const SoundTrack& track, const Layout& layout, Container container, bool exact);

/** About how many bytes of packets this track has if it is copied. */
int64_t copiedBytes(const SoundTrack& track, const Layout& layout);

/** Whether the container can hold this kind of sound. */
bool canHold(Container container, AVCodecID codec);

/** The kind of file for sound of this codec on its own. */
Container soundFileFor(AVCodecID codec);

/** Writes a file with this track only. Returns the number of clipped samples. */
int64_t saveSound(const SoundTrack& track, const Layout& layout, Container container, int outFd, const Progress& progress);

/** Hash of each packet of an audio track, without ADTS headers, so copies can be compared. */
std::vector<int64_t> audioPacketHashes(const std::shared_ptr<const Media>& media, int track);
