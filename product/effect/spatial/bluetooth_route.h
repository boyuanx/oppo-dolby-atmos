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
    float blend = 0;
public:
    unsigned stereoBlocks = 0, surroundBlocks = 0;

    void renew(int channels, Clock::time_point now = Clock::now()) {
        if (!channels) { *this = {}; return; }
        if (channels != layout || now >= expires) blocked = false;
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
        bool active = layout && !blocked && now < expires;
        if (!active && blend == 0) return;
        if (active) {
            if (layout == 2) ++stereoBlocks;
            else ++surroundBlocks;
        }
        // Keep the fallback warm. Never discard an unexpected surround channel.
        if (blocked) { blend = 0; renderer.reset(); return; }
        renderer.process(src, scratch, frames, layout == 2);
        for (int i = 0; i < frames; ++i) {
            blend = std::clamp(blend + (active ? 1.f : -1.f) / 512.f, 0.f, 1.f);
            for (int j : {2*i, 2*i+1})
                dst[j] = blend == 1.f ? scratch[j] : blend*scratch[j] + (1.f-blend)*dst[j];
        }
        if (blend == 0) renderer.reset();
    }
};
}
