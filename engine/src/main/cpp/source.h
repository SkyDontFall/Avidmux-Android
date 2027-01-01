// SPDX-License-Identifier: GPL-3.0-or-later
#pragma once

#include <mutex>
#include <unordered_map>

#include "bitstream.h"
#include "common.h"
#include "fd_io.h"
#include "images.h"
#include "subtitles.h"

/** One video packet, in decode order. Times are in the video stream's time base. */
struct PacketEntry {
    enum : uint8_t {
        Clean = 1,        // decoding can start here
        Open = 2,         // decoding can start here once the leading frames are dropped
        Hidden = 4,       // never shown: before an edit list, a placeholder, or undecodable
        SecondField = 8,  // second field of the frame in the packet before
        Reference = 16,
        Bidirectional = 32,
    };
    int64_t pts, dts, duration;
    int64_t seekTime;  // timestamp the demuxer seeks by
    int64_t pos;
    int32_t size;
    int32_t frame = -1;  // position in presentation order, or -1
    uint8_t flags = 0;

    bool startable() const { return flags & (Clean | Open); }
};

struct Format {
    std::unique_ptr<Io> io;  // must outlive ctx
    struct Close {
        void operator()(AVFormatContext* c) const { avformat_close_input(&c); }
    };
    std::unique_ptr<AVFormatContext, Close> ctx;
    int video = -1;

    AVStream* videoStream() const { return ctx->streams[video]; }
    /** av_read_frame(), but throws if the storage fails. Damage inside the file is left to FFmpeg. */
    int read(AVPacket* pkt) const {
        const int err = av_read_frame(ctx.get(), pkt);
        io->requireReadable();
        return err;
    }
};

constexpr AVRational NANO{1, 1000000000};

/** When a track's sound starts and ends, in nanoseconds on the file's clock. */
struct Extent {
    int64_t start, end;
};

/** An opened input file with audio tracks. Immutable once built, so threads can share it. */
class Media {
public:
    virtual ~Media();
    Media(const Media&) = delete;

    /** Opens the file again with an independent read position. */
    virtual Format open() const = 0;
    const Format& format() const { return format_; }

    int soundTracks() const;
    /** Null if there is no such track. Counts audio tracks only. */
    const AVStream* soundStream(int track) const;
    virtual Extent extent(int track) const = 0;

protected:
    /** Without a file, for media that read in another way. */
    Media() = default;
    explicit Media(int fd);
    /** Reads the file from its start. */
    std::unique_ptr<FdIo> openFile() const;
    int fd_ = -1;
    int64_t size_ = 0;  // when it was opened first
    Format format_;
};

/** An opened video and its frame index. */
class Source : public Media {
public:
    Source(int fd, const Progress& progress);
    explicit Source(std::shared_ptr<Images> images);

    Format open() const override;
    Extent extent(int track) const override;

    const AVStream* video() const { return format_.videoStream(); }
    /** Codec parameters matching the packets a PacketReader returns. */
    const AVCodecParameters* videoParams() const { return videoParams_.get(); }
    const std::vector<PacketEntry>& packets() const { return packets_; }
    int frameCount() const { return static_cast<int>(frames_.size()); }
    /** Frames in presentation order; each value is an index into packets(). */
    const std::vector<int>& frames() const { return frames_; }
    const PacketEntry& frame(int n) const { return packets_[frames_[n]]; }
    int64_t frameEnd(int n) const;

    /** Packet to start decoding from to get this frame right. */
    int decodeStart(int frame) const;
    /** Frames a stream copy may start on. */
    const std::vector<int>& copyStarts() const { return copyStarts_; }
    /** Those of copyStarts() that can also follow another segment. */
    const std::vector<int>& joinStarts() const { return joinStarts_; }
    /** Last kept frames for copies that stop before a keyframe or at the end of the file. */
    const std::vector<int>& copyEnds() const { return copyEnds_; }

    /** Clockwise rotation a player applies: 0, 90, 180 or 270. */
    int rotation() const;
    int bitDepth() const;
    /** The H.264 or HEVC parameter sets that apply to this packet. */
    const std::vector<std::string>& setsAt(int packet) const;
    /** Whether they are not the same for the whole video, or differ from those in the file header. */
    bool setsChange() const { return sets_.size() > 1; }
    /** The pictures that this video is made of, or null for a usual video. */
    const Images* images() const { return images_.get(); }
    /** The subtitles made of text, in the order of the file. */
    const std::vector<std::shared_ptr<const TextTrack>>& texts() const { return texts_; }
    bool unpackBFrames() const { return unpackBFrames_; }
    /** How many seconds of the picture to read before the time of a sound, and after it, until the sound must have turned up. */
    int soundBefore() const { return soundBefore_; }
    int soundAfter() const { return soundAfter_; }
    /** Whether packets are found by their place in the file, as such files have no index. */
    bool byteSeek() const { return byteSeek_; }
    /** Which of packets() starts at this place in the file and has this size, or -1 if that is not certain. */
    int packetAt(int64_t pos, int size) const;
    /** What the first frame says about its size and colors, without the picture. It is decoded when this is asked for the first time. */
    const AVFrame* firstFrame() const;

private:
    void lookAtFirst(Images& images);
    void noteSets(const AVPacket* pkt, int lengthSize);
    void readPackets(const Progress& progress);
    void orderFrames(const std::vector<int64_t>& order);
    void findCutPoints();
    /** Finds out how long the sound packets are where neither the file nor the codec says so, as in FLV. */
    void measureSound();

    mutable std::once_flag firstOnce_;
    mutable FramePtr first_;
    mutable std::mutex extentsLock_;
    mutable std::unordered_map<int, Extent> extents_;
    std::shared_ptr<const Images> images_;
    std::vector<std::shared_ptr<const TextTrack>> texts_;
    ParamsPtr videoParams_;
    bool unpackBFrames_ = false, byteSeek_ = false;
    int soundBefore_ = 3, soundAfter_ = 5;
    std::vector<PacketEntry> packets_;
    std::vector<int> frames_, copyStarts_, joinStarts_, copyEnds_;
    std::vector<std::pair<int, std::vector<std::string>>> sets_;  // from which packet on they apply
    std::unordered_map<int64_t, int> packetAt_;  // file position -> first packet index
};

/**
 * What players count as time 0, in microseconds on the file's clock: transport and program streams start at their first
 * time stamp, others at 0.
 */
int64_t playerStart(const Source& source);

/** Reads packets of a Source from any point, keeping track of which indexed packet each one is. */
class PacketReader {
public:
    /** With onlySound, the number of a stream, all other sound is left out. */
    PacketReader(const Source& source, bool allStreams, int onlySound = -1);

    /** Moves so that the next video packet is at or before the given one. */
    void seek(int packetIndex);
    /**
     * Leaves out video from here to the next seek where that saves reading it (MP4 and MOV). For
     * callers that want the sound only.
     */
    void skipVideo();
    /** Reads one packet. index is set for video packets and -1 for others. False at the end. */
    bool next(AVPacket* pkt, int& index);
    AVFormatContext* format() const { return format_.ctx.get(); }
    int videoIndex() const { return format_.video; }

private:
    void reopen();
    bool readRaw(AVPacket* pkt);

    const Source& source_;
    bool allStreams_;
    int onlySound_;
    Format format_;
    BsfPtr unpack_;
    bool skipping_ = false;
    int nextIndex_ = 0;
    PacketPtr pending_;
};

BsfPtr openUnpacker(const AVStream* st);

/** The decoder that this app uses for a codec, or null. It never needs the phone's hardware. */
const AVCodec* softwareDecoder(AVCodecID id);

/** A packet far enough before the target that audio stored earlier in the file is not missed. Without seconds, as far as this file needs. */
int readFrom(const Source& source, int targetPacket, int seconds = 0);
