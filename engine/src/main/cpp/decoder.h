// SPDX-License-Identifier: GPL-3.0-or-later
#pragma once

#include <map>

#include "sound.h"

/** The phone's decoder failed or gave something else than the video says. FFmpeg's can still decode it. */
struct PhoneDecoderError : Error {
    using Error::Error;
};

/** What playing backwards keeps of a group of pictures. A longer group is decoded in several passes. */
constexpr int64_t BACKWARD_CACHE = 256 << 20;

/** Decodes frames of a Source by frame number, in software or with the phone's decoder. Not thread-safe. */
class FrameDecoder {
public:
    /** With phones, get() throws PhoneDecoderError where the phone's decoder fails. It never switches to software. */
    explicit FrameDecoder(const Source& source, int64_t cacheBytes = 160 << 20, bool phones = false);
    /**
     * For small pictures of keyframes: decodes nothing after the frame that is asked for, takes one processor core and
     * leaves out the smoothing of block edges, so the values are not exact.
     */
    static std::unique_ptr<FrameDecoder> rough(const Source& source);

    /** Returns exactly frame n. The pointer stays valid until the next call. The phone's decoder may use another layout, see planes(). */
    const AVFrame* get(int n);
    /** The layout in which FFmpeg's decoder gives these pictures, or none if get() has not used the phone's yet. */
    AVPixelFormat planes() const { return model_ ? static_cast<AVPixelFormat>(model_->format) : AV_PIX_FMT_NONE; }
    int errors() const { return errors_; }

private:
    enum class How { Exact, Rough, Phones };
    FrameDecoder(const Source& source, int64_t cacheBytes, How how);
    [[noreturn]] void fail(const std::string& what) const;
    void adopt(FramePtr& frame, int n);
    void start(int packetIndex);
    void sendNext();
    void keep(FramePtr frame, int n, int target);

    const Source& source_;
    PacketReader reader_;
    CodecPtr codec_;
    std::map<int, FramePtr> cache_;
    int64_t cacheBytes_, cached_ = 0;
    int nextPacket_ = -1;   // -1: not started
    int lastFrame_ = -1;    // highest frame number the decoder has returned since start()
    int firstFrame_ = -1;   // frame number of the packet decoding started from
    bool draining_ = false;
    int errors_ = 0;
    const How how_;
    FramePtr model_;  // a frame that FFmpeg decoded, for what the phone's decoder does not say or says differently
};

/** The same samples with each color in a plane of its own, as FFmpeg's decoders give them. */
FramePtr inPlanes(const AVFrame* f, AVPixelFormat planes);

/**
 * Compares both decoders for each video of the segments: 24 frames from the first keyframe that is needed, and 24 from the
 * keyframe nearest to the middle of what is used. Returns what is different, or nothing. Throws PhoneDecoderError if the
 * phone's decoder fails.
 */
std::string phoneDecoderDifference(const std::vector<Segment>& segments, const Progress& progress);

/** For tests: from now on, the phone's decoder fails at one frame and changes one sample of another. -1 for never. */
void breakPhoneDecoder(int failAt, int changeAt);
