// SPDX-License-Identifier: GPL-3.0-or-later
#pragma once

#include <memory>
#include <string>
#include <vector>

#include "stage.h"

class Source;
class TextTrack;
struct ass_image;
struct ass_track;

/** Gives libass the font file that the app brings. All text is drawn with it, so that it looks the same everywhere. */
void useFont(std::string data);
bool hasFont();

/** The font size in a line of ASS for a text of this size, in thousandths of the output's height. */
double fontSizeOf(int size, double height);
/** The script that libass reads for these texts in an output of this size. Letters are as large as in one of this height, or of its own if that is 0. */
std::string textScript(const std::vector<const Effects::Text*>& texts, Size output, double height = 0);

/** Texts and subtitles that libass draws onto the finished picture. */
class TextLayer {
public:
    /** The source must stay as long as this. Throws if a subtitle file cannot be read. */
    TextLayer(const Effects& effects, const Source& source, Size output, const Colors& colors);
    ~TextLayer();
    TextLayer(const TextLayer&) = delete;
    TextLayer& operator=(const TextLayer&) = delete;

    /**
     * This text as RGBA whose colors are multiplied with alpha, as it is in an output of this size that is made larger by scale. The middle of the picture is the
     * place of the text, whose align must be 5, and everything that is drawn is in it.
     */
    static FramePtr picture(const Effects::Text& text, Size output, double scale);

    /** Whether it can draw anything at all. */
    bool any() const { return !texts_.empty() || subtitles_; }
    /**
     * Draws what is seen in the frame of the source that starts at this time: time counts from the first frame, in microseconds,
     * and pts is that of the frame, in nanoseconds. f is YUV 4:2:0 and writable. Returns whether it drew something.
     */
    bool put(AVFrame* f, int64_t time, int64_t pts);

private:
    struct Library;
    static std::unique_ptr<Library> open();
    void putImages(AVFrame* f, const ass_image* images) const;

    const Size size_;
    const Colors colors_;
    std::vector<Effects::Text> texts_;
    std::unique_ptr<Library> lib_;
    std::vector<bool> shown_;  // which of texts_ the track has now
    ass_track* textTrack_ = nullptr;
    ass_track* subtitles_ = nullptr;
    int64_t offset_ = 0;  // what is subtracted from pts for the time of the subtitles
};
