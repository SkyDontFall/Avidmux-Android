// SPDX-License-Identifier: GPL-3.0-or-later
// Desktop check of the search for black frames: black_test <clip>... Frames 40-49 and 100 of the clips are black.
#include <fcntl.h>
#include <unistd.h>

#include <chrono>
#include <cstdio>
#include <cstring>

#include "black.h"
#ifndef O_BINARY
#define O_BINARY 0
#endif

static bool test(const char* path) {
    int fd = open(path, O_RDONLY | O_BINARY);
    Source s(fd, nullptr);
    close(fd);
    const int last = s.frameCount() - 1;
    std::string problem;
    struct Case { int first, last; bool backward; int expected; };
    for (Case c : {Case{0, last, false, 40}, {41, last, false, 41}, {50, last, false, 100}, {101, last, false, -1},
                   {0, last, true, 100}, {0, 99, true, 49}, {0, 44, true, 44}, {0, 39, true, -1}, {45, 47, true, 47}}) {
        const int got = findBlack(s, c.first, c.last, c.backward, nullptr);
        if (got != c.expected)
            problem += " " + std::to_string(c.first) + "-" + std::to_string(c.last) + (c.backward ? " back" : "") + ": " +
                       std::to_string(got) + " instead of " + std::to_string(c.expected) + ";";
    }
    double highest = 0, before = -1;
    for (bool backward : {false, true}) {
        before = -1;
        findBlack(s, 101, last, backward, [&](double v) {
            if (v < before || v > 1) problem += " progress jumps;";
            highest = before = v;
            return true;
        });
        if (highest < 0.9) problem += " progress ends early;";
    }
    try {
        findBlack(s, 0, last, false, [](double v) { return v < 0.1; });
        problem += " not cancelled;";
    } catch (const Cancelled&) {
    }
    printf("%s %s%s\n", problem.empty() ? "ok  " : "FAIL", strrchr(path, '/') + 1, problem.c_str());
    return problem.empty();
}

int main(int argc, char** argv) {
    av_log_set_level(AV_LOG_ERROR);
    bool ok = true;
    for (int i = 1; i < argc; i++) ok &= test(argv[i]);
    return ok ? 0 : 1;
}
