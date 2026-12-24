// SPDX-License-Identifier: GPL-3.0-or-later
// Desktop check of image sequences: images_test <folder>...
#include <filesystem>

#include "helpers.h"
#include "reencode.h"
#include "render.h"

namespace fs = std::filesystem;

/** The files of a folder in the order of their names. One can be left out or damaged. */
struct Series {
    std::vector<std::string> names, paths;
    std::vector<int64_t> sizes;
    std::vector<int> now, most;
    int missing = -1;

    explicit Series(const std::string& folder) {
        for (auto& e : fs::directory_iterator(folder)) paths.push_back(e.path().generic_string());
        std::sort(paths.begin(), paths.end());
        for (auto& p : paths) names.push_back(p.substr(p.rfind('/') + 1)), sizes.push_back(static_cast<int64_t>(fs::file_size(p)));
    }
    SourcePtr open(AVRational rate = {25, 1}) {
        return std::make_shared<Source>(std::make_shared<Images>(names, sizes, rate, [this](int i) {
            return i == missing ? -1 : ::open(paths[i].c_str(), O_RDONLY | O_BINARY);
        }));
    }
};

struct Color {
    int r, g, b;
};

/** The average color around a place, given in parts of the picture. */
static Color colorAt(const AVFrame* f, double x, double y) {
    std::vector<uint8_t> rgba(size_t(f->width) * f->height * 4);
    renderRgba(f, 0, rgba.data(), f->width * 4, f->width, f->height);
    int64_t sum[3] = {};
    int n = 0;
    for (int dy = -2; dy <= 2; dy++)
        for (int dx = -2; dx <= 2; dx++, n++) {
            const int px = std::clamp(int(x * f->width) + dx, 0, f->width - 1), py = std::clamp(int(y * f->height) + dy, 0, f->height - 1);
            for (int c = 0; c < 3; c++) sum[c] += rgba[(size_t(py) * f->width + px) * 4 + c];
        }
    return {int(sum[0] / n), int(sum[1] / n), int(sum[2] / n)};
}

static std::string differs(const std::string& what, Color is, Color wanted, int by) {
    if (std::abs(is.r - wanted.r) <= by && std::abs(is.g - wanted.g) <= by && std::abs(is.b - wanted.b) <= by) return "";
    auto text = [](Color c) { return std::to_string(c.r) + "," + std::to_string(c.g) + "," + std::to_string(c.b); };
    return what + " is " + text(is) + ", not " + text(wanted);
}

/** Exports it whole and opens the result. */
static SourcePtr exported(const SourcePtr& s, const std::string& name) {
    const std::string tmp = std::string(getenv("TEMP") ? getenv("TEMP") : "/tmp") + "/images_" + name + ".mp4";
    const int fd = open(tmp.c_str(), O_RDWR | O_CREAT | O_TRUNC | O_BINARY, 0644);
    reencodeSegments(*s, {{s, 0, s->frameCount() - 1}}, {}, 0, Container::Mp4, fd, nullptr);
    auto r = std::make_shared<Source>(fd, nullptr);
    close(fd);
    remove(tmp.c_str());
    return r;
}

/** Numbered pictures like the frames of the clips. */
static std::string barcodes(Series& series, const std::string& name) {
    const auto s = series.open();
    const int n = s->frameCount();
    if (n != static_cast<int>(series.names.size())) return std::to_string(n) + " frames";
    const auto all = codes(*s);
    for (int i = 0; i < n; i++) {
        if (all[i] != i) return "frame " + std::to_string(i) + " shows " + std::to_string(all[i]);
        if (std::abs(s->frame(i).pts * av_q2d(s->video()->time_base) - i / 25.) > 1e-9) return "frame " + std::to_string(i) + " has a wrong time";
    }
    FrameDecoder jumping(*s, 1);
    for (int i = 0; i < 30; i++)
        if (const int at = (i * 7919 + 3) % n; readBarcode(jumping.get(at)) != at) return "a jump to " + std::to_string(at) + " shows another picture";

    // The export has the same frames in colors that look the same, and says which ones they are.
    const auto r = exported(s, name);
    if (codes(*r) != all) return "the export has other frames";
    const AVCodecParameters* par = r->video()->codecpar;
    if (par->color_space != AVCOL_SPC_BT709 || par->color_primaries != AVCOL_PRI_BT709 || par->color_trc != AVCOL_TRC_BT709 || par->color_range == AVCOL_RANGE_JPEG)
        return "the export has other color tags";
    FrameDecoder before(*s), after(*r);
    for (double x : {0.1, 0.3, 0.5, 0.7, 0.9})
        if (const auto why = differs("the color at " + std::to_string(x), colorAt(after.get(5), x, 0.1), colorAt(before.get(5), x, 0.1), 12); !why.empty()) return why;

    // A missing picture is named, and the others still work, also the ones after it.
    series.missing = 7;
    const auto gap = series.open();
    FrameDecoder d(*gap);
    const auto why = problemIn([&] { d.get(7); });
    if (why.find("Frame 7 ") == std::string::npos || why.find(series.names[7]) == std::string::npos) return "a missing picture gives: " + why;
    for (int i : {8, 6, 9})
        if (readBarcode(d.get(i)) != i) return "after a missing picture, frame " + std::to_string(i) + " is another one";
    if (problemIn([&] { exported(gap, name); }).find(series.names[7]) == std::string::npos) return "an export without a picture does not name it";
    series.missing = -1;

    // One that has changed since is not used.
    series.sizes[4]++;
    const auto changed = series.open();
    series.sizes[4]--;
    FrameDecoder e(*changed);
    if (problemIn([&] { e.get(4); }).find(series.names[4]) == std::string::npos) return "a changed picture is used";
    if (readBarcode(e.get(5)) != 5) return "after a changed picture comes another one";

    if (problemOf(*s, {{s, 0, n - 1}}, Container::Mp4, false).empty()) return "it can be copied";
    // 29.97 pictures a second are exact.
    const auto odd = series.open({30000, 1001});
    if (av_cmp_q(av_mul_q({static_cast<int>(odd->frame(3).pts), 1}, odd->video()->time_base), {3003, 30000})) return "29.97 frames a second are not exact";
    return "";
}

/**
 * Pictures that are not alike: 0 is 160 x 120 and has a red, a green, a blue and a white quarter. 1 is the same at 320 x 240, 2 is as wide
 * as high and all yellow, 3 is transparent on its left half, 4 to 11 are 0 as each direction of Exif stores it.
 */
static std::string mixed(Series& series, const std::string& name) {
    const auto s = series.open();
    if (s->video()->codecpar->width != 160 || s->video()->codecpar->height != 120) return "the first picture does not set the size";
    const Color red{255, 0, 0}, green{0, 255, 0}, blue{0, 0, 255}, white{255, 255, 255}, yellow{255, 255, 0}, black{0, 0, 0};
    auto look = [&](const Source& v, int by) -> std::string {
        FrameDecoder d(v);
        for (int i = 0; i < v.frameCount(); i++) {
            const AVFrame* f = d.get(i);
            const std::string which = "picture " + std::to_string(i) + " ";
            if (f->width != 160 || f->height != 120) return which + "has another size";
            std::string why;
            auto at = [&](double x, double y, Color c) { if (why.empty()) why = differs(which + "at " + std::to_string(x) + "," + std::to_string(y), colorAt(f, x, y), c, by); };
            if (i == 2) at(0.05, 0.5, black), at(0.95, 0.5, black), at(0.5, 0.05, yellow), at(0.5, 0.95, yellow), at(0.2, 0.5, yellow);
            else if (i == 3) at(0.25, 0.5, black), at(0.75, 0.25, green), at(0.75, 0.75, white);
            else at(0.25, 0.25, red), at(0.75, 0.25, green), at(0.25, 0.75, blue), at(0.75, 0.75, white);
            if (!why.empty()) return why;
        }
        return "";
    };
    if (auto why = look(*s, 6); !why.empty()) return why;
    if (auto why = look(*exported(s, name), 16); !why.empty()) return "in the export, " + why;
    return "";
}

int main(int argc, char** argv) {
    av_log_set_level(getenv("VERBOSE") ? AV_LOG_WARNING : AV_LOG_QUIET);
    bool ok = true;
    for (int i = 1; i < argc; i++) {
        const std::string path = argv[i], name = path.substr(path.rfind('/') + 1);
        std::string why;
        Series series(path);
        if (const auto thrown = problemIn([&] { why = name.starts_with("mixed") ? mixed(series, name) : barcodes(series, name); }); !thrown.empty()) why = thrown;
        printf("%s %-12s %zu pictures %s\n", why.empty() ? "ok  " : "FAIL", name.c_str(), series.names.size(), why.c_str());
        fflush(stdout);
        ok &= why.empty();
    }
    return ok ? 0 : 1;
}
