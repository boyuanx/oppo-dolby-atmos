#pragma once

#include <algorithm>
#include <cmath>
#include <cstddef>
#include <cstdint>
#include <cstring>

extern "C" {
void atmos_tx_bass(void*, int);
void tdas_query_memory(uint32_t*, uint32_t*);
void* tdas_init(void*, void*);
void tdas_set(void*, int, int, int);
int tdas_process(void*, int16_t*, int16_t*, uint32_t);
}

namespace atmos {

// Serialized by the owning effect. The clone stores pointers into its own
// workspace, so a live processor must stay at the same address.
class TxStereo {
    struct Bank {
        // Keep one bit of headroom inside TDAS. Restore it before peak
        // protection so the limiter sees exactly the scale we emit.
        static constexpr float pcmScale = 16384.f;
        alignas(16) uint8_t primary[40960], secondary[768];
        int16_t input[64], output[64];
        float gains[32], peaks[4], gain = 1;
        bool bassEnabled = false;
        int peakBlock = 0;
        int cursor = 0;
        void* state = nullptr;

        void start(int room, int bass) {
            state = nullptr;
            if (!room && !bass) return;
            state = tdas_init(primary, secondary);
            if (!state) return;

            // TxDolby's measured 48 kHz stereo controls (T-502). The clone
            // installs its silence-warmed state on the first refresh.
            const int common[][3] = {
                {0,1,0}, {0,2,2}, {0,17,2}, {0,4,0}, {0,5,0}, {0,6,0},
                {0,8,10}, {0,9,2}, {0,11,0}, {0,12,0}, {0,13,1}, {0,14,0},
                {0,15,0}, {1,0,0}, {2,0,0}, {4,0,0}, {5,0,0}, {6,0,bass != 0},
                {6,1,4}, {7,0,0}, {9,0,room != 0},
                {10,0,0}, {11,0,0}, {12,0,0}
            };
            for (const auto& c : common) tdas_set(state, c[0], c[1], c[2]);
            // Upmixer, surround mode/width and bass seed. Keep the measured
            // control tuple intact until the helper installs the chosen bass.
            static constexpr int rooms[][4] = {
                {0,0,1,1}, {0,1,2,1}, {0,2,2,3}, {4,2,2,3}
            };
            const auto& seed = rooms[room];
            tdas_set(state, 0, 3, seed[0]);
            tdas_set(state, 9, 1, seed[1]);
            tdas_set(state, 9, 2, seed[2]);
            tdas_set(state, 6, 2, seed[3]);
            tdas_set(state, 6, 3, 0);
            atmos_tx_bass(state, bass);
            bassEnabled = bass != 0;
            cursor = 0;
            peakBlock = 0;
            std::fill_n(peaks, 4, 0.f);
            gain = 1;
            std::fill_n(gains, 32, 1.f);
            std::memset(output, 0, sizeof(output));
        }

        // Leave room for the full native bass boost. Keep tracking the dry
        // envelope to suppress delay tails after a sudden drop to silence.
        // Both channels share the same limiter and never exceed full scale.
        void protect() {
            float& bucket = peaks[peakBlock / 24];
            if (peakBlock % 24 == 0) bucket = 0;
            peakBlock = (peakBlock + 1) % 96;
            for (int16_t s : input) bucket = std::max(bucket, std::abs(float(s)) / pcmScale);
            const float recentPeak = *std::max_element(peaks, peaks + 4);
            const float ceiling = bassEnabled ? std::min(1.f, 8.f * recentPeak) : recentPeak;
            float limit = 1;
            for (int i = 31; i >= 0; --i) {
                const float peak = std::max(std::abs(float(output[2*i])),
                                            std::abs(float(output[2*i+1]))) / pcmScale;
                limit = std::min(1.f, limit + .03125f);
                if (peak > ceiling) limit = std::min(limit, ceiling / peak);
                gains[i] = limit;
            }
            for (float& value : gains)
                value = gain = std::min(value, gain + (1.f - gain) / 4800.f);
        }

        // Consume the previous block while filling the next. This adds 32
        // frames of transport delay independent of the caller's buffer size.
        void tick(float* pair) {
            if (!state) return;
            for (int c = 0; c < 2; ++c) {
                input[cursor] = int16_t(std::floor(pair[c] * pcmScale));
                pair[c] = output[cursor] / pcmScale * gains[cursor / 2];
                ++cursor;
            }
            if (cursor == 64) {
                cursor = 0;
                if (tdas_process(state, input, output, 32) != 0) state = nullptr;
                else protect();
            }
        }
    };

    Bank banks[2];
    struct Settings {
        int room = 0, bass = 0;
        bool operator==(const Settings& b) const {
            return room == b.room && bass == b.bass;
        }
    } active, target, requested;
    int current = 0;
    static constexpr int fadeFrames = 960;
    int remaining = 0;
    bool multichannel = false;

public:
    TxStereo() = default;
    TxStereo(const TxStereo&) = delete;
    TxStereo& operator=(const TxStereo&) = delete;

    bool adjust(int room, int bass) {
        if (room < 0 || room > 3 || bass < 0 || bass > 3) return false;
        if (room || bass) {
            uint32_t a = 0, b = 0;
            tdas_query_memory(&a, &b);
            // A 38,784-byte clone overlaps its control state with the 48 kHz
            // ring. Only use the build with a separate 40 KiB workspace.
            if (a != sizeof(banks[0].primary) || b != sizeof(banks[0].secondary))
                return false;
            // Embedded ring addresses are compared as 32-bit offsets.
            for (auto& bank : banks)
                if (uint32_t(reinterpret_cast<uintptr_t>(bank.primary)) > UINT32_MAX - (a - 1))
                    return false;
        }
        requested.room = room;
        requested.bass = bass;
        return true;
    }

    bool bypassed() const { return multichannel; }

    void reset() {
        multichannel = false;
        banks[0].start(0, 0);
        banks[1].start(0, 0);
        active = target = Settings{};
        remaining = 0;
    }

    void process(float* pcm, size_t frames, size_t stride = 2) {
        if (multichannel) return;
        if (stride == 12) {
            // Inspect the full block before touching FL/FR. A track switch can
            // reach the mixer before Studio learns the new player layout.
            for (size_t i = 0; i < frames; ++i) {
                for (size_t ch = 2; ch < stride; ++ch) {
                    if (pcm[i * stride + ch] != 0.f) {
                        reset();
                        multichannel = true;
                        return;
                    }
                }
            }
        }
        for (size_t i = 0; i < frames; ++i, pcm += stride) {
            if (!remaining) {
                if (requested == active && !active.room && !active.bass) return;
                if (!(requested == active)) {
                    target = requested;
                    banks[1-current].start(target.room, target.bass);
                    remaining = fadeFrames;
                }
            }
            for (int c = 0; c < 2; ++c)
                pcm[c] = std::isfinite(pcm[c]) ? std::clamp(pcm[c], -1.f, 1.f) : 0.f;
            if (remaining) {
                // Keep the current filter history alive during a 20 ms fade.
                // Further edits coalesce until the second bank becomes free.
                float next[2]{pcm[0], pcm[1]};
                banks[1-current].tick(next);
                banks[current].tick(pcm);
                const float old = --remaining / float(fadeFrames);
                for (int c = 0; c < 2; ++c)
                    pcm[c] = next[c] + (pcm[c] - next[c]) * old;
                if (!remaining) {
                    current = 1-current;
                    active = target;
                }
            } else banks[current].tick(pcm);
        }
    }
};
}
