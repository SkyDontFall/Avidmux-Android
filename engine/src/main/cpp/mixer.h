// SPDX-License-Identifier: GPL-3.0-or-later
#pragma once

#include "audio.h"

/**
 * Sums tracks and turns the sum down where it would be louder than -1 dBFS, with a gain that changes so slowly that nobody hears it as
 * distortion. The gain depends only on the 0.1 s before and after a sample, so a seek gives the same as playing up to there.
 */
class Mixer {
public:
    /** The result has this rate and these channels. */
    Mixer(const std::vector<SoundTrack>& tracks, const Layout& layout, const AudioFormat& format);

    /** Fills count samples per channel from sample first on, starting at offset in each plane. Going on where the last call ended is fast. */
    void read(int64_t first, float** planes, int offset, int count);
    /** The lowest gain so far. */
    double lowest() const { return lowest_; }

    static constexpr float LOUDEST = 0.8912509f;  // -1 dBFS

private:
    struct Part {
        std::unique_ptr<SoundStream> sound;
        std::vector<double> matrix;  // from its channels to those of the result, or empty if they are the same
        std::vector<std::vector<float>> block;
    };
    /** Makes the sum go on up to this sample. */
    void fillUntil(int64_t end);

    std::vector<Part> parts_;
    const int reach_;
    std::vector<std::vector<float>> sum_;  // of the samples from from_ on, per channel
    int64_t from_ = 0;
    double lowest_ = 1;
};
