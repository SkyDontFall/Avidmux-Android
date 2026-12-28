// SPDX-License-Identifier: GPL-3.0-or-later
#pragma once

#include "common.h"

/**
 * The pictures of a GIF, APNG or WebP file, each as a whole one, with the times that the file says. A file with one picture works too. It reads forward and
 * keeps only the last picture; to go back, it starts again. Not thread-safe.
 */
class Animated {
public:
    explicit Animated(std::string path);
    ~Animated();

    /** Which picture is seen at this time after the start, in microseconds: from the start again after the end, or else the last one stays. */
    int numberAt(int64_t time, bool repeats) const;
    /** Picture n as RGBA with 8 bits. The pointer stays valid until the next call. */
    const AVFrame* get(int n);
    /** How long all of them take, in microseconds. */
    int64_t length() const { return ends_.back(); }

private:
    struct File;
    const std::string path_;
    std::vector<int64_t> ends_;  // of each picture
    std::unique_ptr<File> file_;
    FramePtr now_;
    int number_ = -1;
};
