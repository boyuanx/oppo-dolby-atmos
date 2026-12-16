#pragma once

constexpr int stockDelay = 296; // Front impulse peak on the tested Oppo.
static float syntheticSample(int pos, int channel) {
    if (pos < 0 || pos >= 144000) return 0;
    return .002f * ((pos * (channel + 1) % 257) - 128) / 128;
}
