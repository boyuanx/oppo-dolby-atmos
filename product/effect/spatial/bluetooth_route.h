#pragma once
#include "bluetooth_render.h"
#include <chrono>

namespace studio {
class BluetoothRoute {
    using Clock = std::chrono::steady_clock;
    BluetoothRender renderer;
    Clock::time_point expires{};
    int layout = 0;
    bool blocked = false;
    static constexpr int holdFrames = 48 * 80;
    int drain = -1;
    float blend = 0, direct = 0;

    static float step(float weight, bool up) {
        return std::clamp(weight + (up ? 1.f : -1.f) / 512.f, 0.f, 1.f);
    }
    static float safe(float x) {
        return std::isfinite(x) ? std::clamp(x, -1.f, 1.f) : 0.f;
    }
public:
    unsigned stereoBlocks = 0, surroundBlocks = 0;

    void renew(int channels, Clock::time_point now = Clock::now()) {
        if (!channels) {
            // Player notifications can precede the last queued audio. Duplicate
            // clears must not extend the hold, even if processing stalls.
            if (drain < 0) {
                drain = blend > 0 ? holdFrames : 0;
                expires = std::min(expires, now + std::chrono::milliseconds(80));
            }
            return;
        }
        if (channels != layout || drain >= 0 || now >= expires) blocked = false;
        drain = -1;
        layout = channels;
        // Studio refreshes every five seconds, and immediately on player changes.
        expires = now + std::chrono::seconds(8);
    }
    void process(const float* src, float* dst, float* scratch, int frames,
                 Clock::time_point now = Clock::now()) {
        if (layout == 2 && !blocked) {
            // A source change can reach the audio thread before the monitor.
            for (int i = 0; i < frames * 12; ++i)
                if (i % 12 >= 2 && src[i] != 0.f) { blocked = true; break; }
        }
        // Never fade through a stale stereo path over unexpected surround.
        if (blocked) {
            if (blend > 0) renderer.reset();
            blend = 0;
            return;
        }
        const bool active = layout && now < expires && drain != 0;
        if (!active && blend == 0) return;
        if (active) {
            if (layout == 2) ++stereoBlocks;
            else ++surroundBlocks;
        }
        if (blend == 0) direct = layout == 2 ? 1.f : 0.f;
        const bool dry = layout == 2 && direct == 1.f;
        renderer.process(src, scratch, frames, dry);
        for (int i = 0; i < frames; ++i) {
            // Freeze the current mix during drain. Both ramps are convex so
            // coherent paths never add a gain bump during handoff.
            if (!active || drain == 0) blend = step(blend, false);
            else if (drain < 0) {
                blend = step(blend, true);
                direct = step(direct, layout == 2);
            } else --drain;
            if (blend == 0) {
                renderer.reset();
                break;
            }
            for (int ear = 0; ear < 2; ++ear) {
                int j = 2*i + ear;
                float local = scratch[j];
                if (!dry && direct > 0)
                    local = direct*safe(src[12*i+ear]) + (1.f-direct)*local;
                dst[j] = blend == 1.f ? local : blend*local + (1.f-blend)*safe(dst[j]);
            }
        }
    }
};
}
