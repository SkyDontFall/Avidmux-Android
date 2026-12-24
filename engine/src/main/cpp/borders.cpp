// SPDX-License-Identifier: GPL-3.0-or-later
#include "borders.h"

#include <algorithm>
#include <cstdlib>
#include <vector>

#include "crew.h"
#include "stage.h"

namespace {

/** How many samples of each row and each column are not black. Colors count too, as a dark blue is hardly brighter than black. */
template <typename T>
void count(const AVFrame* f, int black, int unit, std::vector<int>& rows, std::vector<int>& columns) {
    constexpr int MORE = 20;  // of 255
    for (int p = 0; p < 3; p++) {
        const int step = p ? 2 : 1, zero = p ? 128 * unit : black;
        for (int y = 0; y < f->height / step; y++) {
            const T* row = reinterpret_cast<const T*>(f->data[p] + int64_t(y) * f->linesize[p]);
            for (int x = 0; x < f->width / step; x++) {
                if ((p ? std::abs(row[x] - zero) : row[x] - zero) <= MORE * unit) continue;
                for (int i = 0; i < step; i++) rows[y * step + i] += step, columns[x * step + i] += step;
            }
        }
    }
}

/** The first and the last line that shows something: some noise does not count. */
std::pair<int, int> ends(const std::vector<int>& lines, int across) {
    const int enough = std::max(4, across / 50);
    int first = 0, last = int(lines.size()) - 1;
    while (first <= last && lines[first] < enough) first++;
    while (last > first && lines[last] < enough) last--;
    return {first, last};
}

}  // namespace

Effects::Crop findBorders(const Source& source, int first, int last, const Effects& effects, const Progress& progress) {
    constexpr int FRAMES = 24;
    Effects sides;
    sides.turn = effects.turn, sides.mirrored = effects.mirrored, sides.flipped = effects.flipped;
    Size size = seenSize(source);
    if (sides.turn % 180) std::swap(size.width, size.height);
    const Colors colors = Colors::of(source);
    FrameDecoder decoder(source, 1);
    Stage stage(source, decoder, sides, size, colors);
    const int black = colors.samplesOf(0)[0], unit = colors.deep ? 4 : 1, all = last - first + 1, frames = std::min(FRAMES, all);
    int left = size.width, right = -1, top = size.height, bottom = -1;
    for (int i = 0; i < frames; i++) {
        report(progress, double(i) / frames);
        const FramePtr f = stage.get(first + int((2 * i + 1) * int64_t(all) / (2 * frames)));
        std::vector<int> rows(size.height), columns(size.width);
        if (colors.deep) count<uint16_t>(f.get(), black, unit, rows, columns);
        else count<uint8_t>(f.get(), black, unit, rows, columns);
        const auto [x0, x1] = ends(columns, size.height);
        const auto [y0, y1] = ends(rows, size.width);
        if (x0 >= x1 || y0 >= y1) continue;
        left = std::min(left, x0), right = std::max(right, x1), top = std::min(top, y0), bottom = std::max(bottom, y1);
    }
    if (right < 0) return {};
    // Colors belong to pairs, so a line of a border that is next to the picture goes as well.
    left = (left + 1) / 2 * 2, top = (top + 1) / 2 * 2;
    const int width = (right + 1) / 2 * 2 - left, height = (bottom + 1) / 2 * 2 - top;
    if (width < 16 || height < 16 || (width == size.width && height == size.height)) return {};
    return {left, top, width, height};
}
