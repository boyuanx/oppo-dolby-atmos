#pragma once
#include <algorithm>
#include <cmath>

namespace studio {
// Approximate free-field headphone cues at 48 kHz. No room or listener model.
class BluetoothRender {
    struct Pair {
        int left, delay;
        float gain, shadow;
        bool rear, high;
    };
    // Android 0x2d63f. Lateral sources have the longest far-ear path.
    static constexpr Pair pairs[] = {
        {0, 14, .48f, .58f, false, false}, // front
        {4, 19, .38f, .66f, true,  false}, // back
        {6, 29, .38f, .80f, false, false}, // side
        {8, 11, .34f, .48f, false, true }, // top front
        {10,14, .34f, .54f, true,  true }, // top back
    };
    float history[12][64]{};
    unsigned cursor = 0;
    bool direct = false;

    static float sample(float x) {
        return std::isfinite(x) ? std::clamp(x, -1.f, 1.f) : 0.f;
    }

    float ear(int ch, unsigned t, const Pair& p) const {
        const auto& h = history[ch];
        float x = h[t & 63];
        // Short pinna cues: a gentle rear treble rolloff and a partial
        // notch around 8 kHz for elevated sources (three-sample path).
        if (p.rear) x += .21f * (h[(t-1) & 63] - x);
        if (p.high) x += .24f * (h[(t-3) & 63] - x);
        return x;
    }

public:
    void reset() { *this = BluetoothRender{}; }

    // Input stride remains 12 for stereo routed through the spatializer.
    void process(const float* src, float* dst, int frames, bool stereo) {
        if (frames <= 0) return;
        if (stereo != direct) {
            reset();
            direct = stereo;
        }
        for (int i = 0; i < frames; ++i, src += 12, dst += 2) {
            if (direct) {
                dst[0] = sample(src[0]);
                dst[1] = sample(src[1]);
                continue;
            }
            const float center = .42f * sample(src[2]) + .22f * sample(src[3]);
            float out[2]{center, center};
            for (const auto& p : pairs) {
                for (int side = 0; side < 2; ++side) {
                    const int ch = p.left + side;
                    history[ch][cursor] = sample(src[ch]);
                    out[side] += p.gain * ear(ch, cursor, p);
                    // Symmetric five-tap low pass centered on the far-ear
                    // delay. Keep bass around the head, attenuate treble.
                    const unsigned t = cursor - p.delay;
                    const float mid = ear(ch, t, p);
                    const float low = (ear(ch, t-2, p) + ear(ch, t+2, p)
                        + 4.f * (ear(ch, t-1, p) + ear(ch, t+1, p)) + 6.f * mid) / 16.f;
                    out[1-side] += .84f * p.gain * (mid + p.shadow * (low - mid));
                }
            }
            cursor = (cursor + 1) & 63;
            // Linked soft knee keeps the interaural balance on loud sums.
            const float peak = std::max(std::abs(out[0]), std::abs(out[1]));
            const float scale = peak > .8f ? (1.f - .04f / (peak - .6f)) / peak : 1.f;
            dst[0] = out[0] * scale;
            dst[1] = out[1] * scale;
        }
    }
};
}
