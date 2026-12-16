#pragma once
#include "endpoint_effect.h"
#include <aidl/android/hardware/audio/effect/BnEffect.h>
#include <fmq/AidlMessageQueue.h>
#include <algorithm>
#include <atomic>
#include <cmath>
#include <mutex>
#include <thread>

namespace {
using namespace aidl::android::hardware::audio::effect;
using android::hardware::EventFlag;
template<class T> using Fmq = android::AidlMessageQueue<T, android::SynchronizedReadWrite>;

struct Port {
    static constexpr uint32_t ready = 1u << 11;
    Fmq<IEffect::Status> status{1,true};
    Fmq<float> input, output;
    std::vector<float> src, dst;
    EventFlag* event = nullptr;
    std::atomic<bool> stop{false};
    std::thread worker;

    explicit Port(int n) : input(n*12), output(n*2), src(n*12), dst(n*2) {}
    bool bind(IEffect::OpenEffectReturn& mq) {
        if (!input.isValid() || !output.isValid() || !status.isValid() ||
            EventFlag::createEventFlag(status.getEventFlagWord(), &event)) return false;
        mq.inputDataMQ = input.dupeDesc();
        mq.outputDataMQ = output.dupeDesc();
        mq.statusMQ = status.dupeDesc();
        return true;
    }
    using AfterReply = void (*)(void*, const float*, int);
    void start(EndpointCallback callback, AfterReply afterReply = nullptr) {
        worker = std::thread([this, callback, afterReply] {
            while (!stop) {
                uint32_t bits = 0;
                int rc = event->wait(ready, &bits, 0, true);
                if (rc == -EINTR || rc == -EAGAIN) continue;
                if (rc || stop) break;
                size_t n = input.availableToRead();
                if (!n) continue;
                IEffect::Status reply{.status = -EINVAL};
                if (n <= src.size() && n%12 == 0 && !output.availableToRead() &&
                    input.read(src.data(), n) &&
                    std::all_of(src.begin(), src.begin()+n, [](float v) { return std::isfinite(v); }) &&
                    callback.render(callback.context, src.data(), dst.data(), int(n/12)) &&
                    output.write(dst.data(), n/6)) reply = {0, int(n), int(n/6)};
                if (!status.writeBlocking(&reply, 1, 100000000) || reply.status) break;
                // src is private until the next read, even if the client has
                // already queued its next request.
                if (afterReply) afterReply(callback.context, src.data(), int(n/12));
            }
            stop = true;
        });
    }
    ~Port() {
        stop = true;
        if (event) event->wake(ready);
        if (worker.joinable()) worker.join();
        if (event) EventFlag::deleteEventFlag(&event);
    }
};
}
