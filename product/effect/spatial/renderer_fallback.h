#pragma once
#include <algorithm>
#include <cmath>

namespace studio {
// A renderer that missed one reply may still deliver it later, paired with the
// wrong request. Never submit to it again. Fold 7.1.4 to stereo until its
// queues are replaced, or drained while it is stopped.
class RendererFallback {
    static constexpr int fade = 96;
    float last[2]{}, gain = 1.f;
    int remaining = 0;
    bool lost = false;

    static float safe(float x) {
        return std::isfinite(x) ? std::clamp(x, -1.f, 1.f) : 0.f;
    }

    // Unity fronts with the usual -3 dB center and surrounds and -6 dB heights.
    // Leave LFE out. SpeakerMix has already added it when the user asked for it.
    void fold(const float* src, float* dst, int frames) {
        for (int i = 0; i < frames; ++i, src += 12, dst += 2) {
            for (int ear = 0; ear < 2; ++ear)
                dst[ear] = safe(src[ear]) + .7071f*(safe(src[2]) + safe(src[4+ear]) + safe(src[6+ear]))
                        + .5f*(safe(src[8+ear]) + safe(src[10+ear]));
            const float peak = std::max(std::abs(dst[0]), std::abs(dst[1]));
            gain = std::min(1.f, gain + 1.f/4800);
            if (peak * gain > 1.f) gain = 1.f / peak;
            const float held = remaining ? float(--remaining) / fade : 0.f;
            for (int ear = 0; ear < 2; ++ear)
                dst[ear] = last[ear]*held + std::clamp(dst[ear]*gain, -1.f, 1.f)*(1.f-held);
        }
    }

public:
    bool failed() const { return lost; }
    void recover() { *this = RendererFallback{}; }

    // Always fills dst, which must not overlap the others. The renderer gets
    // input. The fold uses src, which differs while a route feeds the renderer
    // silence, because the fold has no response to ring out.
    template<class Render>
    void process(const float* input, const float* src, float* dst, int frames, Render render) {
        if (!lost && render(input, dst, frames) &&
            std::all_of(dst, dst + 2*frames, [](float v) { return std::isfinite(v); })) {
            last[0] = dst[2*frames-2];
            last[1] = dst[2*frames-1];
            return;
        }
        if (!lost) {
            lost = true;
            remaining = fade;
        }
        fold(src, dst, frames);
    }
};
}
