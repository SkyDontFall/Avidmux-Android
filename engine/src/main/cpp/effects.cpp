// SPDX-License-Identifier: GPL-3.0-or-later
#include "effects.h"

#include <locale>
#include <sstream>

#include "common.h"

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
        else if (name == "fill") in >> fill, e.fill = static_cast<Fill>(fill);
        else if (name == "fadein") fade(e.fadeIn);
        else if (name == "fadeout") fade(e.fadeOut);
        else throw Error("This effect is not known: " + name);
        if (in.fail()) throw Error("This effect cannot be read: " + line);
    }
    return e;
}
