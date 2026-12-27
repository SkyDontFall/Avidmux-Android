// SPDX-License-Identifier: GPL-3.0-or-later
#include "glide.h"

#include <algorithm>
#include <cmath>
#include <numbers>

namespace {

/** How many waves of the highest tone each value looks at, to each side. */
constexpr int REACH = 16;
constexpr int STEPS = 512;
/** The highest speed there is. */
constexpr int FASTEST = 4;
/** A little lower than what fits, as the filter is not a wall. */
constexpr double ROOM = 0.94;

/** The usual filter for new sample rates: a sinc that fades out, at STEPS places for each sample. */
const std::vector<float>& filter() {
    static const std::vector<float> values = [] {
        std::vector<float> v(REACH * STEPS + 2);
        for (int i = 0; i < REACH * STEPS; i++) {
            const double x = double(i) / STEPS, turn = std::numbers::pi * x, fade = std::cos(turn / REACH / 2);
            v[i] = float((i ? std::sin(turn) / turn : 1) * fade * fade);
        }
        return v;
    }();
    return values;
}

}  // namespace

Glide::Glide(int channels, std::function<double(int64_t)> place) : place_(std::move(place)), sound_(channels), first_(-2 * REACH * FASTEST) {
    // Before the first sample, there is silence.
    for (auto& s : sound_) s.assign(size_t(-first_), 0.f);
}

void Glide::fill(int64_t end, const Tempo::Reading& in) {
    const size_t before = sound_[0].size();
    const int64_t have = first_ + int64_t(before);
    if (end <= have) return;
    const int more = int(std::max<int64_t>(end - have, 2048));
    std::vector<float*> planes;
    for (auto& s : sound_) s.resize(before + more), planes.push_back(s.data());
    in(planes.data(), int(before), more);
}

void Glide::read(float** planes, int offset, int count, const Tempo::Reading& in) {
    const auto& h = filter();
    double at = place_(made_);
    for (int i = 0; i < count; i++) {
        const double next = place_(made_ + 1), speed = std::clamp(next - at, 1e-3, double(FASTEST));
        // Faster sound loses what would be too high to hear or to store.
        const double narrow = std::min(1., 1 / speed) * ROOM, reach = REACH / narrow;
        const int64_t from = std::max(first_, int64_t(std::ceil(at - reach))), to = int64_t(std::floor(at + reach));
        fill(to + 1, in);
        weights_.resize(size_t(to - from + 1));
        for (int64_t k = from; k <= to; k++) {
            const double x = std::abs(double(k) - at) * narrow * STEPS;
            const int step = int(x);
            weights_[size_t(k - from)] = step >= REACH * STEPS ? 0.f : float((h[step] + (h[step + 1] - h[step]) * (x - step)) * narrow);
        }
        for (size_t c = 0; c < sound_.size(); c++) {
            const float* s = sound_[c].data() + (from - first_);
            float sum = 0;
            for (size_t k = 0; k < weights_.size(); k++) sum += s[k] * weights_[k];
            planes[c][offset + i] = sum;
        }
        made_++;
        at = next;
        if (from - first_ > 1 << 15) {
            // The next value may look a little further back than this one.
            const auto gone = long(from - first_ - 2 * REACH * FASTEST);
            for (auto& s : sound_) s.erase(s.begin(), s.begin() + gone);
            first_ += gone;
        }
    }
}
