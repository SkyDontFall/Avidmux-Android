// SPDX-License-Identifier: GPL-3.0-or-later
#pragma once

#include <exception>

#include "source.h"

/** The first two hold videos, the others sound only. */
enum class Container { Mp4, Mkv, M4a, Mp3, Ac3, Eac3, Flac, Ogg, Wav, Mka };

inline const char* muxerName(Container c) {
    constexpr const char* NAMES[] = {"mp4", "matroska", "ipod", "mp3", "ac3", "eac3", "flac", "ogg", "wav", "matroska"};
    return NAMES[static_cast<int>(c)];
}
/** What users call it. */
inline const char* label(Container c) {
    constexpr const char* NAMES[] = {"MP4", "MKV", "M4A", "MP3", "AC3", "E-AC3", "FLAC", "OGG", "WAV", "MKA"};
    return NAMES[static_cast<int>(c)];
}
inline bool isMp4(Container c) { return c == Container::Mp4 || c == Container::M4a; }
/** Whether packets have times in the file. Without them, sound that starts late would start at once. */
inline bool hasTimes(Container c) { return isMp4(c) || c == Container::Mkv || c == Container::Mka; }

/**
 * A file being written. MP4 files get their index (the moov atom) in front of the media data, so they can
 * start playing while they download. FFmpeg does that by moving the finished data back a little, which
 * this class lets it do through our file descriptor, with progress and cancel.
 */
class Output {
public:
    /** Writes through a private duplicate of fd. moveShare is the part of the progress bar the move gets. */
    Output(int fd, Container container, double moveShare, const Progress& progress);
    Output(const Output&) = delete;

    AVFormatContext* mux() const { return ctx_.get(); }
    Container container() const { return container_; }
    /** Stops before anything is written if about this many bytes do not fit on the phone. */
    void requireSpace(int64_t bytes) const;
    void start();
    /** Takes over the packet, whose stream and times are already the output's. */
    void write(AVPacket* pkt);
    /** Progress of everything before finish(), 0..1. */
    void report(double done) const;
    void finish();

private:
    static int openAgain(AVFormatContext* s, AVIOContext** pb, const char* url, int flags, AVDictionary** options);
    static int closeAgain(AVFormatContext* s, AVIOContext* pb);
    int watch(int64_t position);

    struct Free {
        void operator()(AVFormatContext* c) const { avformat_free_context(c); }
    };
    FdIo io_;
    std::unique_ptr<FdIo> reader_;  // second look at the same file while the data moves
    std::unique_ptr<AVFormatContext, Free> ctx_;
    Container container_;
    double moveShare_;
    const Progress& progress_;
    std::exception_ptr stopped_;  // cannot travel through FFmpeg's C code
    int64_t packets_ = 0;
};

/** Copies title, date and place, the tags people notice when they go missing. */
void copyMetadata(AVFormatContext* out, const AVFormatContext* in);

/** The time base that expresses every one of these exactly, if a reasonable one exists. */
AVRational commonTimeBase(const std::vector<AVRational>& bases);
