// SPDX-License-Identifier: GPL-3.0-or-later
#pragma once

#include <atomic>
#include <cstdint>
#include <cstdio>
#include <functional>
#include <memory>
#include <string>
#include <vector>

struct whisper_context;
struct whisper_vad_context;

/** Samples per second of all sound here: one channel, -1..1. */
constexpr int RATE = 16000;

/** A model, which can be a part of a larger file, as in an APK. */
struct Model {
    std::unique_ptr<FILE, int (*)(FILE*)> file;
    int64_t left;  // bytes
};

struct Word {
    int64_t from, to;  // in milliseconds of the whole sound
    std::string text;  // with the space before it, if the language writes one
};

struct Listener {
    /** Puts up to this many samples there, and says how many. 0 at the end. Throws if the sound cannot be read. */
    std::function<size_t(float*, size_t)> read;
    /** What was said without a longer pause, in order. */
    std::function<void(const std::vector<Word>&)> phrase;
    /** The two letters of the language, once, before the first phrase. */
    std::function<void(const std::string&)> language;
    /** How many samples are done. */
    std::function<void(int64_t)> done;
};

/** Writes down what is said. Memory does not grow with the length of the sound. */
class Captioner {
public:
    /** One model writes the words down, the other finds where someone speaks. Throws std::runtime_error with a text for the user. */
    Captioner(Model speech, Model voice, int threads);
    ~Captioner();
    /** The language has two letters, or is empty to find it out. Returns false if it was cancelled. */
    bool run(const std::string& language, const Listener& listener);
    /** Ends run() soon. For any thread, and for good. */
    void cancel() { cancelled_ = true; }

private:
    struct Span { size_t from, to; };  // samples in the buffer
    /** Returns up to where something was heard. */
    size_t write(const float* samples, size_t count, int64_t start, const std::vector<Span>& voices, std::string& language, const Listener& listener);
    std::unique_ptr<whisper_context, void (*)(whisper_context*)> speech_;
    std::unique_ptr<whisper_vad_context, void (*)(whisper_vad_context*)> voice_;
    int threads_;
    std::atomic<bool> cancelled_ = false;
};
