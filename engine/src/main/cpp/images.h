// SPDX-License-Identifier: GPL-3.0-or-later
#pragma once

#include "common.h"
#include "fd_io.h"

/**
 * Numbered pictures that are read as if they were the frames of one MOV file, so that the rest of the engine needs to
 * know little about them. The first one sets size and colors. A picture is opened only while it is read.
 */
class Images {
public:
    /** open(i) gives a file descriptor that the reader closes, or -1. It may be called from any thread. */
    Images(std::vector<std::string> names, std::vector<int64_t> sizes, AVRational rate, std::function<int(int)> open);

    int count() const { return static_cast<int>(sizes_.size()); }
    /** In messages, names need “ and ” around them, as the app keeps what is between those out of its log. */
    const std::string& name(int i) const { return names_[i]; }
    AVCodecID codec() const { return codec_; }
    /** Where the data of a picture starts in the file that these seem to be. */
    int64_t place(int i) const { return places_[i]; }
    int size(int i) const { return static_cast<int>(sizes_[i]); }
    /** How long each is shown, in units of timeBase(). */
    int64_t length() const { return length_; }
    AVRational timeBase() const { return {1, timescale_}; }

    std::unique_ptr<Io> read() const;

    /** Takes size and colors from the first picture. */
    void setLook(const AVFrame* first);
    int width() const { return look_->width; }
    int height() const { return look_->height; }
    const AVFrame* look() const { return look_.get(); }
    /**
     * A picture as a frame of the video: turned as its Exif data says, transparent parts black, and fitted into the size
     * of the first one with black borders.
     */
    FramePtr fit(FramePtr picture) const;

private:
    class Reader;

    int openPicture(int i) const;

    const std::vector<std::string> names_;
    const std::vector<int64_t> sizes_;
    const std::function<int(int)> open_;
    std::vector<int64_t> places_;  // one more than there are pictures: the end
    std::string header_;
    AVCodecID codec_ = AV_CODEC_ID_NONE;
    int timescale_ = 0;
    int64_t length_ = 0;
    FramePtr look_;
};

/** A picture file, such as PNG, JPEG or WebP, as RGBA with 8 bits: upright as its Exif data says, with what is transparent. */
FramePtr readPicture(const std::string& path);

/** A decoded picture as RGBA with 8 bits, with what is transparent. */
FramePtr rgbaOf(const AVFrame* f);
