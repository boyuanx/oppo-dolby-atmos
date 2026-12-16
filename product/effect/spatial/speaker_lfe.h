#pragma once
#include <algorithm>
#include <cstdint>
#include <cstring>

namespace studio {
struct SpeakerMix {
    bool speaker = false;
    int profile = -1;

    void parameter(const void* data, size_t size) {
        int32_t p[5];
        if (size != sizeof(p)) return;
        std::memcpy(p, data, sizeof(p));
        if (p[1] == 4 && p[2] == 4 && p[3] == 0x100) profile = p[4];
    }

    bool enabled() const {
        // Movie's own virtualizer already renders the LFE channel.
        return speaker && (profile == 0 || profile == 2 || profile == 3);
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
