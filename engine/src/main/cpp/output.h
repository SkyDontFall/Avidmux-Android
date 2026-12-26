// SPDX-License-Identifier: GPL-3.0-or-later
#pragma once

#include <exception>
#include <map>

#include "source.h"

/** Up to RawHevc for videos, the others for sound only. The app has the same order. */
enum class Container { Mp4, Mkv, Mov, Ts, Mpg, Flv, RawH264, RawHevc, M4a, Mp3, Ac3, Eac3, Flac, Ogg, Wav, Mka };

inline const char* muxerName(Container c) {
    constexpr const char* NAMES[] = {"mp4", "matroska", "mov", "mpegts", "vob", "flv", "h264", "hevc",
                                     "ipod", "mp3", "ac3", "eac3", "flac", "ogg", "wav", "matroska"};
    return NAMES[static_cast<int>(c)];
}
/** What users call it. */
inline const char* label(Container c) {
    constexpr const char* NAMES[] = {"MP4", "MKV", "MOV", "TS", "MPG", "FLV", "Raw H.264", "Raw HEVC",
                                     "M4A", "MP3", "AC3", "E-AC3", "FLAC", "OGG", "WAV", "MKA"};
    return NAMES[static_cast<int>(c)];
}
/** MP4 and the types that share its structure. */
inline bool isMp4(Container c) { return c == Container::Mp4 || c == Container::Mov || c == Container::M4a; }
/** A stream of video for other programs, with nothing around it. */
inline bool isRaw(Container c) { return c == Container::RawH264 || c == Container::RawHevc; }
/** Whether packets have times in the file. Without them, sound that starts late would start at once. */
inline bool hasTimes(Container c) { return c <= Container::Flv || c == Container::M4a || c == Container::Mka; }
/** Whether the file describes each track once. In others, one can start to play anywhere, so descriptions repeat. */
inline bool hasHeader(Container c) { return c != Container::Ts && c != Container::Mpg && !isRaw(c); }
/** Whether the file can say that the picture is turned, and which shape its pixels have. */
inline bool storesLook(Container c) { return isMp4(c) || c == Container::Mkv; }

/** What goes into a new file beside picture and sound. */
struct Extras {
    struct Chapter {
        int64_t start;  // nanoseconds in the new file
        std::string name;
    };
    /** What the file says about itself, by FFmpeg's names. The container must know them. */
    std::vector<std::pair<std::string, std::string>> tags;
    /** Whether tracks keep their names. Nothing else that they say about themselves is kept but their language. */
    bool trackNames = false;
    /** In order. */
    std::vector<Chapter> chapters;
    std::vector<Subtitles> subtitles;
};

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
    /** Adds these to a file that is this long, in nanoseconds. Must come before the tracks. */
    void add(const Extras& extras, int64_t length);
    /** Gives a new track the language of another one, and its name if tracks keep that. */
    void nameLike(AVStream* to, const AVStream* from) const;
    /** Stops before anything is written if about this many bytes do not fit on the phone. */
    void requireSpace(int64_t bytes) const;
    /** Sends the packets of this stream through a filter that makes each into one other. Its codec parameters must be set. */
    void filter(AVStream* stream, const char* name);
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
    std::pair<int64_t, int64_t> box(std::pair<int64_t, int64_t> in, const char* name, int number = 0);
    void writePlace();
    void turnOffTexts();

    struct Free {
        void operator()(AVFormatContext* c) const { avformat_free_context(c); }
    };
    FdIo io_;
    std::unique_ptr<FdIo> reader_;  // second look at the same file while the data moves
    std::unique_ptr<AVFormatContext, Free> ctx_;
    std::map<int, BsfPtr> filters_;  // by stream
    Container container_;
    double moveShare_;
    const Progress& progress_;
    std::exception_ptr stopped_;  // cannot travel through FFmpeg's C code
    int64_t packets_ = 0;
    bool trackNames_ = false;
    std::string place_;  // only for MP4, see writePlace()
};

/**
 * How players shall show the picture: turned clockwise by this much more than so far, and in this shape, width to height
 * as it is seen then. Without a shape, the pixels keep theirs.
 */
struct Look {
    int turn = 0;
    AVRational shape{0, 1};
    bool isPlain() const { return !turn && !shape.num; }
};

/** The shape of the source's pixels, from the file or else from the video itself. */
AVRational pixelAspect(const Source& source);

/** Writes the look to a stream of this size whose pixels and rotation are those of the source so far. */
void applyLook(AVStream* stream, const Look& look);

/** The time base that expresses every one of these exactly, if a reasonable one exists. */
AVRational commonTimeBase(const std::vector<AVRational>& bases);
