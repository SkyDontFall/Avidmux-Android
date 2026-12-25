// SPDX-License-Identifier: GPL-3.0-or-later
#include "tempo.h"

#include <algorithm>
#include <cmath>
#include <cstring>
#include <numbers>

/** Two of these are one piece: long enough for the lowest voices, short enough to hear a clap once. */
constexpr int STEP_MS = 15;
/** To both sides, together one wave of 80 Hz. */
constexpr double REACH_MS = 6.25;

Tempo::Tempo(int channels, int rate, std::function<int64_t(int64_t)> place)
    : place_(std::move(place)), step_(std::max(16, rate * STEP_MS / 1000)), reach_(std::max(4, static_cast<int>(rate * REACH_MS / 1000))),
      sound_(channels), block_(channels, std::vector<float>(step_)), used_(step_), fade_(step_) {
    for (int i = 0; i < step_; i++) fade_[i] = static_cast<float>(0.5 - 0.5 * std::cos(std::numbers::pi * (i + 0.5) / step_));
}

void Tempo::fill(int64_t end, const Reading& in) {
    const int64_t have = first_ + static_cast<int64_t>(mix_.size());
    if (end <= have) return;
    const size_t before = mix_.size(), more = size_t(std::max<int64_t>(end - have, 2048));
    std::vector<float*> planes;
    for (auto& s : sound_) s.resize(before + more), planes.push_back(s.data());
    in(planes.data(), static_cast<int>(before), static_cast<int>(more));
    mix_.resize(before + more);
    for (auto& s : sound_)
        for (size_t i = before; i < s.size(); i++) mix_[i] += s[i];
}

int64_t Tempo::bestStart(int64_t wished) const {
    const float* now = mix_.data() + (next_ - first_);
    const auto fit = [&](int64_t start, int every) {
        const float* other = mix_.data() + (start - first_);
        double same = 0, power = 1e-9;
        for (int i = 0; i < step_; i += every) same += double(now[i]) * other[i], power += double(other[i]) * other[i];
        return same / std::sqrt(power);
    };
    const int64_t low = std::max(first_, wished - reach_), high = wished + reach_;
    constexpr int COARSE = 4;
    // In silence, all are the same and the wished place wins.
    int64_t best = wished;
    double most = fit(wished, COARSE) + 1e-6;
    for (int64_t s = low; s <= high; s += COARSE)
        if (const double f = fit(s, COARSE); f > most) most = f, best = s;
    const int64_t from = std::max(low, best - COARSE + 1), to = std::min(high, best + COARSE - 1);
    most = fit(best, 1) + 1e-6;
    for (int64_t s = from; s <= to; s++)
        if (const double f = fit(s, 1); f > most) most = f, best = s;
    return best;
}

void Tempo::nextBlock(const Reading& in) {
    // The middle of the new piece is at the end of this block.
    const int64_t middle = place_((blocks_ + 1) * step_), wished = std::max<int64_t>(0, middle - step_);
    const int64_t keep = std::min(next_, std::max<int64_t>(0, wished - reach_));
    if (keep - first_ > 1 << 14) {
        const auto gone = static_cast<long>(keep - first_);
        for (auto& s : sound_) s.erase(s.begin(), s.begin() + gone);
        mix_.erase(mix_.begin(), mix_.begin() + gone);
        first_ = keep;
    }
    fill(std::max(next_, wished + reach_) + step_, in);
    const int64_t start = bestStart(wished);
    for (size_t c = 0; c < sound_.size(); c++) {
        const float *old = at(c, next_), *fresh = at(c, start);
        for (int i = 0; i < step_; i++) block_[c][i] = old[i] + (fresh[i] - old[i]) * fade_[i];
    }
    next_ = start + step_;
    blocks_++;
    used_ = 0;
}

void Tempo::read(float** planes, int offset, int count, const Reading& in) {
    while (count > 0) {
        if (used_ == step_) nextBlock(in);
        const int n = std::min(count, step_ - used_);
        for (size_t c = 0; c < block_.size(); c++) memcpy(planes[c] + offset, block_[c].data() + used_, size_t(n) * sizeof(float));
        used_ += n, offset += n, count -= n;
    }
}
