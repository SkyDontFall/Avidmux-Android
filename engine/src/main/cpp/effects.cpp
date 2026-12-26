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

Effects::Area Effects::Area::at(int64_t time) const {
    if (path.empty()) return *this;
    auto step = std::upper_bound(path.begin(), path.end(), time, [](int64_t t, const Step& s) { return t < s.time; });
    if (step != path.begin()) --step;
    Area moved = *this;
    moved.left = std::clamp(step->x - width / 2, 0., 1 - width), moved.top = std::clamp(step->y - height / 2, 0., 1 - height);
    moved.path.clear();
    return moved;
}

/** The rest of the line without the space in front, such as the path of a file, which may have spaces. */
static std::string rest(std::istringstream& in) {
    std::string s;
    std::getline(in >> std::ws, s);
    in.clear();
    return s;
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
        else if (name == "denoise") in >> e.denoise;
        else if (name == "sharpen") in >> e.sharpen;
        else if (name == "look") in >> e.look.brightness >> e.look.contrast >> e.look.saturation >> e.look.warmth;
        else if (name == "lut") e.look.lut = rest(in);
        else if (name == "hide") {
            Area a;
            int how = 0;
            in >> how >> a.span.from >> a.span.to >> a.left >> a.top >> a.width >> a.height;
            if (how < 0 || how > 2 || !(a.width > 0 && a.height > 0)) throw Error("This area cannot be hidden: " + line);
            a.how = static_cast<Area::How>(how);
            e.hidden.push_back(a);
        } else if (name == "picture") {
            Picture p;
            in >> p.opacity >> p.span.from >> p.span.to >> p.left >> p.top >> p.width;
            p.file = rest(in);
            if (p.file.empty() || !(p.width > 0) || p.opacity < 0 || p.opacity > 100) throw Error("This picture cannot be put on top: " + line);
            e.pictures.push_back(std::move(p));
        } else if (name == "draw") {
            Drawing d;
            int kind = -1;
            in >> kind >> d.color >> d.thickness >> d.span.from >> d.span.to;
            std::vector<double> numbers;
            for (double v; !in.fail() && in >> v;) numbers.push_back(v);
            // Only the end of the line may stop the numbers, and they come in pairs.
            if (in.eof() && !in.bad() && numbers.size() % 2 == 0) in.clear();
            for (size_t i = 0; i + 1 < numbers.size(); i += 2) d.points.emplace_back(numbers[i], numbers[i + 1]);
            if (in.fail()) throw Error("This drawing cannot be read: " + line);
            if (kind < 0 || kind > 4 || d.points.size() < 2 || d.thickness < 1) throw Error("This drawing cannot be read: " + line);
            d.kind = static_cast<Drawing::Kind>(kind);
            e.drawings.push_back(std::move(d));
        }
        else if (name == "path") {
            // path AREA TIME X Y TIME X Y ...: for the hidden area of that number, which comes before.
            size_t index = 0;
            in >> index;
            std::vector<Area::Step> steps;
            for (Area::Step st; in >> st.time >> st.x >> st.y;) steps.push_back(st);
            if (in.eof() && !in.bad()) in.clear();
            const bool ordered = std::is_sorted(steps.begin(), steps.end(), [](const Area::Step& a, const Area::Step& b) { return a.time < b.time; });
            if (in.fail() || index >= e.hidden.size() || steps.empty() || !ordered) throw Error("This path cannot be read: " + line.substr(0, 60));
            e.hidden[index].path = std::move(steps);
        } else if (name == "text") {
            Text t;
            int edge = -1;
            in >> t.align >> t.x >> t.y >> t.size >> t.color >> edge >> t.span.from >> t.span.to;
            if (in.fail()) throw Error("This text cannot be read: " + line);
            // Backslashes and line breaks come as \\ and \n, so that the text fits in one line.
            const std::string written = rest(in);
            for (size_t i = 0; i < written.size(); i++)
                if (written[i] != '\\' || i + 1 == written.size()) t.text += written[i];
                else t.text += written[++i] == 'n' ? '\n' : written[i];
            if (t.text.empty() || t.align < 1 || t.align > 9 || t.size < 1 || t.size > 1000 || edge < 0 || edge > 2)
                throw Error("This text cannot be read: " + line);
            t.edge = static_cast<Text::Edge>(edge);
            e.texts.push_back(std::move(t));
        } else if (name == "subtitles") in >> e.subtitles.size >> e.subtitles.track;
        else if (name == "subtitlefile") {
            if (!(in >> e.subtitles.size) || (e.subtitles.file = rest(in)).empty()) throw Error("These subtitles cannot be read: " + line);
        }
        else if (name == "steady") {
            if ((e.steady = rest(in)).empty()) throw Error("The stabilizer's file is missing: " + line);
        }
        else throw Error("This effect is not known: " + name);
        if (in.fail()) throw Error("This effect cannot be read: " + line);
    }
    return e;
}
