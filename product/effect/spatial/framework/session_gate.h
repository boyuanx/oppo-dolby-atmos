#pragma once
#include <algorithm>
#include <atomic>
#include <cstdint>
#include <mutex>

// Disposable single-output lab. Keep one synthetic insert block only until
// comparison. Neither audio thread can wait for the other or allocate here.
namespace roomlab {
// Serialized by the adapter control lock. Even a failed START consumes
// the selection. Only a successful STOP or RESET opens a new trial.
class DeviceGate {
    bool confirmed = false, started = false;
  public:
    void select(bool eligible, bool accepted) { confirmed = !started && eligible && accepted; }
    bool start() {
        bool allow = confirmed;
        confirmed = false;
        started = true;
        return allow;
    }
    void stop() { confirmed = started = false; }
};

struct InsertBlock {
    std::mutex mutex;
    std::atomic<uint64_t> sequence{0};
    uint64_t published = 0;
    int io = 0, session = 0, count = 0;
    float data[4096*12]{};

    void clear() {
        std::fill_n(data, count, 0.f);
        count = 0;
    }

    // Only control threads may wait, after stopping the producer.
    void retire(int output, int id) {
        std::lock_guard lock(mutex);
        if (io == output && session == id) {
            ++sequence;
            clear();
            io = session = 0;
        }
    }

    void publish(int output, int id, const float* samples, int n) {
        auto step = ++sequence;
        std::unique_lock lock(mutex, std::try_to_lock);
        if (!lock) return;
        clear();
        if (output > 0 && id > 0 && n > 0 && n <= 4096*12) {
            io = output;
            session = id;
            count = n;
            std::copy_n(samples, n, data);
            published = step;
        }
    }
};
inline InsertBlock insert;

struct SessionGate {
    uint64_t seen = 0;
    int candidate = 0;
    unsigned different = 0;

    void reset() { seen = insert.sequence.load(); candidate = 0; }

    bool accept(int io, const float* mixed, int n) {
        std::unique_lock lock(insert.mutex, std::try_to_lock);
        if (!lock) {
            reset();
            return false;
        }
        auto now = insert.sequence.load();
        int current = 0;
        if (now == seen+1 && insert.published == now && io == insert.io &&
                n > 0 && n == insert.count) {
            if (std::equal(mixed, mixed+n, insert.data)) current = insert.session;
            else ++different;
        }
        insert.clear();
        if (insert.sequence.load() != now) current = 0;
        bool paired = current && current == candidate;
        candidate = current;
        seen = now;
        return paired;
    }
};
}
