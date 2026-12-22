#pragma once
#include <algorithm>
#include <cmath>
#include <cstdint>
#include <cstring>
#include <vector>

namespace studio {
class StereoUpmix {
    // Dominant front impulse of the pinned 48 kHz headphone renderer.
    static constexpr int delay = 1216, fade = 512;
    float reference[delay][2]{};
    int cursor = 0, warmup = delay;
    float gain = 1.f, weight = 0.f;

    static float dry(float x) { return std::clamp(x, -1.f, 1.f); }

public:
    static constexpr int32_t kStatus = 0x53545550; // STUP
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

    // The port already checked input finiteness. Write only FL/FR into
    // preallocated scratch. A failed transaction must retire these queues.
    template<class Render>
    bool process(const float* src, float* scratch, float* dst, int frames, Render render) {
        for (int i = 0; i < frames; ++i) {
            scratch[2*i] = dry(src[12*i]);
            scratch[2*i+1] = dry(src[12*i+1]);
        }
        if (!render(scratch, dst, frames)) return false;

        // Keep the two ears linked. Compare the return to the corresponding
        // dry input, not the next passage. Attenuate immediately to both RMS
        // and peak limits and recover by at most 0.02 per 10 ms.
        double wetPower = 0, dryPower = 0;
        float wetPeak = 0, dryPeak = 0;
        const int skip = std::min(warmup, frames);
        warmup -= skip;
        for (int i = 0; i < frames; ++i) {
            for (int ear = 0; ear < 2; ++ear) {
                const int j = 2*i + ear;
                float wet = dst[j], ref = reference[cursor][ear];
                if (!std::isfinite(wet)) return false;
                reference[cursor][ear] = scratch[j];
                if (i < skip) {
                    dst[j] = scratch[j];
                    continue;
                }
                wetPower += double(wet) * wet;
                dryPower += double(ref) * ref;
                wetPeak = std::max(wetPeak, std::abs(wet));
                dryPeak = std::max(dryPeak, std::abs(ref));
            }
            cursor = (cursor + 1) % delay;
        }
        if (dryPeak > 0.f) {
            gain = std::min(1.f, gain + .02f * (frames - skip) / 480.f);
            if (wetPower > dryPower) gain = std::min(gain, float(std::sqrt(dryPower / wetPower)));
            if (wetPeak > dryPeak) gain = std::min(gain, dryPeak / wetPeak);
        }
        for (int i = skip; i < frames; ++i) {
            weight = std::min(1.f, weight + 1.f / fade);
            for (int ear = 0; ear < 2; ++ear) {
                const int j = 2*i + ear;
                float wet = dryPeak > 0.f ? dry(dst[j] * gain) : 0.f;
                dst[j] = scratch[j] * (1.f - weight) + wet * weight;
            }
        }
        return true;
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
