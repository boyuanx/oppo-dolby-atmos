#pragma once
#include <algorithm>
#include <atomic>
#include <cmath>
#include <cstdint>
#include <cstring>
#include <thread>
#include <vector>

namespace studio {
struct ChannelMeter {
    static constexpr int kChannels = 12;
    static constexpr uint32_t kParamKey = 0x53544d54; // 'STMT'
    static constexpr size_t kPayloadBytes = 28; // 4-byte blocks + 12 rms + 12 peak
    static constexpr float kFloorDb = -108.0f;
    static constexpr float kFloorLin = 3.9810717e-6f; // 10^(-108/20)

    // The adapter serializes readers and resets. The single audio writer
    // publishes the block count in the upper bits, bit zero means writing.
    std::atomic<uint64_t> revision{0};
    std::atomic<float> meanSquare[kChannels]{};
    std::atomic<float> peak[kChannels]{};
    static_assert(std::atomic<uint64_t>::is_always_lock_free, "blocks must be lock-free");
    static_assert(std::atomic<float>::is_always_lock_free, "level atomics must be lock-free");

    static uint8_t quantize(float amp) {
        if (!(amp > kFloorLin)) return 0;
        if (amp >= 1.0f) return 255;
        float db = 20.0f * std::log10(amp);
        int q = static_cast<int>(std::lround((db - kFloorDb) * (255.0f / -kFloorDb)));
        return static_cast<uint8_t>(std::clamp(q, 1, 255));
    }

    void push(const float* src, int frames) {
        if (!src || frames <= 0) return;
        float sumSq[kChannels]{};
        float pk[kChannels]{};
        for (int i = 0; i < frames; ++i) {
            const float* frame = src + i * kChannels;
            for (int c = 0; c < kChannels; ++c) {
                float s = frame[c];
                sumSq[c] += s * s;
                float a = std::fabs(s);
                if (a > pk[c]) pk[c] = a;
            }
        }
        uint64_t next = revision.load(std::memory_order_relaxed) + 2;
        revision.store(next - 1, std::memory_order_relaxed);
        std::atomic_thread_fence(std::memory_order_release);
        const float inv = 1.0f / static_cast<float>(frames);
        for (int c = 0; c < kChannels; ++c) {
            // Keep the newest power and the peak since the last read, even with the
            // panel closed. Quantization is monotonic, so only readers need sqrt/log.
            meanSquare[c].store(sumSq[c] * inv, std::memory_order_relaxed);
            float cur = peak[c].load(std::memory_order_relaxed);
            while (pk[c] > cur && !peak[c].compare_exchange_weak(
                    cur, pk[c], std::memory_order_relaxed, std::memory_order_relaxed)) {
            }
        }
        revision.store(next, std::memory_order_release);
    }

    void reset() {
        for (int c = 0; c < kChannels; ++c) {
            meanSquare[c].store(0, std::memory_order_relaxed);
            peak[c].store(0, std::memory_order_relaxed);
        }
    }

    void snapshot(uint8_t out[kPayloadBytes]) {
        float power[kChannels], held[kChannels]{};
        uint32_t seq;
        for (;;) {
            uint64_t start = revision.load(std::memory_order_acquire);
            if (start & 1) {
                std::this_thread::yield();
                continue;
            }
            seq = static_cast<uint32_t>(start >> 1);
            for (int c = 0; c < kChannels; ++c) {
                power[c] = meanSquare[c].load(std::memory_order_relaxed);
                // An overlapping write requires another read. Retain any
                // transients already consumed by this snapshot.
                held[c] = std::max(held[c], peak[c].exchange(0, std::memory_order_relaxed));
            }
            std::atomic_thread_fence(std::memory_order_acquire);
            if (revision.load(std::memory_order_relaxed) == start) break;
        }
        std::memcpy(out, &seq, 4);
        for (int c = 0; c < kChannels; ++c) {
            out[4 + c] = quantize(std::sqrt(power[c]));
            out[16 + c] = quantize(held[c]);
        }
    }

    static bool parseRequest(const void* data, size_t size) {
        // Accept both 16-byte header-only GET_PARAM payloads and full reply-sized buffers.
        if (!data || size < 16) return false;
        int32_t h[4]{};
        std::memcpy(h, data, sizeof(h));
        return h[1] == 4 && h[2] == static_cast<int32_t>(kPayloadBytes)
                && static_cast<uint32_t>(h[3]) == kParamKey;
    }

    void writeReply(std::vector<uint8_t>& bytes) {
        bytes.assign(16 + kPayloadBytes, 0);
        int32_t h[4] = {
            0, 4, static_cast<int32_t>(kPayloadBytes), static_cast<int32_t>(kParamKey)
        };
        std::memcpy(bytes.data(), h, sizeof(h));
        snapshot(bytes.data() + 16);
    }
};
}
