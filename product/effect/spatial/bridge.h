#pragma once
#include <algorithm>
#include "profiles/model.h"
#include <array>
#include <atomic>
#include <cmath>
#include <thread>
#include <unistd.h>

// Fixed 48 kHz. One producer/audio callback, one consumer/FMQ pump.
// Construct and destroy off the audio thread. Stop callbacks before destruction.
class Bridge {
    static constexpr int size = 480, depth = 8;
    static_assert(std::atomic<unsigned>::is_always_lock_free);
    using Stereo = std::array<float, size * 2>;
    struct Slot {
        std::array<float, size * 12> data{};
        std::atomic<unsigned> state{0}; // 0 available, 1 submitted, 2 rendered
    };
    std::array<Slot, depth> queue;
    std::array<Stereo, depth> dry{};
    Stereo output{};
    std::array<float, size * 12> input{};
    Stream& stream;
    const int channels;
    const bool profiled;
    const int profileDelay;
    const float profileTrim;
    float alignment[ProfileRenderer::delay][2]{};
    std::atomic<bool> stopping{false}, failed{false};
    uint64_t sent = 0;
    int offset = 0;
    float wet = 0;
    float last[2]{};
    int fade = 0;
    bool rendered = false;
    std::thread pump;

    static float safe(float v) {
        return std::isfinite(v) ? std::clamp(v, -1.f, 1.f) : 0.f;
    }
    void run() {
        unsigned next = 0;
        while (!stopping.load() && !failed.load()) {
            auto& slot = queue[next % depth];
            if (slot.state.load(std::memory_order_acquire) != 1) {
                usleep(250);
                continue;
            }
            if (!stream.process(slot.data.data(), next)) {
                failed = true;
                break;
            }
            slot.state.store(2, std::memory_order_release);
            ++next;
        }
    }
    void select() {
        auto& slot = queue[sent % depth];
        rendered = false;
        if (sent < depth) return;
        if (!failed.load() && slot.state.load(std::memory_order_acquire) == 2) {
            std::copy_n(slot.data.begin(), output.size(), output.begin());
            slot.state.store(0, std::memory_order_release);
            rendered = true;
            ++processed;
        } else {
            // Never play a late block. Retire the queue until the owner reconnects.
            failed = true;
            if (!fallback && processed && (channels == 12 || profiled)) fade = 96;
            ++fallback;
        }
    }
    void submit() {
        auto& slot = queue[sent % depth];
        if (!failed.load()) {
            std::copy_n(input.begin(), size * channels, slot.data.begin());
            slot.state.store(1, std::memory_order_release);
        }
        ++sent;
    }
  public:
    static constexpr int delayFrames = size * depth;
    unsigned processed = 0, fallback = 0; // read only after callback shutdown
    Bridge(Stream& s, int nc, bool useProfile = false,
           int delay = ProfileRenderer::delay, float trim = ProfileRenderer::trim)
        : stream(s), channels(nc), profiled(useProfile), profileDelay(delay), profileTrim(trim) {
        if ((nc != 2 && nc != 12) || s.count != size * nc || s.produced != size * 2 ||
            (profiled && (profileDelay <= 0 || profileDelay > ProfileRenderer::delay))) {
            failed = true;
            return;
        }
        pump = std::thread([this] { run(); });
    }
    ~Bridge() {
        stopping = true;
        if (pump.joinable()) pump.join();
    }
    bool needsReconnect() const { return failed.load(); }

    void process(const float* in, float* out, int count) {
        if (channels != 2 && channels != 12) {
            if (count > 0) std::fill_n(out, count * 2, 0.f);
            return;
        }
        while (count-- > 0) {
            if (!offset) select();
            auto& delayed = dry[sent % depth];
            auto* frame = input.data() + offset * channels;
            for (int c = 0; c < channels; ++c) frame[c] = safe(in[c]);
            wet = rendered ? std::min(1.f, wet + 1.f/240) : 0;
            for (int ear = 0; ear < 2; ++ear) {
                int idx = offset * 2 + ear;
                const float local = delayed[idx];
                if (rendered) last[ear] = safe(local + wet * (output[idx] - local));
                *out++ = rendered ? last[ear] :
                    fade ? safe(local + (last[ear] - local) * (fade / 96.f)) : local;
                delayed[idx] = channels == 2 ? frame[ear] :
                    .30f*frame[ear] + .09f*frame[2] + .03f*frame[3] +
                    .16f*(frame[4+ear]+frame[6+ear]) + .12f*frame[8+ear] + .10f*frame[10+ear];
            }
            if (profiled) {
                for (int ear = 0; ear < 2; ++ear) {
                    auto& v = delayed[offset*2+ear];
                    v *= profileTrim;
                    std::swap(v, alignment[(sent*size+offset)%profileDelay][ear]);
                }
            }
            if (fade) --fade;
            in += channels;
            if (++offset == size) {
                submit();
                offset = 0;
            }
        }
    }
};
