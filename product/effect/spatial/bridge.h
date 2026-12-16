#pragma once
#include <algorithm>
#include "profiles/model.h"
#include <array>
#include <atomic>
#include <cmath>
#include <memory>
#include <thread>
#include <unistd.h>

// Fixed 48 kHz. One producer/audio callback, one consumer/FMQ pump.
// Construct and destroy off the audio thread. Stop callbacks before destruction.
class Bridge {
    static constexpr int size = 480, maxDepth = 20;
    const int depth;
    static_assert(std::atomic<unsigned>::is_always_lock_free);
    using Stereo = std::array<float, size * 2>;
    struct Slot {
        std::array<float, size * 12> data{};
        std::atomic<unsigned> state{0}; // 0 available, 1 submitted, 2 rendered
    };
    std::unique_ptr<Slot[]> queue;
    std::unique_ptr<Stereo[]> dry;
    Stereo output{};
    std::array<float, size * 12> input{};
    Stream& stream;
    const int channels;
    const bool profiled;
    const int alignmentFrames;
    const float profileTrim;
    const bool limitToReturn;
    float gain = 1;
    float alignment[ProfileRenderer::delay][2]{};
    std::atomic<bool> stopping{false}, failed{false};
    uint64_t sent = 0;
    int offset = 0;
    float wet = 0;
    float last[2]{};
    int fade = 0;
    bool rendered = false;
    bool configured = false;
    std::thread pump;

    static float safe(float v) {
        return std::isfinite(v) ? std::clamp(v, -1.f, 1.f) : 0.f;
    }
    // Both paths are already available for the entire 10 ms block. Reduce
    // gain immediately and recover slowly, using one gain for both ears.
    void limitBlock(const Stereo& reference) {
        double energy = 0, target = 0;
        float peak = 0, ceiling = 0;
        for (size_t i = 0; i < output.size(); ++i) {
            if (!std::isfinite(output[i])) {
                output = reference;
                failed = true;
                return;
            }
            peak = std::max(peak, std::abs(output[i]));
            ceiling = std::max(ceiling, std::abs(reference[i]));
            energy += double(output[i]) * output[i];
            target += double(reference[i]) * reference[i];
        }
        float bound = 1;
        if (energy > target) bound = float(std::sqrt(target / energy));
        if (peak > ceiling) bound = std::min(bound, ceiling / peak);
        gain = std::min(bound, gain + .02f);
        for (auto& v : output) v *= gain;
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
        if (sent < unsigned(depth)) return;
        if (!failed.load() && slot.state.load(std::memory_order_acquire) == 2) {
            std::copy_n(slot.data.begin(), output.size(), output.begin());
            slot.state.store(0, std::memory_order_release);
            rendered = true;
            if (limitToReturn) limitBlock(dry[sent % depth]);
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
    static constexpr int delayFrames = size * 8;
    static constexpr int concurrentFrames = size * 12;
    // A large AAudio burst can drain the full sink buffer in back-to-back
    // callbacks. Round up to callback size and reserve one pump block.
    static int playbackDelay(int burst, int buffer) {
        if (burst <= 0 || buffer < burst || buffer > (maxDepth - 1) * size) return 0;
        return std::max(delayFrames, ((buffer + size - 1) / size + 1) * size);
    }
    int latency() const { return size * depth; }
    unsigned processed = 0, fallback = 0; // read only after callback shutdown
    Bridge(Stream& s, int nc, bool useProfile = false,
           int delay = ProfileRenderer::delay, float trim = ProfileRenderer::trim,
           int stereoReturnDelay = 0, bool limit = false, bool concurrent = false,
           int requestedFrames = delayFrames)
        : depth((concurrent ? concurrentFrames : requestedFrames) / size), stream(s), channels(nc), profiled(useProfile),
          alignmentFrames(useProfile && delay > 0 && delay <= ProfileRenderer::delay &&
                          stereoReturnDelay >= 0 && stereoReturnDelay <= delay
                          ? delay - stereoReturnDelay : 0), profileTrim(trim), limitToReturn(limit) {
        if (requestedFrames < delayFrames || requestedFrames > maxDepth * size ||
            requestedFrames % size || (concurrent && requestedFrames != delayFrames) ||
            (nc != 2 && nc != 12) || s.count != size * nc || s.produced != size * 2 ||
            (profiled && (delay <= 0 || delay > ProfileRenderer::delay)) ||
            stereoReturnDelay < 0 || stereoReturnDelay > (profiled ? delay : 0) ||
            !std::isfinite(trim) || trim <= 0 || trim > 1) {
            failed = true;
            return;
        }
        queue = std::make_unique<Slot[]>(depth);
        dry = std::make_unique<Stereo[]>(depth);
        configured = true;
        pump = std::thread([this] { run(); });
    }
    ~Bridge() {
        stopping = true;
        if (pump.joinable()) pump.join();
    }
    bool needsReconnect() const { return failed.load(); }

    // The caller has already aligned the stereo block to the output clock.
    // Supply one complete block at each boundary, never from the FMQ pump.
    bool supplyAligned(const float* stereo) {
        if (!configured || !limitToReturn || offset || !stereo) return false;
        auto& slot = dry[sent % depth];
        for (size_t i = 0; i < slot.size(); ++i) slot[i] = safe(stereo[i]);
        return true;
    }

    // Optional parallel stereo return, synchronized to the same source clock.
    // Keep the return active throughout the stream, including healthy blocks.
    void process(const float* in, float* out, int count, const float* stereoReturn = nullptr) {
        if (!configured || (limitToReturn && !stereoReturn)) {
            // The two clocks can no longer be aligned. Rebuild before reuse.
            configured = false;
            failed = true;
            if (count > 0) std::fill_n(out, count * 2, 0.f);
            return;
        }
        while (count-- > 0) {
            if (!offset) select();
            auto& delayed = dry[sent % depth];
            auto* frame = input.data() + offset * channels;
            for (int c = 0; c < channels; ++c) frame[c] = safe(in[c]);
            const float left = stereoReturn ? safe(stereoReturn[0]) : 0;
            const float right = stereoReturn ? safe(stereoReturn[1]) : 0;
            wet = rendered ? std::min(1.f, wet + 1.f/240) : 0;
            for (int ear = 0; ear < 2; ++ear) {
                int idx = offset * 2 + ear;
                const float local = delayed[idx];
                if (rendered) last[ear] = safe(local + wet * (output[idx] - local));
                *out++ = rendered ? last[ear] :
                    fade ? safe(local + (last[ear] - local) * (fade / 96.f)) : local;
                delayed[idx] = stereoReturn ? (ear ? right : left) : channels == 2 ? frame[ear] :
                    .30f*frame[ear] + .09f*frame[2] + .03f*frame[3] +
                    .16f*(frame[4+ear]+frame[6+ear]) + .12f*frame[8+ear] + .10f*frame[10+ear];
            }
            if (profiled) {
                for (int ear = 0; ear < 2; ++ear) {
                    auto& v = delayed[offset*2+ear];
                    v *= profileTrim;
                    if (alignmentFrames)
                        std::swap(v, alignment[(sent*size+offset)%alignmentFrames][ear]);
                }
            }
            if (fade) --fade;
            in += channels;
            if (stereoReturn) stereoReturn += 2;
            if (++offset == size) {
                submit();
                offset = 0;
            }
        }
    }
};
