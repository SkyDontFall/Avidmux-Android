// SPDX-License-Identifier: GPL-3.0-or-later
#pragma once

#include <memory>
#include <string>
#include <vector>

#include "common.h"

/** Text that is shown for a while, as its codec writes it. Times are in nanoseconds on the file's clock. */
struct Cue {
    int64_t start, end;
    std::string data;
};

/** Subtitles made of text, from a video or a file of their own. */
class TextTrack {
public:
    /** Whether this app can read them. Pictures and what TV stations send are not text. */
    static bool isText(const AVStream* stream);
    explicit TextTrack(const AVStream* stream);
    /** Reads an SRT or ASS file, whose text must be UTF-8. */
    static std::shared_ptr<const TextTrack> read(const std::string& text);

    void add(const AVStream* stream, const AVPacket* pkt);
    /** To be called after the last packet. */
    void finish();

    const AVCodecParameters* params() const { return params_.get(); }
    const std::vector<Cue>& cues() const { return cues_; }
    /** What a viewer reads, without any style, in one line. */
    std::string plain(const Cue& cue) const;
    /** Whether it says where the camera was, as drones and dashboard cameras write it. */
    bool tellsPlace() const;

private:
    ParamsPtr params_;
    std::vector<Cue> cues_;
};

/** Turns cues of one track into what other codecs write. */
class TextDecoder {
public:
    explicit TextDecoder(const TextTrack& track);
    /** The lines of an ASS file that show the same. */
    std::vector<std::string> decode(const Cue& cue);
    /** The styles that these lines refer to. */
    std::string header() const;

private:
    CodecPtr codec_;
    PacketPtr packet_ = newPacket();
};

class Output;
class Source;
struct Layout;

/** A subtitle track of the result. */
struct Subtitles {
    int number = 0;  // counts the text subtitles of each video
    /** Instead of those, files that each belong to a video and follow its cuts, or without one, have the times of the edit. */
    struct Added {
        std::shared_ptr<const TextTrack> text;
        std::shared_ptr<const Source> of;
    };
    std::vector<Added> added;
    std::string language, name;
    bool isDefault = false;
};

/** Whether the output can hold subtitles. MP4 and MOV keep the text, but no style; MKV keeps both. */
bool holdsText(const Output& out);

/** The subtitle tracks of an output. Those without any text in the result are left out. */
class SubtitleTracks {
public:
    /** Adds the tracks to the output, which must not have been started. The picture has this size. */
    SubtitleTracks(Output& out, const std::vector<Subtitles>& tracks, const Layout& layout, int width, int height);
    ~SubtitleTracks();
    /** Writes what is due up to this time of the output, in nanoseconds. */
    void writeUntil(int64_t time);
    void finish() { writeUntil(INT64_MAX); }

private:
    struct Track;
    Output& out_;
    std::vector<Track> tracks_;
};
