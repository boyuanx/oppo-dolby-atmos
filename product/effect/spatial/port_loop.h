#pragma once
#include <algorithm>
#include <atomic>
#include <cerrno>
#include <chrono>
#include <cmath>
#include <cstdint>
#include <thread>
#include <vector>

namespace studio {
// Discard abandoned requests and replies. A renderer can wake late for a request,
// even after STOP. Drain once to take back an unread request, make a control
// call that waits for the block in progress, then drain again to drop its reply.
template<class Status, class StatusQueue, class SampleQueue>
bool drainQueues(StatusQueue& status, SampleQueue& input, SampleQueue& output) {
    Status reply{};
    while (status.availableToRead()) if (!status.read(&reply, 1)) return false;
    for (auto* queue : {&input, &output}) {
        std::vector<float> discard(queue->availableToRead());
        if (!discard.empty() && !queue->read(discard.data(), discard.size())) return false;
    }
    return true;
}

// AOSP waits for the status of each request without a timeout. Answer every
// request until the owner joins the thread, even after the callback has failed.
template<class Status, class StatusQueue, class SampleQueue>
struct PortLoop {
    StatusQueue& status;
    SampleQueue& input;
    SampleQueue& output;
    std::vector<float>& src;
    std::vector<float>& dst;
    std::atomic<bool>& failed;

    template<class Event, class Render, class After>
    void run(Event& event, uint32_t ready, const std::atomic<bool>& stop, Render render, After after) {
        while (!stop) {
            uint32_t bits = 0;
            const int rc = event.wait(ready, &bits, 0, true);
            if (stop) break;
            // Poll through an unexpected wait error. Leaving would strand a client
            // that has already checked getState.
            if (rc && rc != -EINTR && rc != -EAGAIN)
                std::this_thread::sleep_for(std::chrono::milliseconds(1));
            answer(render, after);
        }
    }

    template<class Render, class After>
    void answer(Render render, After after) {
        const size_t n = input.availableToRead();
        if (!n) return;
        // The client is waiting for this status and cannot be reading. Anything
        // still in the output belongs to a request it gave up on.
        while (const size_t stale = output.availableToRead())
            if (!output.read(dst.data(), std::min(stale, dst.size()))) break;
        Status reply{};
        reply.status = -EINVAL;
        if (n <= src.size() && input.read(src.data(), n) && n%12 == 0) {
            for (size_t i = 0; i < n; ++i)
                if (!std::isfinite(src[i])) src[i] = 0.f;
            if (!failed && render(src.data(), dst.data(), int(n/12)) && output.write(dst.data(), n/6)) {
                reply.status = 0;
                reply.fmqConsumed = int(n);
                reply.fmqProduced = int(n/6);
            } else failed = true;
        }
        if (!status.writeBlocking(&reply, 1, 100000000)) failed = true;
        // src is private until the next read, even if the client has
        // already queued its next request.
        else if (!reply.status) after(src.data(), int(n/12));
    }
};
}
