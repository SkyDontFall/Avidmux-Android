// SPDX-License-Identifier: GPL-3.0-or-later
// Desktop check of what files say about themselves: extras_test <clip>... For each clip, copies and encodes a part into
// each type of file, with tags and chapters, and reads them back. Nothing may be in there that was not asked for.
#include "describe.h"
#include "helpers.h"
#include "reencode.h"

static std::string g_tmp;

/** Tags that each type of file can hold, as Container.stores in the app has them. */
static std::vector<std::string> keysOf(Container c) {
    switch (c) {
        case Container::Mp4: return {"title", "artist", "album_artist", "composer", "album", "date", "comment", "genre", "copyright", "grouping", "lyrics",
                                     "description", "synopsis", "show", "episode_id", "network", "keywords", "location", "creation_time"};
        case Container::Mov: return {"title", "artist", "album", "date", "comment", "genre", "copyright", "make", "model", "location", "creation_time"};
        case Container::Mkv: return {"title", "artist", "date", "comment", "description", "make", "model", "location", "creation_time", "own words"};
        case Container::Flv: return {"title", "artist", "date", "comment", "description", "make", "model", "location", "own words"};
        case Container::Ts: return {"title"};
        default: return {};
    }
}

static std::string valueOf(const std::string& key) {
    if (key == "location") return "+12.9716+077.5946/";
    if (key == "creation_time") return "2021-02-03T04:05:06.000000Z";
    // With letters of two, three and four bytes.
    return "My " + key + " \xC3\xBC \xE2\x82\xAC \xF0\x9F\x8E\xAC";
}

static std::string bytesOf(const std::string& path) {
    FILE* f = fopen(path.c_str(), "rb");
    std::string all;
    std::vector<char> b(1 << 16);
    for (size_t n; (n = fread(b.data(), 1, b.size(), f)) > 0;) all.append(b.data(), n);
    fclose(f);
    return all;
}

/** The value of a tag of the file, whatever this type of file calls it. */
static std::string readTag(const AVFormatContext* f, const std::string& key) {
    std::string name = key;
    if (!strcmp(f->iformat->name, "mpegts")) {
        const auto* e = f->nb_programs ? av_dict_get(f->programs[0]->metadata, "service_name", nullptr, 0) : nullptr;
        return e ? e->value : "";
    }
    if (strstr(f->iformat->name, "matroska")) std::replace(name.begin(), name.end(), ' ', '_');
    if (const auto* e = av_dict_get(f->metadata, name.c_str(), nullptr, 0)) return e->value;
    if (name == "date")
        if (const auto* e = av_dict_get(f->metadata, "DATE_RELEASED", nullptr, 0)) return e->value;
    return "";
}

static void checkOne(const SourcePtr& s, Container c, bool copy) {
    const std::string where = std::string(copy ? "copied" : "encoded") + " " + label(c) + ": ";
    const int last = copy ? s->copyEnds().back() : std::min(40, s->frameCount() - 1), first = copy ? s->copyStarts().front() : 5;
    const std::vector<Segment> part{{s, first, last}};
    auto tracks = tracksOf(*s, copy);
    for (auto& t : tracks)
        if (copy && !copyProblem(t, Layout::of(part, NANO, 0), c, false).empty()) return;
    if (isRaw(c)) tracks.clear();
    if (c == Container::Flv && tracks.size() > 1) return;
    const auto write = [&](const Extras& extras) {
        int out = open(g_tmp.c_str(), O_RDWR | O_CREAT | O_TRUNC | O_BINARY, 0644);
        const auto problem = problemIn([&] {
            if (copy) copySegments(part, tracks, 0, c, out, nullptr, {}, extras);
            else reencodeSegments(*s, part, tracks, 0, c, out, nullptr, {}, extras);
        });
        close(out);
        if (!problem.empty()) throw Error(where + problem);
    };

    Extras all;
    all.trackNames = true;
    for (auto& key : keysOf(c)) all.tags.emplace_back(key, valueOf(key));
    const bool chapters = c == Container::Mp4 || c == Container::Mov || c == Container::Mkv;
    const std::vector<int> at{first + 3, first + 4, first + 20};
    if (chapters)
        for (int n : at) {
            const auto time = av_rescale_q(s->frame(n).pts - s->frame(first).pts, s->video()->time_base, NANO);
            all.chapters.push_back({time, "Chapter " + std::to_string(n) + " \xF0\x9F\x8E\xAC"});
        }
    write(all);
    if (isRaw(c)) return;
    auto r = load(g_tmp);
    const AVFormatContext* f = r->format().ctx.get();
    if (r->frameCount() != last - first + 1 || r->soundTracks() != int(tracks.size())) throw Error(where + "frames or tracks are missing");
    for (auto& key : keysOf(c)) {
        std::string value = readTag(f, key), wanted = valueOf(key);
        if (key == "location" && value.starts_with("+12.9716+077.594600")) value = wanted;  // the same place
        if (value != wanted) throw Error(where + key + " is \"" + value + "\"");
    }
    if (!keysOf(c).empty() && describe(*r).find("\\u20ac \\ud83c\\udfac") == std::string::npos) throw Error(where + "the description has not these letters");
    std::vector<int> frames;
    for (unsigned i = 0; i < f->nb_chapters; i++) {
        const int64_t time = av_rescale_q(f->chapters[i]->start, f->chapters[i]->time_base, r->video()->time_base);
        int n = 0;
        while (n + 1 < r->frameCount() && r->frame(n + 1).pts <= time + 1) n++;
        if (*av_dict_get(f->chapters[i]->metadata, "title", nullptr, 0)->value) frames.push_back(n + first);
    }
    if (chapters && frames != at) {
        std::string found;
        for (int n : frames) found += " " + std::to_string(n);
        throw Error(where + "chapters at frames" + found);
    }
    if (chapters && describe(*r).find("\"others\":[]") == std::string::npos) throw Error(where + "the chapters count as another track");

    // Without extras, nothing of the source is left but the languages.
    write({});
    r = load(g_tmp);
    const std::string bytes = bytesOf(g_tmp);
    for (const char* secret : {"12.97", "Secret", "2021-02", "SECRET"})
        if (bytes.find(secret) != std::string::npos) throw Error(where + "\"" + secret + "\" is in the file");
    const AVFormatContext* g = r->format().ctx.get();
    for (const char* key : {"creation_time", "location", "title", "comment"})
        if (!readTag(g, key).empty() && c != Container::Ts) throw Error(where + key + " is there although nobody asked");
    for (unsigned i = 0; i < g->nb_streams; i++)
        if (av_dict_get(g->streams[i]->metadata, "creation_time", nullptr, 0)) throw Error(where + "a track has a date");
}

static std::string g_texts;

/** What testclips/make.py lets the subtitles say at this time of the video, in seconds. */
static std::vector<std::string> saidAt(double time) {
    std::vector<std::string> all;
    for (int k = 0; k < 6; k++)
        if (time >= k + 0.2 && time < k + 0.8) all.push_back("Cue " + std::to_string(k) + " second line");
    if (time >= 2.5 && time < 3.6) all.push_back("Long \xC3\xBC \xF0\x9F\x8E\xAC second line");
    return all;
}

/** Whether the text track shows at each time what the video had there: its own track, or what the script says. */
static void checkTexts(const std::string& where, const Source& r, const TextTrack& texts, const std::vector<Segment>& parts, const TextTrack* own) {
    const Layout layout = Layout::of(parts, NANO);
    std::vector<std::pair<const Cue*, std::string>> found;
    for (auto& cue : texts.cues()) found.emplace_back(&cue, texts.plain(cue));
    const int64_t zero = playerStart(r) * 1000;
    int seen = 0;
    for (auto& part : layout.parts) {
        const Source& s = *part.segment.source;
        const int64_t from = av_rescale_q(s.frame(part.segment.first).pts, s.video()->time_base, NANO) - playerStart(s) * 1000;
        // Between the frames, and never at the very moment when a text comes or goes.
        for (int64_t t = 10000000; t < part.length; t += 20000000) {
            auto wanted = saidAt((from + t) / 1e9);
            if (own) {
                wanted.clear();
                for (auto& cue : own->cues())
                    if (const int64_t at = from + t + playerStart(s) * 1000; cue.start <= at && cue.end > at) wanted.push_back(own->plain(cue));
            }
            std::string shown;
            for (auto& [cue, text] : found)
                if (cue->start <= zero + part.out + t && cue->end > zero + part.out + t) shown += text + "|";
            size_t length = 0;
            for (auto& text : wanted) length += text.size() + 1, seen++;
            for (auto& text : wanted)
                if (shown.find(text) == std::string::npos || shown.size() != length)
                    throw Error(where + "at " + std::to_string((part.out + t) / 1000000) + " ms there is \"" + shown + "\" instead of \"" + text + "\"");
            if (wanted.empty() && !shown.empty()) throw Error(where + "at " + std::to_string((part.out + t) / 1000000) + " ms there is \"" + shown + "\"");
        }
    }
    if (seen < 40) throw Error(where + "hardly any text to see");
}

static std::string readFile(const std::string& name) { return bytesOf(g_texts + name); }

/** Cuts a video with its own subtitles, and with those from files. */
static void checkSubtitles(const SourcePtr& s, bool copy) {
    std::vector<Segment> parts{{s, 10, 69}, {s, 80, 130}, {s, 5, 40}};
    if (copy) parts = {{s, 30, 89}, {s, 90, 149}, {s, 0, 29}};
    int frames = 0;
    for (auto& part : parts) frames += part.last - part.first + 1;
    struct Kind {
        const char* file;
        bool mkvKeeps;
    };
    std::vector<std::pair<std::string, Subtitles>> tracks;
    for (int i = 0; i < int(s->texts().size()); i++) {
        Subtitles t;
        t.number = i;
        tracks.emplace_back("own", t);
    }
    for (const char* file : {"cues.srt", "styled.ass"}) {
        Subtitles t;
        t.added = {{TextTrack::read(readFile(file)), s}};
        tracks.emplace_back(file, t);
    }
    for (auto& [name, t] : tracks) t.language = "ger", t.name = "My " + name;
    for (Container c : {Container::Mp4, Container::Mov, Container::Mkv, Container::Ts}) {
        if (copy && !pictureProblem(*s, c).empty()) continue;
        const std::string where = std::string(copy ? "subtitles copied into " : "subtitles in ") + label(c) + ": ";
        // In MOV, all of them are off at first.
        tracks[0].second.isDefault = c != Container::Mov;
        Extras extras;
        for (auto& [name, t] : tracks) extras.subtitles.push_back(t);
        int out = open(g_tmp.c_str(), O_RDWR | O_CREAT | O_TRUNC | O_BINARY, 0644);
        const auto problem = problemIn([&] {
            if (copy) copySegments(parts, tracksOf(*s, false), 0, c, out, nullptr, {}, extras);
            else reencodeSegments(*s, parts, tracksOf(*s, false), 0, c, out, nullptr, {}, extras);
        });
        close(out);
        if (!problem.empty()) throw Error(where + problem);
        const auto r = load(g_tmp);
        if (r->frameCount() != frames) throw Error(where + std::to_string(r->frameCount()) + " frames");
        if (r->texts().size() != (c == Container::Ts ? 0 : tracks.size())) throw Error(where + std::to_string(r->texts().size()) + " tracks");
        int n = -1;
        for (unsigned i = 0; i < r->format().ctx->nb_streams; i++) {
            const AVStream* st = r->format().ctx->streams[i];
            if (!TextTrack::isText(st)) continue;
            const auto& [name, wanted] = tracks[size_t(++n)];
            const std::string which = where + name + " ";
            checkTexts(which, *r, *r->texts()[size_t(n)], parts, !wanted.added.empty() ? nullptr : s->texts()[size_t(wanted.number)].get());
            const bool ass = !wanted.added.empty() ? name == "styled.ass" : s->texts()[size_t(wanted.number)]->params()->codec_id == AV_CODEC_ID_ASS;
            const AVCodecID codec = c != Container::Mkv ? AV_CODEC_ID_MOV_TEXT : ass ? AV_CODEC_ID_ASS : AV_CODEC_ID_SUBRIP;
            if (st->codecpar->codec_id != codec) throw Error(which + "became " + avcodec_get_name(st->codecpar->codec_id));
            if (c == Container::Mkv && ass)
                for (auto& cue : r->texts()[size_t(n)]->cues())
                    if (cue.data.find(",Sign,,0,0,0,,{\\pos(320,60)}") == std::string::npos) throw Error(which + "lost its style: " + cue.data);
            const auto *language = av_dict_get(st->metadata, "language", nullptr, 0), *title = av_dict_get(st->metadata, c == Container::Mkv ? "title" : "name", nullptr, 0);
            if (!language || strcmp(language->value, "ger") || !title || title->value != wanted.name) throw Error(which + "has another language or name");
            if (bool(st->disposition & AV_DISPOSITION_DEFAULT) != wanted.isDefault) throw Error(which + "is shown at first, or not");
        }
        for (int i = 0; i < r->frameCount(); i++)
            if (std::abs((r->frame(i).pts - r->frame(0).pts) * av_q2d(r->video()->time_base) - i / 25.) > 0.002) throw Error(where + "frames have other times now");
    }
}

/** What cannot be read, and what other text codings come to. */
static void checkFiles() {
    for (const char* bad : {"", "Hello", "1\n2\n3\n", "\x89PNG\r\n\x1a\n"})
        if (problemIn([&] { TextTrack::read(bad); }).empty()) throw Error(std::string("\"") + bad + "\" was taken for subtitles");
    const auto placed = [](const std::string& text) { return TextTrack::read("1\n00:00:00,000 --> 00:00:01,000\nHello\n\n2\n00:00:02,000 --> 00:00:03,000\n" + text + "\n")->tellsPlace(); };
    for (const char* text : {"F/2.8, SS 206, GPS (12.97, 77.59, 14)", "[latitude: 12.971600] [longitude: 77.594600]", "12.97160 N 77.59460 E", "Lat: 12\u00b058' N", "$GPRMC,041530.00,A,1258.29600,N"})
        if (!placed(text)) throw Error(std::string("the place was not seen in: ") + text);
    for (const char* text : {"Turn the GPS off!", "Room 1.25 is at a high altitude", "SS 206.14, ISO 100, EV 0, DZOOM 1.000", "Pi is 3.14159."})
        if (placed(text)) throw Error(std::string("a place was seen in: ") + text);
    const std::string styled = readFile("styled.ass"), info = describeSubtitles(*TextTrack::read(styled));
    if (!info.starts_with("{\"codec\":\"ass\",\"cues\":7,\"begin\":\"Cue 0 second line\",\"place\":false,\"styles\":\"")) throw Error("describeSubtitles: " + info);
    // The same styles with other text can be joined, and others cannot.
    std::string words = styled, looks = styled;
    words.replace(words.rfind("Cue 5"), 5, "Cue 9");
    looks.replace(looks.find("Arial,40"), 8, "Arial,41");
    if (describeSubtitles(*TextTrack::read(words)) != info || describeSubtitles(*TextTrack::read(looks)) == info) throw Error("styles are not told apart");
}

int main(int argc, char** argv) {
    av_log_set_level(AV_LOG_FATAL);
    g_tmp = std::string(argv[0]) + "." + std::to_string(getpid()) + ".tmp";
    int failures = 0;
    g_texts = std::string(argv[1]).substr(0, std::string(argv[1]).find_last_of('/')) + "/texts/";
    if (const auto problem = problemIn(checkFiles); !problem.empty()) printf("FAIL %s  %s\n", argv[1], problem.c_str()), failures++;
    for (int i = 1; i < argc; i++) try {
            auto s = load(argv[i]);
            int done = 0;
            for (int c = 0; c <= int(Container::RawHevc); c++) {
                const auto type = static_cast<Container>(c);
                if (!s->copyStarts().empty() && pictureProblem(*s, type).empty()) checkOne(s, type, true), done++;
                if (encodeProblem(type).empty() && s->frameCount() > 30) checkOne(s, type, false), done++;
            }
            const bool steady = s->frameCount() == 150 && s->frameEnd(149) - s->frame(148).pts > 0 && std::abs((s->frame(130).pts - s->frame(0).pts) * av_q2d(s->video()->time_base) - 5.2) < 0.002;
            if (steady && encodeProblem(Container::Mp4).empty()) {
                checkSubtitles(s, false), done += 4;
                const auto has = [](const std::vector<int>& all, std::initializer_list<int> some) {
                    return std::all_of(some.begin(), some.end(), [&](int n) { return std::find(all.begin(), all.end(), n) != all.end(); });
                };
                if (has(s->copyStarts(), {30}) && has(s->joinStarts(), {0, 90}) && has(s->copyEnds(), {29, 89, 149})) checkSubtitles(s, true), done += 4;
            }
            if (describeDetails(*s).find("\"pixels\":\"") == std::string::npos) throw Error("no details");
            printf("ok   %s  %d files\n", argv[i], done);
        } catch (const std::exception& e) {
            printf("FAIL %s  %s\n", argv[i], e.what());
            failures++;
        }
    unlink(g_tmp.c_str());
    return failures ? 1 : 0;
}
