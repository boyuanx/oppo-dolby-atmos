#pragma once
#include <algorithm>
#include <cmath>
#include <cstdint>
#include <cstring>
#include <vector>

namespace studio {
// Matches the renderer's level to the dry input, with one gain for both ears.
// The result depends only on the samples, not on how they are split into blocks.
class StereoUpmix {
    // Dominant front impulse of the pinned 48 kHz headphone renderer.
    static constexpr int delay = 1216, fade = 512;
    // Hold the return back so the gain can finish moving before a peak arrives.
    static constexpr int lookahead = 96;
    // Peaks count from 10 ms ahead of the return to at least 35 ms behind it.
    // This spans a 20 Hz half cycle and any spread around the delay above.
    static constexpr int lead = 480, bucket = 240, buckets = 10;
    static constexpr float peakDecay = 1.f - 1.f/2400;
    static constexpr double powerStep = 1./4800;
    static constexpr float quiet = 3e-4f;

    float reference[delay][2]{};
    int cursor = 0, warmup = delay + lookahead - 1;
    float peaks[buckets]{}, ceiling = 0.f;
    int slot = 0, filled = 0, active = 0;
    double wetPower = 0, dryPower = 0;

    struct Held { float wet[2]{}, ceiling = 0.f; };
    Held held[lookahead];
    float limits[lookahead], gains[lookahead];
    double gainSum = lookahead;
    int position = 0;
    float gain = 1.f, weight = 0.f;

    static float dry(float x) { return std::clamp(x, -1.f, 1.f); }

public:
    // STUP replies with the hint of the stereo renderer that is audible now.
    // kPending means the requested one is still being created or waiting for
    // audio. kUnavailable means that none was requested or that it failed, and
    // stays through the retries until one is audible.
    static constexpr int32_t kStatus = 0x53545550; // STUP
    static constexpr int kPending = 0, kUnavailable = -1;
    static int status(int active, bool pending, bool failed) {
        return active >= 0 ? active : pending && !failed ? kPending : kUnavailable;
    }
    static bool request(const void* data, size_t size) {
        int32_t h[4];
        if (!data || size < sizeof(h)) return false;
        std::memcpy(h, data, sizeof(h));
        return h[1] == 4 && h[2] == 4 && h[3] == kStatus;
    }
    static void reply(std::vector<uint8_t>& bytes, int active) {
        int32_t p[] = {0, 4, 4, kStatus, active};
        bytes.resize(sizeof(p));
        std::memcpy(bytes.data(), p, sizeof(p));
    }

    bool audible() const { return weight > 0.f; }

    StereoUpmix() {
        std::fill_n(limits, lookahead, 1.f);
        std::fill_n(gains, lookahead, 1.f);
    }

    // The port already checked input finiteness. Write only FL/FR into
    // preallocated scratch. A failed transaction must retire these queues.
    template<class Render>
    bool process(const float* src, float* scratch, float* dst, int frames, Render render) {
        for (int i = 0; i < frames; ++i) {
            scratch[2*i] = dry(src[12*i]);
            scratch[2*i+1] = dry(src[12*i+1]);
        }
        if (!render(scratch, dst, frames)) return false;
        for (int i = 0; i < 2*frames; ++i)
            if (!std::isfinite(dst[i])) return false;

        for (int i = 0; i < frames; ++i) {
            float* out = dst + 2*i;
            const float* now = scratch + 2*i;
            const float level = match(out, now);
            const auto& next = held[(position + 1) % lookahead];
            if (warmup) {
                --warmup;
                std::copy_n(now, 2, out);
                continue;
            }
            weight = std::min(1.f, weight + 1.f / fade);
            const float bound = std::min(1.f, next.ceiling);
            for (int ear = 0; ear < 2; ++ear) {
                const float wet = std::clamp(next.wet[ear] * level, -bound, bound);
                out[ear] = now[ear] * (1.f - weight) + wet * weight;
            }
        }
        return true;
    }

private:
    // Take one returned frame and the current dry frame. Returns the gain for
    // the oldest held frame, which this call makes due.
    float match(const float* wet, const float* now) {
        const float* ahead = reference[(cursor + lead) % delay];
        peaks[slot] = std::max({peaks[slot], std::abs(ahead[0]), std::abs(ahead[1])});
        ceiling = std::max(ceiling > 1e-6f ? ceiling * peakDecay : 0.f,
                           *std::max_element(peaks, peaks + buckets));
        if (++filled == bucket) {
            filled = 0;
            slot = (slot + 1) % buckets;
            peaks[slot] = 0.f;
        }

        float* due = reference[cursor];
        const bool valid = warmup < lookahead;
        float limit = 1.f;
        position = (position + 1) % lookahead;
        auto& entry = held[position];
        entry = {};
        if (valid) {
            std::copy_n(wet, 2, entry.wet);
            entry.ceiling = ceiling;
            const float wetPeak = std::max(std::abs(wet[0]), std::abs(wet[1]));
            const float dryPeak = std::max(std::abs(due[0]), std::abs(due[1]));
            wetPower += (double(wet[0])*wet[0] + double(wet[1])*wet[1] - wetPower) * powerStep;
            // Up to 1 ms of early response is not a louder return.
            const float* early = reference[(cursor + 48) % delay];
            dryPower += (double(early[0])*early[0] + double(early[1])*early[1] - dryPower) * powerStep;
            if (dryPeak > quiet) active = bucket * buckets;
            else if (active) --active;
            // Leftover tail says nothing about the level of the next passage.
            if (!active) wetPower = 0;
            // Peaks are a hard bound. RMS only matches loudness, so give it a
            // small bias that keeps the first few samples of an onset neutral.
            if (wetPeak > ceiling) limit = ceiling / wetPeak;
            if (active && wetPower > dryPower) {
                const double bias = .002 * ceiling * ceiling;
                limit = std::min(limit, float(std::sqrt((dryPower + bias) / (wetPower + bias))));
            }
        }
        std::copy_n(now, 2, due);
        cursor = (cursor + 1) % delay;

        // Average the lowest limits over the lookahead. No average can exceed
        // the limit of the frame leaving it. Recover by 0.02 per 10 ms during
        // a passage and at once between passages, where only a tail remains.
        limits[position] = limit;
        gain = std::min(*std::min_element(limits, limits + lookahead),
                        gain + (active ? .02f / 480 : 1.f / lookahead));
        gainSum += double(gain) - gains[position];
        gains[position] = gain;
        return float(gainSum / lookahead);
    }
};

// Leave a retired stereo queue without submitting another buffer to it.
// Also smooth profile replacements, where the new queue starts out dry.
struct UpmixTail {
    float last[2]{};
    int remaining = 0;

    void finish(bool wet, float* dst, int frames) {
        static constexpr int fade = 96;
        if (wet) {
            last[0] = dst[2*frames-2];
            last[1] = dst[2*frames-1];
            remaining = fade;
            return;
        }
        for (int i = 0; remaining && i < frames; ++i) {
            float weight = float(--remaining) / fade;
            for (int ear = 0; ear < 2; ++ear) {
                float& sample = dst[2*i+ear];
                sample = last[ear] * weight + sample * (1.f - weight);
            }
        }
    }
};
}
