#pragma once

#include <parakeet.h>
#include <whisper.h>

#include <algorithm>
#include <cmath>
#include <cstdint>
#include <functional>
#include <memory>
#include <stdexcept>
#include <string>
#include <vector>

/** Speech to timed words. Plain C++ so the same code runs on the phone and in a desktop check. */
namespace speech {

constexpr int kRate = 16000;

struct Word {
    std::string text;  // UTF-8, no surrounding spaces
    int64_t start, end;  // ms from the start of the audio
    bool opens;  // first word of a sentence-like segment
};

struct Callbacks {
    std::function<void(const Word &)> word;
    std::function<void(int)> progress;  // 0...100
    std::function<bool()> cancelled;
};

struct Range {
    size_t start, end;
};

inline float rms(const float *pcm, size_t count) {
    double sum = 0;
    for (size_t i = 0; i < count; ++i) sum += static_cast<double>(pcm[i]) * pcm[i];
    return count ? static_cast<float>(std::sqrt(sum / count)) : 0.f;
}

/** Cuts long audio at its quietest points so no word is split and no window exceeds `most`. */
inline std::vector<Range> windows(const float *pcm, size_t total, size_t most) {
    constexpr size_t step = kRate / 50, look = 6 * kRate;
    std::vector<Range> out;
    size_t from = 0;
    while (from < total) {
        size_t to = std::min(total, from + most);
        if (to < total) {
            size_t cut = to;
            float best = 1e9f;
            for (size_t i = to - look; i + 5 * step <= to; i += step) {
                const float level = rms(pcm + i, 5 * step);
                if (level < best) {
                    best = level;
                    cut = i + 5 * step / 2;
                }
            }
            to = cut;
        }
        out.push_back({from, to});
        from = to;
    }
    return out;
}

/**
 * Joins model tokens into words. A token that starts with a space starts a word; Arabic letters
 * may be split across tokens, so the bytes are only joined here and never decoded one by one.
 */
class WordBuilder {
  public:
    static bool punctuation(const std::string &piece) {
        static const std::string marks[] = {" ", ",", ".", "!", "?", ";", ":", "-", "\"", "'", "\u060C", "\u061F", "\u061B", "\u2026"};
        for (size_t i = 0; i < piece.size();) {
            size_t step = 0;
            for (const auto &m : marks)
                if (piece.compare(i, m.size(), m) == 0) step = m.size();
            if (!step) return false;
            i += step;
        }
        return true;
    }

    WordBuilder(const Callbacks &callbacks, int64_t from, int64_t to)
        : callbacks_(callbacks), from_(from), to_(to) {}

    void segment() {
        flush();
        opens_ = true;
    }

    void token(const std::string &piece, int64_t start, int64_t end) {
        if (piece.empty()) return;
        if (piece[0] == ' ') flush();
        if (text_.empty()) {
            start_ = start;
            end_ = start;
        }
        text_ += piece;
        // A comma is "heard" across the pause that follows it; it must not stretch the word.
        if (!punctuation(piece)) end_ = std::max(end_, end);
    }

    void flush() {
        const size_t a = text_.find_first_not_of(" \n\t");
        if (a != std::string::npos) {
            const size_t b = text_.find_last_not_of(" \n\t");
            Word w;
            w.text = text_.substr(a, b - a + 1);
            // Words never overlap or run backwards, whatever the model reports.
            w.start = std::clamp(from_ + start_, last_, to_);
            w.end = std::clamp(from_ + end_, w.start, to_);
            w.opens = opens_;
            last_ = w.start;
            opens_ = false;
            callbacks_.word(w);
        }
        text_.clear();
    }

  private:
    const Callbacks &callbacks_;
    const int64_t from_, to_;
    int64_t last_ = from_, start_ = 0, end_ = 0;
    std::string text_;
    bool opens_ = true;
};

struct Abort {
    static bool run(void *data) { return static_cast<const Callbacks *>(data)->cancelled(); }
};

inline void transcribe(const std::string &model, const float *pcm, size_t count, const std::string &language,
                       int threads, const Callbacks &callbacks) {
    using WhisperPtr = std::unique_ptr<whisper_context, decltype(&whisper_free)>;
    using ParakeetPtr = std::unique_ptr<parakeet_context, decltype(&parakeet_free)>;
    WhisperPtr whisper(nullptr, whisper_free);
    ParakeetPtr parakeet(nullptr, parakeet_free);

    const bool isParakeet = model.find("parakeet") != std::string::npos;
    if (isParakeet) {
        auto p = parakeet_context_default_params();
        p.use_gpu = false;
        parakeet.reset(parakeet_init_from_file_with_params(model.c_str(), p));
    } else {
        auto p = whisper_context_default_params();
        p.use_gpu = false;
        // Word times come from the model's own attention (DTW); flash attention hides it.
        const bool turbo = model.find("large-v3-turbo") != std::string::npos, small = model.find("small") != std::string::npos,
                   tiny = model.find("tiny") != std::string::npos;
        p.dtw_token_timestamps = turbo || small || tiny;
        p.dtw_aheads_preset = turbo ? WHISPER_AHEADS_LARGE_V3_TURBO : tiny ? WHISPER_AHEADS_TINY : WHISPER_AHEADS_SMALL;
        p.flash_attn = !p.dtw_token_timestamps;
        whisper.reset(whisper_init_from_file_with_params(model.c_str(), p));
    }
    if (!whisper && !parakeet) throw std::runtime_error("model could not be loaded");

    std::string chosen = language;
    const auto parts = windows(pcm, count, static_cast<size_t>(isParakeet ? 14 : 28) * kRate);
    size_t done = 0;
    for (const auto &part : parts) {
        if (callbacks.cancelled()) return;
        callbacks.progress(static_cast<int>(done * 100 / std::max<size_t>(1, count)));
        const size_t length = part.end - part.start;
        done += length;
        // Models invent words over pure silence.
        if (rms(pcm + part.start, length) < 0.0006f) continue;

        // Both engines want at least a second; pad at the end so times stay exact.
        std::vector<float> input(pcm + part.start, pcm + part.end);
        input.resize(std::max<size_t>(length, kRate * 12 / 10), 0.f);
        const int64_t origin = static_cast<int64_t>(part.start) * 1000 / kRate;
        WordBuilder words(callbacks, origin, static_cast<int64_t>(part.end) * 1000 / kRate);

        if (parakeet) {
            auto p = parakeet_full_default_params(PARAKEET_SAMPLING_GREEDY);
            p.n_threads = threads;
            p.no_context = true;
            p.abort_callback = Abort::run;
            p.abort_callback_user_data = const_cast<Callbacks *>(&callbacks);
            if (parakeet_full(parakeet.get(), p, input.data(), static_cast<int>(input.size())) != 0) {
                if (callbacks.cancelled()) return;
                throw std::runtime_error("recognition failed");
            }
            char text[256];
            for (int i = 0, n = parakeet_full_n_segments(parakeet.get()); i < n; ++i) {
                words.segment();
                for (int k = 0, m = parakeet_full_n_tokens(parakeet.get(), i); k < m; ++k) {
                    const auto token = parakeet_full_get_token_data(parakeet.get(), i, k);
                    const char *piece = parakeet_token_to_str(parakeet.get(), token.id);
                    if (!piece) continue;
                    parakeet_token_to_text(piece, false, text, sizeof(text));
                    words.token(text, token.t0 * 10, token.t1 * 10);
                }
            }
            words.flush();
            continue;
        }

        auto p = whisper_full_default_params(WHISPER_SAMPLING_GREEDY);
        p.n_threads = threads;
        p.no_context = true;
        p.n_max_text_ctx = 0;  // carried-over text is what makes Whisper repeat itself
        p.greedy.best_of = 2;
        p.language = whisper_is_multilingual(whisper.get()) ? chosen.c_str() : "en";
        p.token_timestamps = true;
        p.suppress_nst = true;
        p.print_progress = p.print_realtime = p.print_timestamps = p.print_special = false;
        p.abort_callback = Abort::run;
        p.abort_callback_user_data = const_cast<Callbacks *>(&callbacks);
        if (whisper_full(whisper.get(), p, input.data(), static_cast<int>(input.size())) != 0) {
            if (callbacks.cancelled()) return;
            throw std::runtime_error("recognition failed");
        }
        int64_t previous = -1;
        const whisper_token eot = whisper_token_eot(whisper.get());
        for (int i = 0, n = whisper_full_n_segments(whisper.get()); i < n; ++i) {
            words.segment();
            for (int k = 0, m = whisper_full_n_tokens(whisper.get(), i); k < m; ++k) {
                const auto token = whisper_full_get_token_data(whisper.get(), i, k);
                if (token.id >= eot) continue;
                int64_t start = token.t0 * 10, end = token.t1 * 10;
                if (token.t_dtw >= 0) {
                    // Attention settles near the end of a token, so a word opens right after the
                    // token before it, or about a third of a second earlier when there was a pause.
                    start = std::max<int64_t>(previous < 0 ? 0 : previous + 80, token.t_dtw * 10 - 320);
                    end = token.t_dtw * 10 + 40;
                    previous = token.t_dtw * 10;
                }
                words.token(whisper_full_get_token_text(whisper.get(), i, k), start, end);
            }
        }
        words.flush();
        // Keep one language for the whole part once it has been recognised.
        if (chosen == "auto" && length >= 3 * kRate) chosen = whisper_lang_str(whisper_full_lang_id(whisper.get()));
    }
    if (!callbacks.cancelled()) callbacks.progress(100);
}
}  // namespace speech
