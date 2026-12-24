// SPDX-License-Identifier: GPL-3.0-or-later
#include "effects.h"

#include <algorithm>
#include <locale>
#include <sstream>

#include "common.h"

Effects::Zoom::Part Effects::Zoom::at(int64_t time) const {
    const double share = to > from ? std::clamp(double(time - from) / double(to - from), 0., 1.) : 1;
    const auto between = [&](double a, double b) { return a + (b - a) * share; };
    return {between(start.left, end.left), between(start.top, end.top), between(start.size, end.size)};
}

Effects Effects::parse(const std::string& text) {
    Effects e;
    std::istringstream lines(text);
    for (std::string line; std::getline(lines, line);) {
        std::istringstream in(line);
        in.imbue(std::locale::classic());
        std::string name;
        in >> name;
        const auto fade = [&](Fade& f) { in >> f.from >> f.to >> f.color; };
        int fill = 0;
        if (name.empty()) continue;
        else if (name == "turn") in >> e.turn;
        else if (name == "mirror") e.mirrored = true;
        else if (name == "flip") e.flipped = true;
        else if (name == "crop") in >> e.crop.left >> e.crop.top >> e.crop.width >> e.crop.height;
        else if (name == "deinterlace") e.deinterlaced = true;
        else if (name == "tilt") in >> e.tilt;
        else if (name == "border") in >> e.border;
        else if (name == "blur") e.blurred = true;
        else if (name == "zoom") {
            in >> e.zoom.from >> e.zoom.to;
            for (auto* p : {&e.zoom.start, &e.zoom.end}) in >> p->left >> p->top >> p->size;
        }
        else if (name == "fill") in >> fill, e.fill = static_cast<Fill>(fill);
        else if (name == "fadein") fade(e.fadeIn);
        else if (name == "fadeout") fade(e.fadeOut);
        else throw Error("This effect is not known: " + name);
        if (in.fail()) throw Error("This effect cannot be read: " + line);
    }
    return e;
}
