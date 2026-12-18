#pragma once
#include <algorithm>
#include <cstdint>
#include <cstring>

namespace studio {
struct SpeakerMix {
    bool speaker = false, a2dp = false;
    int bluetooth = 0;
    int profile = -1;

    bool includeLfe = false;

    enum class Action { Forward, Local, Bluetooth, Invalid };
    Action parameter(const void* data, size_t size) {
        int32_t p[5]{};
        if (size < 4 * sizeof(int32_t)) return Action::Forward;
        std::memcpy(p, data, std::min(size, sizeof(p)));
        const bool scalar = size == sizeof(p) && p[1] == 4 && p[2] == 4;
        if (p[3] == 0x53544254) {
            if (!scalar || (p[4] != 0 && p[4] != 2 && p[4] != 12)) return Action::Invalid;
            bluetooth = a2dp ? p[4] : 0;
            return Action::Bluetooth;
        }
        if (p[3] == 0x53544c46) { // Studio-only Include LFE switch.
            if (!scalar || (p[4] != 0 && p[4] != 1)) return Action::Invalid;
            includeLfe = p[4] == 1;
            return Action::Local;
        }
        if (scalar && p[3] == 0x100) profile = p[4];
        return Action::Forward;
    }

    bool enabled() const {
        // Movie's own virtualizer already renders the LFE channel.
        return includeLfe && speaker && (profile == 0 || profile == 2 || profile == 3);
    }

    // 48 kHz float 7.1.4 only. The input LFE is already band-limited.
    // Split it equally, using only the available headroom on each front.
    static void fold(float* samples, int frames) {
        for (int i = 0; i < frames; ++i, samples += 12) {
            float bass = samples[3] * 0.5f;
            if (bass == 0) continue;
            for (int c : {0, 1}) {
                float front = samples[c];
                samples[c] = std::clamp(front + bass, std::min(-1.f, front), std::max(1.f, front));
            }
        }
    }
};
}
