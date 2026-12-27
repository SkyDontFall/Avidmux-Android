// SPDX-License-Identifier: GPL-3.0-or-later
#include "mixer.h"

#include <algorithm>
#include <cmath>
#include <deque>

/** Gains are whole numbers of this, so that their sums do not depend on where reading began. */
constexpr int64_t ONE = 1 << 30;

Mixer::Mixer(const std::vector<SoundTrack>& tracks, const Layout& layout, const AudioFormat& format)
    : reach_(std::max(1, format.rate / 20)), sum_(size_t(format.layout.nb_channels)) {
    const int out = format.layout.nb_channels;
    for (const auto& track : tracks) {
        if (track.rate != format.rate || !track.parts.empty()) throw Error("These tracks cannot be mixed.");
        Part p;
        // What has a number of channels of its own is mixed to that first.
        p.sound = std::make_unique<SoundStream>(track, layout, track.channels == out ? &format.layout : nullptr, false);
        const AVChannelLayout& own = p.sound->format().layout;
        if (own.nb_channels != out) {
            p.matrix.resize(size_t(out) * size_t(own.nb_channels));
            check(swr_build_matrix2(&own, &format.layout, M_SQRT1_2, M_SQRT1_2, 0, 1, 1, p.matrix.data(), own.nb_channels, AV_MATRIX_ENCODING_NONE, nullptr), "Converting audio");
        }
        p.block.resize(size_t(own.nb_channels));
        parts_.push_back(std::move(p));
    }
}

void Mixer::fillUntil(int64_t end) {
    const size_t had = sum_[0].size(), count = size_t(end - from_) - had;
    for (auto& s : sum_) s.resize(had + count);
    // There is nothing before the start.
    const auto silent = size_t(std::clamp<int64_t>(-(from_ + int64_t(had)), 0, int64_t(count))), n = count - silent;
    if (!n) return;
    for (auto& p : parts_) {
        std::vector<float*> to;
        for (auto& b : p.block) b.resize(std::max(b.size(), n)), to.push_back(b.data());
        p.sound->read(to.data(), 0, int(n));
        for (size_t o = 0; o < sum_.size(); o++) {
            float* sum = sum_[o].data() + had + silent;
            for (size_t c = 0; c < to.size(); c++) {
                const auto share = p.matrix.empty() ? float(o == c) : float(p.matrix[o * to.size() + c]);
                if (share != 0)
                    for (size_t i = 0; i < n; i++) sum[i] += to[c][i] * share;
            }
        }
    }
}

void Mixer::read(int64_t first, float** planes, int offset, int count) {
    // The gain of a sample is the mean of the gains within its reach, each the lowest that any sample within the reach of that place needs.
    // So it is never higher than what the sample itself needs.
    const int64_t begin = first - 2 * reach_, end = first + count + 2 * reach_;
    if (sum_[0].empty() || begin < from_ || begin > from_ + int64_t(sum_[0].size())) {
        for (auto& s : sum_) s.clear();
        for (auto& p : parts_) p.sound->seek(std::max<int64_t>(0, begin));
    } else {
        for (auto& s : sum_) s.erase(s.begin(), s.begin() + ptrdiff_t(begin - from_));
    }
    from_ = begin;
    if (begin + int64_t(sum_[0].size()) < end) fillUntil(end);

    const int all = count + 4 * reach_, wide = 2 * reach_ + 1;
    std::vector<int64_t> needed(size_t(all), ONE);
    bool loud = false;
    for (int i = 0; i < all; i++) {
        float peak = 0;
        for (const auto& s : sum_) peak = std::max(peak, std::abs(s[size_t(i)]));
        if (peak > LOUDEST) needed[size_t(i)] = int64_t(double(LOUDEST) / peak * double(ONE)), loud = true;
    }
    for (size_t c = 0; c < sum_.size(); c++) std::copy_n(sum_[c].begin() + 2 * reach_, count, planes[c] + offset);
    if (!loud) return;

    std::vector<int64_t> lowest(size_t(all - wide + 1));
    std::deque<int> low;  // places with ever higher gains, of which the first is the lowest in the window
    for (int i = 0; i < all; i++) {
        while (!low.empty() && needed[size_t(low.back())] >= needed[size_t(i)]) low.pop_back();
        low.push_back(i);
        if (low.front() <= i - wide) low.pop_front();
        if (i >= wide - 1) lowest[size_t(i - wide + 1)] = needed[size_t(low.front())];
    }
    int64_t sum = 0;
    for (int i = 0; i < wide - 1; i++) sum += lowest[size_t(i)];
    for (int i = 0; i < count; i++) {
        sum += lowest[size_t(i + wide - 1)];
        if (sum < ONE * wide) {
            const double gain = double(sum) / double(ONE * wide);
            lowest_ = std::min(lowest_, gain);
            for (size_t c = 0; c < sum_.size(); c++) planes[c][offset + i] *= float(gain);
        }
        sum -= lowest[size_t(i)];
    }
}
