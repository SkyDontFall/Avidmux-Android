// SPDX-License-Identifier: GPL-3.0-or-later
#pragma once

#include <cstdint>
#include <functional>
#include <vector>

/**
 * Makes sound faster or slower and keeps its pitch. The result is made of short pieces of the sound that overlap, each from
 * near the place where the speed puts it, moved a little so that it fits to the one before. FFmpeg's atempo does the same,
 * but moves the pieces so far that slow sound is heard up to an eighth of a second away from its picture.
 */
class Tempo {
public:
    /** Fills count samples for each channel, starting at offset in each plane. */
    using Reading = std::function<void(float** planes, int offset, int count)>;

    /** place says which sample of the source, counted from the first one that is read, a sample of the result shows. It must not go back. */
    Tempo(int channels, int rate, std::function<int64_t(int64_t)> place);
    /** Takes from in as much as it needs, in order. */
    void read(float** planes, int offset, int count, const Reading& in);

private:
    void nextBlock(const Reading& in);
    /** Has the sound up to this sample ready. */
    void fill(int64_t end, const Reading& in);
    /** How far from the wished place, at most reach_ samples, the sound goes on best after what is heard now. */
    int64_t bestStart(int64_t wished) const;
    const float* at(size_t channel, int64_t sample) const { return sound_[channel].data() + (sample - first_); }

    std::function<int64_t(int64_t)> place_;
    int step_, reach_;
    std::vector<std::vector<float>> sound_;  // of the source, from first_ on
    std::vector<float> mix_;                 // all channels of it together, to compare
    int64_t first_ = 0;
    int64_t next_ = 0;    // where the piece that is heard now goes on
    int64_t blocks_ = 0;  // made so far
    std::vector<std::vector<float>> block_;
    int used_;            // of the block
    std::vector<float> fade_;
};
