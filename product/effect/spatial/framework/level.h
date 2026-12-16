#pragma once
#include <algorithm>
#include <cmath>

// One gain across both ears preserves the spatial balance. Never amplify.
inline bool limitToStock(float* values, const float* stock, int count) {
    float peak = 0, limit = 0;
    double energy = 0, ceiling = 0;
    for (int i = 0; i < count; ++i) {
        if (!std::isfinite(values[i]) || !std::isfinite(stock[i])) return false;
        peak = std::max(peak, std::abs(values[i]));
        limit = std::max(limit, std::abs(stock[i]));
        energy += double(values[i])*values[i];
        ceiling += double(stock[i])*stock[i];
    }
    float gain = peak > limit ? limit/peak : 1.f;
    if (energy > ceiling) gain = std::min(gain, float(std::sqrt(ceiling/energy)));
    for (int i = 0; i < count; ++i)
        values[i] = std::clamp(values[i]*gain, -limit, limit);
    return true;
}

inline void fadeToStock(float* output, const float* stock, const float* last, int frames) {
    // If stock goes silent, silence takes priority over holding the last sample.
    for (int j = 0; j < frames*2; ++j)
        output[j] = stock[j] + (last[j%2]-stock[j])*(float(frames-j/2)/frames);
    if (!limitToStock(output, stock, frames*2)) std::copy_n(stock, frames*2, output);
}

// A buffered reply may be replaced independently of its neighbor. Neither
// side of a split window may borrow peak or energy headroom from the other.
inline void limitSplit(float* output, const float* stock, int frames, int split) {
    if (split <= 0 || split >= frames) return;
    int offset = split*2;
    if (!limitToStock(output, stock, offset) ||
        !limitToStock(output+offset, stock+offset, frames*2-offset))
        std::copy_n(stock, frames*2, output);
}
