// SPDX-License-Identifier: GPL-3.0-or-later
// Desktop check of the search for scene changes: scene_test <clip>... Each clip is cut together with others, so the places are known.
#include <fcntl.h>
#include <unistd.h>

#include <algorithm>
#include <cstdio>
#include <cstring>

#include "reencode.h"
#include "scenes.h"
#include "stage.h"
#ifndef O_BINARY
#define O_BINARY 0
#endif

static std::shared_ptr<Source> load(const std::string& path) {
    const int fd = open(path.c_str(), O_RDONLY | O_BINARY);
    if (fd < 0) throw Error("There is no " + path);
    auto s = std::make_shared<Source>(fd, nullptr);
    close(fd);
    return s;
}

static std::string placesIn(const std::vector<float>& scores, float limit) {
    std::string out;
    for (size_t i = 0; i < scores.size(); i++) if (scores[i] >= limit) out += (out.empty() ? "" : " ") + std::to_string(i);
    return out;
}

static void test(const std::string& path) {
    const std::string name = path.substr(path.rfind('/') + 1), folder = path.substr(0, path.rfind('/') + 1);
    const std::string tmp = std::string(getenv("TEMP") ? getenv("TEMP") : "/tmp") + "/scene_" + name + ".mp4";
    const auto s = load(path), other = load(folder + "insert.mp4");
    const int n = s->frameCount();
    if (n < 40 || name == "insert.mp4") return void(printf("n/a  %-22s too short, or the other scene itself\n", name.c_str()));
    // Without a cut there is no scene change, whatever moves.
    const auto own = sceneScores(*s, 0, n - 1, nullptr);
    if (int(own.size()) != n) throw Error("not one number for each frame");
    if (const auto found = placesIn(own, 10); !found.empty()) throw Error("scene changes in one scene: " + found);
    VideoEncoding how;
    how.encoder = Encoder::X264, how.effort = 0, how.size = {640, 360};
    const int out = open(tmp.c_str(), O_RDWR | O_CREAT | O_TRUNC | O_BINARY, 0644);
    reencodeSegments(*s, {{s, 0, 19}, {other, 0, 14}, {s, 20, 39}}, {}, 0, Container::Mp4, out, nullptr, {}, {}, how);
    const Source r(out, nullptr);
    close(out);
    const auto scores = sceneScores(r, 0, r.frameCount() - 1, nullptr);
    if (const auto found = placesIn(scores, 10); found != "20 35") throw Error("found at " + found + " instead of 20 35, with " + std::to_string(scores[20]) + " and " + std::to_string(scores[35]));
    // A part has the same numbers, also where it starts at a cut.
    const auto part = sceneScores(r, 20, 40, nullptr);
    if (placesIn(part, 10) != "0 15") throw Error("a part has other scene changes: " + placesIn(part, 10));
    try {
        sceneScores(r, 0, 50, [](double v) { return v < 0.2; });
        throw Error("not cancelled");
    } catch (const Cancelled&) {
    }
    remove(tmp.c_str());
    printf("ok   %-22s one scene %.1f at most, cuts %.1f and %.1f\n", name.c_str(), *std::max_element(own.begin() + 1, own.end()), scores[20], scores[35]);
}

int main(int argc, char** argv) {
    av_log_set_level(AV_LOG_FATAL);
    bool ok = true;
    for (int i = 1; i < argc; i++) try {
            test(argv[i]);
            fflush(stdout);
        } catch (const std::exception& e) {
            printf("FAIL %s %s\n", strrchr(argv[i], '/') + 1, e.what());
            ok = false;
        }
    return ok ? 0 : 1;
}
