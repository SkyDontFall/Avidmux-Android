// SPDX-License-Identifier: GPL-3.0-or-later
#pragma once

#include "tempo.h"

/** Plays sound at a speed that changes from sample to sample. It gets higher when it is faster, as from a tape. */
class Glide {
public:
    /** place says which sample of the source, counted from the first one that is read, a sample of the result shows. It must not go back. */
    Glide(int channels, std::function<double(int64_t)> place);
    /** Takes from in as much as it needs, in order. */
    void read(float** planes, int offset, int count, const Tempo::Reading& in);

private:
    void fill(int64_t end, const Tempo::Reading& in);

    std::function<double(int64_t)> place_;
    std::vector<std::vector<float>> sound_;  // of the source, from first_ on
    int64_t first_, made_ = 0;
    std::vector<float> weights_;
};
