#pragma once
#include "channel_meter.h"
#include <map>
#include <mutex>

namespace studio {
// The pinned renderer creates and replaces CPDP instances synchronously during
// effect control calls. Bind each to its owning adapter, never to a global "last"
// renderer. An unknown initialization thread simply leaves the graph unavailable.
class LiveEq {
    inline static thread_local LiveEq* owner = nullptr;
    inline static std::mutex mutex;
    inline static std::map<LiveEq*, void*> instances;

public:
    static constexpr uint32_t kKey = 0x53544c51; // STLQ
    static constexpr uint32_t kGainsOnly = 0x53544c47; // STLG
    static constexpr size_t kBytes = ChannelMeter::kPayloadBytes + 4 + 20 * 2;
    using Getter = void (*)(void*, unsigned*, unsigned*, int*, int*);
    using OutputMode = void (*)(void*, int, int, void*);
    using SurroundDecoder = void (*)(void*, int);

    struct Scope {
        LiveEq* previous = owner;
        explicit Scope(LiveEq& current) { owner = &current; }
        ~Scope() { owner = previous; }
    };

    static void initialized(void* instance) {
        if (!owner || !instance) return;
        std::lock_guard guard(mutex);
        instances[owner] = instance;
    }

    static void retiring(void* instance) {
        std::lock_guard guard(mutex);
        for (auto it = instances.begin(); it != instances.end(); ++it) {
            if (it->second == instance) {
                instances.erase(it);
                return;
            }
        }
    }

    void clear() {
        std::lock_guard guard(mutex);
        instances.erase(this);
    }
    ~LiveEq() { clear(); }

    // Called once after START, before publishing the private stereo queues.
    // Both controls must belong to the renderer initialized in this scope.
    bool mobileIeq(OutputMode mode, SurroundDecoder decoder) {
        if (!mode || !decoder || owner != this) return false;
        std::lock_guard guard(mutex);
        auto it = instances.find(this);
        if (it == instances.end()) return false;
        for (const auto& [other, state] : instances)
            if (other != this && state == it->second) return false;
        mode(it->second, 1, 0, nullptr); // plain stereo, no headphone virtualizer
        decoder(it->second, 0);
        return true;
    }

    static uint32_t request(const void* data, size_t size) {
        int32_t h[4];
        if (!data || size < sizeof(h)) return 0;
        std::memcpy(h, data, sizeof(h));
        if (h[1] != 4 || h[2] != kBytes) return 0;
        return h[3] == kKey || h[3] == kGainsOnly ? h[3] : 0;
    }

    // Called on the control thread only. The old STMT reply remains unchanged.
    void reply(uint32_t key, ChannelMeter& meter, std::vector<uint8_t>& bytes, Getter get) {
        bytes.assign(16 + kBytes, 0);
        uint32_t h[] = {0, 4, kBytes, key};
        std::memcpy(bytes.data(), h, sizeof(h));
        uint8_t* payload = bytes.data() + sizeof(h);
        if (key == kGainsOnly) {
            // The folded speaker map doesn't need levels. Leave held peaks intact.
            uint32_t blocks = static_cast<uint32_t>(meter.revision.load(std::memory_order_acquire) >> 1);
            std::memcpy(payload, &blocks, sizeof(blocks));
        } else meter.snapshot(payload);
        if (!get) return;
        unsigned count = 0, hz[20]{};
        int gains[20]{};
        {
            // Shutdown removes the instance under the same lock before freeing it.
            std::lock_guard guard(mutex);
            auto it = instances.find(this);
            if (it == instances.end()) return;
            get(it->second, &count, nullptr, nullptr, nullptr);
            if (count != 20) return;
            get(it->second, &count, hz, gains, nullptr);
        }
        constexpr unsigned expected[] = {47,141,234,328,469,656,844,1031,1313,1688,
                2250,3000,3750,4688,5813,7125,9000,11250,13875,19688};
        if (count != 20 || !std::equal(hz, hz + 20, expected)) return;
        int16_t values[20];
        for (int i = 0; i < 20; ++i) {
            if (gains[i] < -192 || gains[i] > 576) return;
            values[i] = static_cast<int16_t>(gains[i]);
        }
        payload[ChannelMeter::kPayloadBytes] = 1;
        std::memcpy(payload + ChannelMeter::kPayloadBytes + 4, values, sizeof(values));
    }
};
}
