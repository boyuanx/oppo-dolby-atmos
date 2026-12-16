#pragma once
#include <android/binder_auto_utils.h>
#include <memory>

// The worker serializes attach, release and consume under its stream lock.
// Binder can finish unlinking after a new stream has acquired this slot.
template<class Worker>
class StreamOwner {
    struct Lease {
        std::weak_ptr<Worker> worker;
    };
    ndk::SpAIBinder owner;
    Lease* active = nullptr;
    ndk::ScopedAIBinder_DeathRecipient death{AIBinder_DeathRecipient_new([](void* cookie) {
        auto lease = static_cast<Lease*>(cookie);
        if (auto worker = lease->worker.lock()) worker->disconnected(lease);
    })};

  public:
    StreamOwner() {
        AIBinder_DeathRecipient_setOnUnlinked(death.get(), [](void* cookie) {
            delete static_cast<Lease*>(cookie);
        });
    }
    ~StreamOwner() { release(); }
    explicit operator bool() const { return active != nullptr; }

    bool attach(const ndk::SpAIBinder& token, const std::shared_ptr<Worker>& worker) {
        if (active || !token.get() || !AIBinder_isRemote(token.get())) return false;
        auto lease = new Lease{worker};
        if (AIBinder_linkToDeath(token.get(), death.get(), lease) != STATUS_OK) return false;
        active = lease;
        owner = token;
        return true;
    }
    bool consume(const void* cookie) {
        if (!active || active != cookie) return false;
        active = nullptr;
        owner = {};
        return true;
    }
    void release() {
        if (!active) return;
        AIBinder_unlinkToDeath(owner.get(), death.get(), active);
        active = nullptr;
        owner = {};
    }
};
