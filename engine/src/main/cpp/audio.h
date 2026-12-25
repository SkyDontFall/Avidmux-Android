// SPDX-License-Identifier: GPL-3.0-or-later
#pragma once

#include "tempo.h"
#include "sound.h"

extern "C" {
#include <libswresample/swresample.h>
}

struct SwrDeleter {
    void operator()(SwrContext* c) const { swr_free(&c); }
};

/** Format of decoded sound. Samples are always planar float. */
struct AudioFormat {
    int rate = 48000;
    AVChannelLayout layout = AV_CHANNEL_LAYOUT_STEREO;
    int inputs = 0;           // see SoundTrack
    std::vector<int> map{};
    int speed = 100;  // in percent. Faster sound gets higher, as from a tape.
};

/**
 * Decodes one audio track as a continuous run of samples that starts exactly at a given time. Gaps in the
 * source become silence; overlaps are dropped.
 */
class AudioReader {
public:
    /** Times are in nanoseconds on the file's clock. Nothing after until will be read. */
    AudioReader(std::shared_ptr<const Media> media, int track, int64_t from, int64_t until, const AudioFormat& format);
    ~AudioReader();

    /** Starts again at another time of the same track. */
    void restart(int64_t from, int64_t until);
    const Media* media() const { return media_.get(); }
    int track() const { return track_; }

    /** Fills count samples per channel, starting at offset in each plane. */
    void read(float** planes, int offset, int count);

private:
    bool decodeMore();
    void openResampler(const AVFrame* f);
    void feed(const uint8_t** data, int samples);
    void feedSilence(int samples);
    void feedFrame(const AVFrame* f, int skip);

    std::shared_ptr<const Media> media_;
    int track_;
    AudioFormat format_;
    std::unique_ptr<SoundPackets> packets_;
    CodecPtr decoder_;
    std::unique_ptr<SwrContext, SwrDeleter> swr_;
    std::vector<std::vector<float>> buffer_;  // converted samples not read yet, per channel
    size_t bufferStart_ = 0;
    const AVStream* stream_ = nullptr;
    int64_t from_ = 0;      // nanoseconds
    int64_t silence_ = 0;   // input samples of a gap that are still to come
    FramePtr waiting_;      // what follows that gap
    int64_t consumed_ = 0;  // input samples handed to the resampler so far
    int inRate_ = 0, inFormat_ = -1, inChannels_ = 0;
    bool inputDone_ = false, finished_ = false;
};

/**
 * The finished sound of an output track before encoding: cut, moved, mixed, resampled and with its gain. The
 * preview, the search for the peak and every export read this.
 */
class SoundStream {
public:
    SoundStream(const SoundTrack& track, const Layout& layout, const AVChannelLayout* channels = nullptr);

    const AudioFormat& format() const { return format_; }
    /** In samples per channel. */
    int64_t length() const { return length_; }
    /** Goes to a sample of the output. */
    void seek(int64_t sample);
    /** Fills count samples per channel, starting at offset in each plane. After the end there is silence. */
    void read(float** planes, int offset, int count);
    /** Samples so far that the gain pushed past the highest value there is. */
    int64_t clipped() const { return clipped_; }

private:
    /** How many samples before a place in the middle of a piece to start reading. */
    int64_t warmUp(const Piece& p) const;
    int64_t sampleAt(int64_t time) const { return av_rescale(time, format_.rate, NANO.den); }

    std::vector<Piece> pieces_;
    AudioFormat format_;
    float gain_;
    int64_t length_, at_ = 0, clipped_ = 0;
    size_t piece_ = 0;
    /** Gets ready to read a piece from the current place on. */
    void start(const Piece& p);
    void take(float** planes, int offset, int count);

    std::unique_ptr<AudioReader> reader_;
    std::unique_ptr<Tempo> tempo_;  // for a piece at another speed that keeps its pitch
    int readerSpeed_ = 100;
    bool ready_ = false;  // the reader is at at_
};

/**
 * How loud a track of a file is from moment to moment, for drawing it: the highest absolute sample value in each
 * stretch of 5 ms. Stretch 0 begins at time 0 of the file's clock.
 */
class Loudness {
public:
    static constexpr int64_t STRETCH = 5000000;  // nanoseconds

    /** Mixed to these channels. inputs and map are as in SoundTrack. */
    Loudness(std::shared_ptr<const Media> media, int track, int channels, int inputs, std::vector<int> map);
    /** Fills count stretches from number first on. Going on where the last call ended is fast. */
    void read(int64_t first, float* out, int count);

private:
    std::shared_ptr<const Media> media_;
    int track_;
    AudioFormat format_;
    std::unique_ptr<AudioReader> reader_;
    int64_t next_ = INT64_MIN;  // the stretch the reader is at
    std::vector<std::vector<float>> block_;
    std::vector<float*> planes_;
};

/** The highest absolute sample value of the track before its gain, 1 being full scale. */
double peakOf(const SoundTrack& track, const Layout& layout, const Progress& progress);
