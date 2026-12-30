// SPDX-License-Identifier: GPL-3.0-or-later
// Writes what is said in a file of 16-bit samples (16 kHz, one channel): one line for each word, with its times in milliseconds.
// captions_cli SPEECH-MODEL VOICE-MODEL THREADS LANGUAGE|auto FILE
#include <chrono>
#include <cstdio>
#include <cstdlib>
#include <filesystem>
#include <fstream>
#include <iostream>

#include "captions.h"
#include "whisper.h"

int main(int argc, char** argv) try {
    if (argc != 6) return 2;
    whisper_log_set([](ggml_log_level, const char*, void*) {}, nullptr);
    const auto now = [] { return std::chrono::duration<double>(std::chrono::steady_clock::now().time_since_epoch()).count(); };
    const double begin = now();
    const auto model = [](const char* path) { return Model{{fopen(path, "rb"), fclose}, int64_t(std::filesystem::file_size(path))}; };
    Captioner captioner(model(argv[1]), model(argv[2]), atoi(argv[3]));
    const double loaded = now();
    std::ifstream file(argv[5], std::ios::binary);
    if (!file) throw std::runtime_error("no such file");
    std::vector<int16_t> block;
    Listener l;
    l.read = [&](float* to, size_t most) {
        block.resize(most);
        file.read(reinterpret_cast<char*>(block.data()), std::streamsize(most * 2));
        const size_t got = size_t(file.gcount()) / 2;
        for (size_t i = 0; i < got; i++) to[i] = float(block[i]) / 32768.f;
        return got;
    };
    int64_t samples = 0;
    int phrases = 0;
    std::string language;
    l.phrase = [&](const std::vector<Word>& words) {
        for (auto& w : words) printf("%lld\t%lld\t%d\t%s\n", (long long)w.from, (long long)w.to, phrases, w.text.c_str());
        phrases++;
    };
    l.language = [&](const std::string& s) { language = s; };
    l.done = [&](int64_t n) { samples = n; };
    captioner.run(std::string(argv[4]) == "auto" ? "" : argv[4], l);
    const double took = now() - loaded;
    fprintf(stderr, "language %s, loaded in %.2f s, %.1f s of sound in %.1f s: %.3f of its length\n", language.c_str(), loaded - begin, double(samples) / RATE, took, took * RATE / double(samples));
} catch (const std::exception& e) {
    fprintf(stderr, "%s\n", e.what());
    return 1;
}
