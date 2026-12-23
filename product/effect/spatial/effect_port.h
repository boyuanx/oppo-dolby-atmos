#pragma once
#include "endpoint_effect.h"
#include "port_loop.h"
#include "../audio_thread.h"
#include <aidl/android/hardware/audio/effect/BnEffect.h>
#include <fmq/AidlMessageQueue.h>
#include <atomic>
#include <memory>
#include <mutex>
#include <thread>

namespace {
using namespace aidl::android::hardware::audio::effect;
using android::hardware::EventFlag;
template<class T> using Fmq = android::AidlMessageQueue<T, android::SynchronizedReadWrite>;

// The framework keeps this queue and its event word from open until close.
// reopen may only replace the data queues.
struct PortStatus {
    Fmq<IEffect::Status> queue{1,true};
    EventFlag* event = nullptr;

    bool bind() {
        return event || (queue.isValid() && !EventFlag::createEventFlag(queue.getEventFlagWord(), &event));
    }
    ~PortStatus() { if (event) EventFlag::deleteEventFlag(&event); }
};

struct Port {
    static constexpr uint32_t update = 1u << 10, ready = 1u << 11;
    std::shared_ptr<PortStatus> status;
    Fmq<float> input, output;
    std::vector<float> src, dst;
    std::atomic<bool> stop{false};
    std::atomic<bool> fault{false};
    // Set when the callback fails for good. An owner may supply a flag that
    // outlives the port, so getState can read it without a lock.
    std::atomic<bool>& failed;
    std::thread worker;

    explicit Port(int n, std::shared_ptr<PortStatus> shared = std::make_shared<PortStatus>(),
                  std::atomic<bool>* flag = nullptr)
        : status(std::move(shared)), input(n*12), output(n*2), src(n*12), dst(n*2),
          failed(flag ? *flag : fault) {}
    bool bind(IEffect::OpenEffectReturn& mq) {
        if (!input.isValid() || !output.isValid() || !status->bind()) return false;
        mq.inputDataMQ = input.dupeDesc();
        mq.outputDataMQ = output.dupeDesc();
        mq.statusMQ = status->queue.dupeDesc();
        return true;
    }
    using AfterReply = void (*)(void*, const float*, int);
    void start(EndpointCallback callback, AfterReply afterReply = nullptr) {
        worker = std::thread([this, callback, afterReply] {
            studio::enterThread("StudioPort", studio::kUrgentAudio);
            studio::PortLoop<IEffect::Status, decltype(status->queue), Fmq<float>> loop{
                    status->queue, input, output, src, dst, failed};
            loop.run(*status->event, ready, stop, [&](const float* in, float* out, int n) {
                return callback.render(callback.context, in, out, n);
            }, [&](const float* in, int n) {
                if (afterReply) afterReply(callback.context, in, n);
            });
        });
    }
    void join() {
        stop = true;
        if (status->event) status->event->wake(ready);
        if (worker.joinable()) worker.join();
    }
    ~Port() { join(); }
};
}
