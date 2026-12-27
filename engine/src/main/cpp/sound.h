// SPDX-License-Identifier: GPL-3.0-or-later
#pragma once

#include "shaper.h"
#include "effects.h"
#include "motion.h"
#include "source.h"

/**
 * Frames first..last of a source, inclusive, in display order. This is the one place that turns times of the source into
 * times of the result.
 */
struct Segment {
    std::shared_ptr<const Source> source;
    int first, last;
    Effects effects = {};  // count only where frames are decoded for an output with a size of its own
    Motion motion = {};

    int count() const { return last - first + 1; }
    /** The number in the source of the frame that is seen as number k. */
    int shownAt(int k) const;
    /** When that one begins, counted from the start of the segment. For the count of frames, how long the segment takes. */
    int64_t begin(int k, AVRational base) const;
    int64_t length(AVRational base) const { return begin(count(), base); }
    double seconds() const { return double(length(NANO)) / 1e9; }
    /** When this place of the source is seen or heard, counted in nanoseconds from the first frame and from the start of the segment. */
    int64_t timeAt(int64_t place) const;
    /** Where playing begins in the source, in nanoseconds since the first frame of all: at the end if it is reversed. */
    int64_t startPlace() const;
    /** In this one, the frames begin at whole numbers, if there is no ramp. */
    AVRational timeBase() const;
};

/** An opened audio file, or the sound of a video of which nothing else is wanted. */
class SoundFile : public Media {
public:
    SoundFile(int fd, const Progress& progress);

    Format open() const override;
    /** Without the delay and padding that encoders add, where the file states them. */
    Extent extent(int track) const override { return tracks_.at(track).extent; }

    /** A packet some time after the last one noted, for finding places again. */
    struct Point {
        int64_t time;  // nanoseconds
        int64_t position;
    };
    const std::vector<Point>& points(int track) const { return tracks_.at(track).points; }
    /** Time stamps in the file itself allow seeking. Otherwise, they are only known when reading from the start. */
    enum class Seeking { None, Time, Position };
    Seeking seeking() const { return seeking_; }

private:
    struct Track {
        Extent extent{INT64_MAX, 0};
        std::vector<Point> points;
    };
    int64_t firstSample(int track) const;
    std::vector<Track> tracks_;
    Seeking seeking_ = Seeking::None;
};

/** Reads the packets of one audio track from any point. */
class SoundPackets {
public:
    static std::unique_ptr<SoundPackets> of(const std::shared_ptr<const Media>& media, int track);
    virtual ~SoundPackets() = default;
    /** Goes to some place before this time. What follows until is not needed. Both in nanoseconds on the file's clock. */
    virtual void seek(int64_t from, int64_t until) = 0;
    /** False at the end. */
    virtual bool next(AVPacket* pkt) = 0;
};

/** How long a decoder plays this packet, in nanoseconds. */
int64_t packetLength(const AVStream* st, const AVPacket* pkt);
/** When a packet is due, in nanoseconds, or AV_NOPTS_VALUE. */
int64_t packetTime(const AVStream* st, const AVPacket* pkt);

enum class SoundCodec { Copy, Aac, Ac3, Flac, Pcm, Opus, Mp3 };

/** An audio track of the result. */
struct SoundTrack {
    std::shared_ptr<const SoundFile> file;  // an added file, or null for the videos' own sound
    int track = 0;                          // of the added file, or of the videos
    bool ownLanguage = true;                // else the one below
    std::string language;
    bool isDefault = false;
    int64_t shift = 0;  // nanoseconds, positive is later
    SoundCodec codec = SoundCodec::Copy;
    // The rest matters only when converting.
    int rate = 48000, channels = 2;
    int inputs = 0;        // channels that map refers to
    std::vector<int> map;  // the input for each channel, or -1 for silence; empty mixes as usual
    double gain = 1;
    Shape shape;    // before the gain
    int pitch = 0;  // in semitones, before the shape; the length stays
    int tempo = 100;  // of an added file, in percent; its pitch stays
    /** Points of the volume curve: seconds since the start of the export, and dB. Straight in dB between them. After the gain. */
    std::vector<std::pair<double, double>> curve;
    /** A fade: in seconds since the start of the export, silent at zero and as it is at full, straight in between. Only inside of the zone. */
    struct Ramp {
        double zoneStart, zoneEnd, zero, full;
    };
    std::vector<Ramp> ramps;
    int64_t bitrate = 0;
    int bits = 16;
};

/** Where the picture goes. All times are in nanoseconds. */
struct Layout {
    struct Part {
        Segment segment;
        int64_t out, length;
    };
    std::vector<Part> parts;
    int64_t length = 0;
    int64_t start = 0;  // when in the edited video the export begins; added files start with the edited video

    /** With times rounded to this base, as the video track has it. */
    static Layout of(const std::vector<Segment>& segments, AVRational base, int64_t start = 0);
};

/** A run of sound without a cut: what the file has from `from` on goes to `out`, or if it is reversed, what comes before. In nanoseconds. length is that of the result. */
struct Piece {
    int64_t out, length;
    std::shared_ptr<const Media> media;  // null is silence
    int track;
    int64_t from;
    Motion motion = {};
    int64_t place = 0;  // of from, counted as the motion does
};

/**
 * The one place that turns cuts, time shifts and added files into times. The videos' own sound moves against
 * its picture in the source; an added file moves against the edited video.
 */
std::vector<Piece> piecesOf(const SoundTrack& track, const Layout& layout);
