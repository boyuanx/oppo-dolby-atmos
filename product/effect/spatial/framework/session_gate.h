#pragma once
#include <atomic>
#include <cstdint>

// Disposable single-output lab. The insert runs before the shared spatializer.
// This proves processing order only. A session number does not identify a UID.
namespace roomlab {
inline std::atomic<uint64_t> stamp{0};
static_assert(std::atomic<uint64_t>::is_always_lock_free);
inline void publish(int io, int session) {
    // Reject handles outside the lab range instead of truncating them.
    uint64_t key = io > 0 && io <= 65535 && session > 0 ?
        (uint64_t(io) << 48) | (uint64_t(session) << 16) : 0;
    uint64_t prior = stamp.load();
    while (!stamp.compare_exchange_weak(prior, key | uint16_t(prior+1))) {}
}

struct SessionGate {
    uint64_t seen = 0;
    bool candidate = false;
    void reset() { seen = stamp.load(); candidate = false; }

    bool accept(int io) {
        uint64_t now = stamp.load();
        bool fresh = io > 0 && (now >> 48) == uint64_t(io) && uint16_t(now-seen) == 1;
        bool paired = candidate && fresh && (seen >> 16) == (now >> 16);
        candidate = fresh;
        seen = now;
        return paired;
    }
};
}
