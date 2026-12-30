// SPDX-License-Identifier: GPL-3.0-or-later
#include "captions.h"

#include <algorithm>
#include <stdexcept>

#include "whisper.h"

namespace {

/** Whisper looks at 30 s at once, whether they are filled or not. A little less, as it needs room after the last word. */
constexpr size_t WINDOW = 29 * RATE;
/** Kept before and after a voice, so that no soft sound is cut off. */
constexpr size_t MARGIN = RATE / 5;
/** What is left of a word before a pause if it really comes after it, in milliseconds. */
constexpr int64_t SOFT = 100;

/** Whether this ends with a whole letter of UTF-8, as one can be spread over several tokens. */
bool isComplete(const std::string& s) {
    for (size_t i = 0; i < s.size();) {
        const auto c = static_cast<unsigned char>(s[i]);
        const size_t n = c < 0x80 ? 1 : c < 0xE0 ? 2 : c < 0xF0 ? 3 : 4;
        if (i + n > s.size()) return false;
        i += n;
    }
    return true;
}

/** Whether this begins with a letter of a language that writes no spaces between words. */
bool standsAlone(const std::string& s) {
    const auto at = [&](size_t i) { return i < s.size() ? static_cast<unsigned char>(s[i]) : 0u; };
    if (at(0) < 0xE0 || at(0) >= 0xF8) return false;
    const unsigned c = at(0) >= 0xF0 ? 0x20000 : (at(0) & 15) << 12 | (at(1) & 63) << 6 | (at(2) & 63);
    return (c >= 0x0E01 && c < 0x1100) || (c >= 0x1780 && c < 0x1800) || (c >= 0x3040 && c < 0xAC00) || (c >= 0xF900 && c < 0xFB00) || c >= 0x20000;
}

/** How whisper.cpp reads a model. */
whisper_model_loader loaderOf(Model& model) {
    return {&model,
            [](void* m, void* to, size_t size) {
                auto& model = *static_cast<Model*>(m);
                const size_t got = fread(to, 1, size_t(std::min(int64_t(size), model.left)), model.file.get());
                model.left -= int64_t(got);
                return got;
            },
            [](void* m) { return static_cast<Model*>(m)->left <= 0; }, [](void*) {}};
}

}  // namespace

Captioner::Captioner(Model speech, Model voice, int threads)
    : speech_(nullptr, whisper_free), voice_(nullptr, whisper_vad_free), threads_(threads) {
    auto options = whisper_context_default_params();
    options.use_gpu = false;
    // Times from what the model listens to at each word: far better than its own time marks (docs/design-decisions.md). Not possible with flash_attn.
    options.flash_attn = false;
    options.dtw_token_timestamps = true;
    options.dtw_aheads_preset = WHISPER_AHEADS_BASE;  // must fit the model of get.py
    auto speechLoader = loaderOf(speech), voiceLoader = loaderOf(voice);
    if (speech.file) speech_.reset(whisper_init_with_params(&speechLoader, options));
    auto voiceOptions = whisper_vad_default_context_params();
    voiceOptions.n_threads = 1;
    voiceOptions.use_gpu = false;
    if (voice.file) voice_.reset(whisper_vad_init_with_params(&voiceLoader, voiceOptions));
    if (!speech_ || !voice_) throw std::runtime_error("The speech model could not be loaded. There may be too little free memory.");
}

Captioner::~Captioner() = default;

bool Captioner::run(const std::string& wanted, const Listener& listener) {
    std::string language = wanted;
    if (!language.empty() && whisper_lang_id(language.c_str()) < 0) throw std::runtime_error("This language is not supported.");
    std::vector<float> buffer;
    int64_t start = 0;  // of the buffer
    bool more = true;
    while (true) {
        while (more && buffer.size() < WINDOW) {
            if (cancelled_) return false;
            const size_t had = buffer.size();
            buffer.resize(WINDOW);
            const size_t got = listener.read(buffer.data() + had, WINDOW - had);
            buffer.resize(had + got);
            more = got > 0;
        }
        if (buffer.empty()) return true;

        auto options = whisper_vad_default_params();
        options.min_silence_duration_ms = 100;
        options.speech_pad_ms = 0;
        const std::unique_ptr<whisper_vad_segments, void (*)(whisper_vad_segments*)> found(
            whisper_vad_segments_from_samples(voice_.get(), options, buffer.data(), int(buffer.size())), whisper_vad_free_segments);
        if (!found) throw std::runtime_error("The sound could not be examined.");
        std::vector<Span> voices;
        for (int i = 0; i < whisper_vad_segments_n_segments(found.get()); i++) {
            // In hundredths of a second.
            const auto from = size_t(whisper_vad_segments_get_segment_t0(found.get(), i) * RATE / 100), to = size_t(whisper_vad_segments_get_segment_t1(found.get(), i) * RATE / 100);
            if (from < std::min(to, buffer.size())) voices.push_back({from, std::min(to, buffer.size())});
        }

        // What is done with now. Silence at the start goes away, so that a window holds as much speech as it can.
        size_t end = buffer.size();
        if (more) {
            const size_t first = voices.empty() ? end - MARGIN : voices[0].from > MARGIN ? voices[0].from - MARGIN : 0;
            if (first > RATE) {
                end = first;
                voices.clear();
            } else if (voices.back().to + MARGIN > buffer.size()) {
                // Someone still speaks at the end: stop at the longest pause of the second half.
                size_t longest = 0;
                for (size_t i = 1; i < voices.size(); i++) {
                    const size_t pause = voices[i].from - voices[i - 1].to;
                    if (voices[i].from > WINDOW / 2 && pause > longest) longest = pause, end = voices[i].from - pause / 2;
                }
                std::erase_if(voices, [&](const Span& v) { return v.from >= end; });
            }
        }
        if (!voices.empty()) {
            const size_t written = write(buffer.data(), end, start, voices, language, listener);
            if (cancelled_) return false;
            // Whisper sometimes ends early, such as where another person begins. The rest then gets a window of its own.
            size_t left = 0;
            for (const auto& v : voices) left += v.to - std::clamp(written, v.from, v.to);
            if (written > RATE && left > RATE) end = written;
        }
        buffer.erase(buffer.begin(), buffer.begin() + std::ptrdiff_t(end));
        start += int64_t(end);
        listener.done(start);
    }
}

size_t Captioner::write(const float* samples, size_t count, int64_t start, const std::vector<Span>& voices, std::string& language, const Listener& listener) {
    auto options = whisper_full_default_params(WHISPER_SAMPLING_GREEDY);
    options.n_threads = threads_;
    options.print_progress = options.print_realtime = options.print_timestamps = options.print_special = false;
    options.no_context = true;
    options.suppress_nst = true;
    options.token_timestamps = true;
    // With them, it leaves out whole sentences more often.
    options.no_timestamps = true;
    options.language = language.empty() ? "auto" : language.c_str();
    options.abort_callback = [](void* flag) { return static_cast<std::atomic<bool>*>(flag)->load(); };
    options.abort_callback_user_data = &cancelled_;
    const int result = whisper_full(speech_.get(), options, samples, int(count));
    if (cancelled_) return 0;
    if (result != 0) throw std::runtime_error("The speech could not be written down.");
    if (language.empty()) language = whisper_lang_str(whisper_full_lang_id(speech_.get()));
    listener.language(language);

    const auto milli = [&](int64_t hundredths) { return start * 1000 / RATE + hundredths * 10; };
    const auto ms = [&](size_t sample) { return (start + int64_t(sample)) * 1000 / RATE; };
    int64_t last = ms(voices[0].from);
    size_t written = 0;
    for (int s = 0; s < whisper_full_n_segments(speech_.get()); s++) {
        std::vector<Word> words;
        std::string text;
        for (int t = 0; t < whisper_full_n_tokens(speech_.get(), s); t++) {
            const auto token = whisper_full_get_token_data(speech_.get(), s, t);
            if (token.id >= whisper_token_eot(speech_.get())) continue;
            text += whisper_token_to_str(speech_.get(), token.id);
            if (!isComplete(text)) continue;
            // t_dtw is where the next token begins.
            const int64_t end = std::max(last, milli(token.t_dtw));
            if (words.empty() || text[0] == ' ' || standsAlone(text)) words.push_back({last, end, text});
            else words.back().text += text, words.back().to = end;
            text.clear();
            last = end;
        }
        for (size_t n = 0; n < words.size(); n++) {
            // A pause belongs to neither of the words beside it. One that is in a word parts it from the next.
            Word& w = words[n];
            for (size_t i = 0; i <= voices.size(); i++) {
                const int64_t quiet = i ? ms(voices[i - 1].to) : INT64_MIN, loud = i < voices.size() ? ms(voices[i].from) : INT64_MAX;
                if (w.to <= quiet || w.from >= loud) continue;
                if (w.from >= quiet - SOFT && loud < w.to) {
                    w.from = loud;
                } else if (w.from < quiet) {
                    if (loud < w.to && n + 1 < words.size() && words[n + 1].from == w.to) words[n + 1].from = loud;
                    w.to = quiet;
                    break;
                }
            }
        }
        // It makes up words where nobody speaks.
        std::erase_if(words, [&](const Word& w) {
            return std::none_of(voices.begin(), voices.end(), [&](const Span& v) {
                return w.from <= ms(v.to) + 500 && w.to >= ms(v.from) - 500;
            });
        });
        if (words.empty()) continue;
        listener.phrase(words);
        written = size_t((words.back().to * RATE / 1000 - start));
    }
    return written;
}
