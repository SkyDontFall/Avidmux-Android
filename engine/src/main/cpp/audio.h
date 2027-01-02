// SPDX-License-Identifier: GPL-3.0-or-later
#pragma once

#include "glide.h"
#include "noise.h"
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

/** Reads a track from a place back to the start. */
class BackwardReader {
public:
    /** Begins with what is heard before this time of the file, in nanoseconds. */
    BackwardReader(std::shared_ptr<const Media> media, int track, int64_t from, const AudioFormat& format);
    void read(float** planes, int offset, int count);

private:
    AudioReader reader_;
    const int64_t from_;
    const int rate_;
    int64_t blocks_ = 0;  // seconds read so far
    std::vector<std::vector<float>> block_;
    int left_ = 0;  // of the block, read from its end
};

/** How FFmpeg mixes these channels to those: one number for each channel of out and in, row by row. */
std::vector<double> mixingMatrix(const AVChannelLayout& in, const AVChannelLayout& out);

class Mixer;

/**
 * The finished sound of an output track before encoding: cut, moved, mixed, resampled and with its gain. The
 * preview, the search for the peak and every export read this.
 */
class SoundStream {
public:
    /** clips says whether what gets too loud is cut off. */
    SoundStream(const SoundTrack& track, const Layout& layout, const AVChannelLayout* channels = nullptr, bool clips = true);
    ~SoundStream();

    const AudioFormat& format() const { return format_; }
    /** In samples per channel. */
    int64_t length() const { return length_; }
    /** Goes to a sample of the output. */
    void seek(int64_t sample) { pos_ = sample; }
    /** Fills count samples per channel, starting at offset in each plane. After the end there is silence. */
    void read(float** planes, int offset, int count);
    /** Of what was read so far. */
    SoundReport report() const;

private:
    /** The pieces one after the other, from at_ on. In a transition, the one becomes the other evenly, so that no sample gets louder than those of both. */
    void seekPieces(int64_t sample);
    void readPieces(float** planes, int offset, int count);
    /** The same without noise. */
    void seekClean(int64_t sample);
    void readClean(float** planes, int offset, int count);
    /** The same with another pitch, from this sample on. */
    void pitched(float** planes, int offset, int count, int64_t at);
    /** The same with the shape. */
    void shaped(float** planes, int offset, int count, int64_t at);
    /** What the volume curve and the fades multiply this sample with. */
    double envelope(int64_t sample) const;

    std::unique_ptr<Mixer> mixer_;  // instead of all that follows, for a track that has parts
    const bool clips_;
    SoundTrack track_;  // only noise, pitch, curve and ramps count here
    int64_t pos_ = 0;   // of the output
    std::unique_ptr<NoiseRemover> cleaner_;
    int64_t cleanAt_ = -1;  // the sample it goes on with
    std::unique_ptr<Glide> pitchGlide_;
    std::unique_ptr<Tempo> pitchTempo_;
    int64_t pitchAt_ = -1;  // the sample the pitch goes on with
    /** How many samples before a place in the middle of a piece to start reading. */
    int64_t warmUp(const Piece& p) const;
    int64_t sampleAt(int64_t time) const { return av_rescale(time, format_.rate, NANO.den); }

    std::vector<Piece> pieces_;
    AudioFormat format_;
    float gain_;
    std::unique_ptr<Shaper> shaper_;
    int64_t shaperAt_ = 0;  // the sample the shaper goes on with
    int64_t length_, at_ = 0, clipped_ = 0;
    size_t piece_ = 0;

    /** Reads one piece. */
    struct Voice {
        size_t piece = SIZE_MAX;
        int64_t at = 0;  // the sample it goes on with
        std::unique_ptr<AudioReader> reader;
        std::unique_ptr<BackwardReader> backward;  // instead of the reader for a piece that is reversed
        // What makes another speed of what they read, if the reader cannot do it alone.
        std::unique_ptr<Tempo> tempo;
        std::unique_ptr<Glide> glide;
        int readerSpeed = 100;
        bool reversing = false;
    };
    Voice now_, next_;  // the current piece, and in a transition the one after it
    std::vector<std::vector<float>> mixed_;  // what next_ has read

    int64_t endOf(size_t piece) const { return sampleAt(pieces_[piece].out + pieces_[piece].length); }
    /** Gets ready to read a piece from the current place on. */
    void start(Voice& v, size_t piece);
    static void take(Voice& v, float** planes, int offset, int count);
    /** Fills count samples from the current place on, with the fades of this piece alone. */
    void readPiece(Voice& v, size_t piece, float** planes, int offset, int count);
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

/**
 * The silent parts of the track as it is heard, in microseconds of the result: where no sample of any channel reaches [limit] (1 being
 * full scale) for at least [shortestUs]. [keepUs] stays at each end of each part. In order, start inclusive, end exclusive.
 */
std::vector<std::pair<int64_t, int64_t>> silencesOf(const SoundTrack& track, const Layout& layout, double limit, int64_t shortestUs,
                                                     int64_t keepUs, const Progress& progress);
