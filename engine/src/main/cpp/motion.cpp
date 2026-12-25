// SPDX-License-Identifier: GPL-3.0-or-later
#include "motion.h"

#include <cmath>

#include "sound.h"

void Motion::check() const {
    const auto bad = [](int percent) { return percent < 25 || percent > 400; };
    if (bad(speed) || (hasRamp() && bad(endSpeed)) || hold < 0) throw Error("The speed is not valid.");
}

// The speed changes evenly with the time that is seen, not with the place in the source, as that looks even.

double Motion::timeOf(double place) const {
    const double a = speed / 100., b = endSpeed / 100., x = place - double(rampStart), length = double(rampEnd - rampStart), time = 2 * length / (a + b);
    if (x <= 0) return x / a;
    if (x >= length) return time + (x - length) / b;
    return 2 * x / (a + std::sqrt(a * a + 2 * (b - a) / time * x));
}

double Motion::placeOf(double time) const {
    const double a = speed / 100., b = endSpeed / 100., length = double(rampEnd - rampStart), whole = 2 * length / (a + b);
    if (time <= 0) return double(rampStart) + time * a;
    if (time >= whole) return double(rampEnd) + (time - whole) * b;
    return double(rampStart) + time * (a + (b - a) / whole * time / 2);
}

int Segment::shownAt(int k) const { return motion.still >= 0 ? motion.still : motion.reversed ? last - k : first + k; }

AVRational Segment::timeBase() const {
    const AVRational base = source->video()->time_base;
    if (motion.speed == 100 || motion.hasRamp()) return base;
    int num, den;
    av_reduce(&num, &den, int64_t(base.num) * 100, int64_t(base.den) * motion.speed, INT32_MAX);
    return {num, den};
}

int64_t Segment::begin(int k, AVRational base) const {
    if (k <= 0) return 0;
    if (motion.hold) return av_rescale_q(motion.hold, NANO, base);
    const int64_t start = source->frame(first).pts, end = source->frameEnd(last);
    // The place where frame k begins, counted in the direction of playing.
    const int64_t place = motion.reversed ? (k >= count() ? start : source->frameEnd(last - k)) : k >= count() ? end : source->frame(first + k).pts;
    const int64_t gone = std::abs(place - (motion.reversed ? end : start));
    if (!motion.hasRamp()) return av_rescale_q(gone, timeBase(), base);
    return av_rescale_q(timeAt(av_rescale_q(place - start, source->video()->time_base, NANO)), NANO, base);
}

int64_t Segment::startPlace() const {
    return av_rescale_q((motion.reversed ? source->frameEnd(last) : source->frame(first).pts) - source->frame(0).pts, source->video()->time_base, NANO);
}

int64_t Segment::timeAt(int64_t place) const {
    const AVRational tb = source->video()->time_base;
    const int64_t end = av_rescale_q(source->frameEnd(last) - source->frame(first).pts, tb, NANO);
    if (!motion.hasRamp()) return av_rescale(motion.reversed ? end - place : place, 100, motion.speed);
    const int64_t zero = av_rescale_q(source->frame(first).pts - source->frame(0).pts, tb, NANO);
    const double from = motion.timeOf(double(startPlace())), to = motion.timeOf(double(zero + place));
    return std::llround(motion.reversed ? from - to : to - from);
}
