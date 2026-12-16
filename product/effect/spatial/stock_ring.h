#pragma once
#include <algorithm>
#include <array>
#include <atomic>
#include <cstdint>

// One source callback writes input and reads the delayed stereo return.
// One worker owns each slot from publication through FMQ completion.
// Construct a fresh ring for each track, only destroy after both have stopped.
class StockRing {
  public:
    static constexpr int frames = 480, channels = 12, capacity = 16;
    static constexpr int history = capacity * frames;
    using Block = std::array<float, frames * channels>;

  private:
    static_assert(std::atomic<uint64_t>::is_always_lock_free);
    std::array<Block, capacity> slots{};
    std::atomic<uint64_t> submitted{0}, completed{0};
    uint64_t written = 0;
    bool stopped = false;

  public:
    // The callback splits input on block boundaries. Never overwrite an
    // in-flight block even if the worker misses an entire ring revolution.
    bool push(const float* input, int count) {
        int offset = written % frames;
        if (stopped || !input || count < 1 || count > frames - offset ||
            written - completed.load(std::memory_order_acquire) >= history) {
            stopped = true;
            return false;
        }
        auto& slot = slots[written / frames % capacity];
        std::copy_n(input, count * channels, slot.data() + offset * channels);
        written += count;
        if (written % frames == 0) submitted.store(written, std::memory_order_release);
        return true;
    }

    // Worker only. An unsuccessful render retires the stream at the caller.
    Block* pending() {
        auto next = completed.load(std::memory_order_relaxed);
        if (submitted.load(std::memory_order_acquire) == next) return nullptr;
        return &slots[next / frames % capacity];
    }
    void publish() {
        completed.fetch_add(frames, std::memory_order_release);
    }
    uint64_t ready() const { return completed.load(std::memory_order_acquire); }

    // Callback only. Reject stale and future frames. The caller supplies
    // silence for the negative time preceding the first source frame.
    bool read(uint64_t first, float* out, int count) const {
        const auto end = ready();
        if (stopped || !out || count <= 0 || count > frames || first > end ||
            end - first < uint64_t(count) ||
            (written > history && first / frames < (written + frames - 1) / frames - capacity))
            return false;
        while (count) {
            int offset = first % frames;
            int n = std::min(count, frames-offset);
            auto& slot = slots[first / frames % capacity];
            std::copy_n(slot.data()+offset*2, n*2, out);
            first += n;
            out += n*2;
            count -= n;
        }
        return true;
    }
};
