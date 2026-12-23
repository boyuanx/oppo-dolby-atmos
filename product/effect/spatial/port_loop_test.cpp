// Host-only model of the framework queues. The client behaves like
// EffectHalAidl::process: write, wake, then wait for a status with no way out.
#include "port_loop.h"
#include <cassert>
#include <condition_variable>
#include <deque>
#include <limits>
#include <mutex>

namespace {
struct Status { int status = 0, fmqConsumed = 0, fmqProduced = 0; };

struct Event {
    std::mutex mutex;
    std::condition_variable wake;
    bool set = false, broken = false;
    void signal() {
        std::lock_guard lock(mutex);
        set = true;
        wake.notify_all();
    }
    int wait(uint32_t mask, uint32_t* bits, int64_t, bool) {
        std::unique_lock lock(mutex);
        if (broken) return -EINVAL;
        wake.wait(lock, [this] { return set; });
        set = false;
        *bits = mask;
        return 0;
    }
};

template<class T> struct Queue {
    const size_t capacity;
    std::mutex mutex;
    std::condition_variable changed;
    std::deque<T> data;
    explicit Queue(size_t n) : capacity(n) {}
    size_t availableToRead() {
        std::lock_guard lock(mutex);
        return data.size();
    }
    bool write(const T* p, size_t n) {
        std::lock_guard lock(mutex);
        if (data.size() + n > capacity) return false;
        data.insert(data.end(), p, p + n);
        changed.notify_all();
        return true;
    }
    bool read(T* p, size_t n) {
        std::lock_guard lock(mutex);
        if (data.size() < n) return false;
        std::copy_n(data.begin(), n, p);
        data.erase(data.begin(), data.begin() + n);
        changed.notify_all();
        return true;
    }
    bool writeBlocking(const T* p, size_t n, int64_t ns) {
        {
            std::unique_lock lock(mutex);
            // Shortened so the abandoned client case stays fast.
            if (!changed.wait_for(lock, std::chrono::nanoseconds(ns / 10),
                                  [&] { return data.size() + n <= capacity; })) return false;
        }
        return write(p, n);
    }
    bool next(T* p) {
        std::unique_lock lock(mutex);
        if (!changed.wait_for(lock, std::chrono::seconds(5), [&] { return !data.empty(); })) return false;
        *p = data.front();
        data.pop_front();
        changed.notify_all();
        return true;
    }
};

constexpr int frames = 480;
struct Port {
    Event event;
    Queue<Status> status{1};
    Queue<float> input{frames*12}, output{frames*2};
    std::vector<float> src = std::vector<float>(frames*12), dst = std::vector<float>(frames*2);
    std::atomic<bool> stop{false}, failed{false}, healthy{true};
    std::atomic<int> rendered{0}, after{0};
    std::thread worker{[this] {
        studio::PortLoop<Status, Queue<Status>, Queue<float>> loop{status, input, output, src, dst, failed};
        loop.run(event, 1, stop, [this](const float* in, float* out, int n) {
            ++rendered;
            for (int i = 0; i < n*12; ++i) assert(std::isfinite(in[i]));
            for (int i = 0; i < n; ++i) {
                out[2*i] = in[12*i];
                out[2*i+1] = in[12*i+1];
            }
            return healthy.load();
        }, [this](const float*, int n) { after += n; });
    }};
    ~Port() {
        stop = true;
        event.signal();
        worker.join();
    }
    // A missing reply fails here. On the phone it hangs the mixer.
    Status request(const std::vector<float>& pcm) {
        assert(input.write(pcm.data(), pcm.size()));
        event.signal();
        Status reply;
        assert(status.next(&reply));
        return reply;
    }
    void expect(const Status& reply, float left, float right) {
        assert(!reply.status && reply.fmqConsumed == frames*12 && reply.fmqProduced == frames*2);
        std::vector<float> out(frames*2);
        assert(output.read(out.data(), out.size()) && !output.availableToRead());
        assert(out[2] == left && out[3] == right);
    }
};
}

int main() {
    std::vector<float> pcm(frames*12, .25f);
    {
        // Non-finite input is silenced sample by sample.
        Port port;
        port.expect(port.request(pcm), .25f, .25f);
        pcm[12] = std::numeric_limits<float>::quiet_NaN();
        pcm[7] = -std::numeric_limits<float>::infinity();
        port.expect(port.request(pcm), 0.f, .25f);
        std::fill(pcm.begin(), pcm.end(), .25f);
        port.expect(port.request(pcm), .25f, .25f);

        // A malformed size is refused without stopping the port.
        assert(port.request(std::vector<float>(13)).status == -EINVAL && !port.failed);
        // The client may skip an output, for example after an error of its own.
        assert(!port.request(pcm).status && port.output.availableToRead());
        pcm.assign(frames*12, .5f);
        port.expect(port.request(pcm), .5f, .5f);
        assert(!port.failed && port.rendered == 5);

        // A failed callback is final, but a client that got past getState
        // still receives an answer to every request.
        port.healthy = false;
        assert(port.request(pcm).status == -EINVAL && port.failed);
        port.healthy = true;
        for (int i = 0; i < 3; ++i) assert(port.request(pcm).status == -EINVAL);
        assert(port.rendered == 6 && !port.output.availableToRead());
    }
    {
        // The follow-up work runs once for each good reply.
        Port port;
        for (int i = 0; i < 10; ++i) port.expect(port.request(pcm), .5f, .5f);
        while (port.after < 10*frames) std::this_thread::yield();
        assert(port.after == 10*frames);
    }
    {
        // A client that leaves its status unread retires the port. The next
        // one finds the old status instead of waiting.
        Port port;
        for (int i = 0; i < 2; ++i) {
            assert(port.input.write(pcm.data(), pcm.size()));
            port.event.signal();
            while (port.input.availableToRead() || port.rendered <= i) std::this_thread::yield();
        }
        while (!port.failed) std::this_thread::yield();
        Status stale;
        assert(port.status.next(&stale) && !stale.status);
        assert(port.request(pcm).status == -EINVAL);
    }
    {
        // Everything an abandoned request can leave behind is discarded.
        Queue<Status> status(1);
        Queue<float> input(frames*12), output(frames*2);
        assert(studio::drainQueues<Status>(status, input, output));
        const Status late{0, frames*12, frames*2};
        assert(status.write(&late, 1) && input.write(pcm.data(), pcm.size()) && output.write(pcm.data(), frames*2));
        assert(studio::drainQueues<Status>(status, input, output));
        assert(!status.availableToRead() && !input.availableToRead() && !output.availableToRead());
    }
    {
        // A broken event word degrades to polling.
        Port port;
        {
            std::lock_guard lock(port.event.mutex);
            port.event.broken = port.event.set = true;
            port.event.wake.notify_all();
        }
        for (int i = 0; i < 10; ++i) port.expect(port.request(pcm), .5f, .5f);
    }
}
