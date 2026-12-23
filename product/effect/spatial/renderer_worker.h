#pragma once
#include "../audio_thread.h"
#include <atomic>
#include <condition_variable>
#include <memory>
#include <mutex>
#include <optional>
#include <thread>
#include <vector>

namespace studio {
// Serializes calls into the renderer library. The framework's thread goes next
// whenever it is waiting, so it waits for one background call at most.
// std::mutex would let the background thread take the lock straight back.
class VendorLock {
    std::mutex mutex;
    std::condition_variable control, background;
    int waiting = 0;
    bool busy = false;

public:
    void lock() {
        std::unique_lock guard(mutex);
        ++waiting;
        control.wait(guard, [this] { return !busy; });
        --waiting;
        busy = true;
    }
    void unlock() {
        std::lock_guard guard(mutex);
        busy = false;
        (waiting ? control : background).notify_one();
    }
    // Runs one library call on a background thread.
    template<class Call>
    auto yielding(Call call) {
        {
            std::unique_lock guard(mutex);
            background.wait(guard, [this] { return !busy && !waiting; });
            busy = true;
        }
        std::lock_guard held(*this, std::adopt_lock);
        return call();
    }
};

// Creates and destroys renderers in order on one thread. The framework holds
// the lock its audio thread needs during each control call, so neither step may
// run inside one. Only the latest request matters.
//
// The owner calls request and cancel, and Install rechecks current, all under
// one lock of its own. This class never calls out with its own lock held.
template<class T, class Request>
class RendererWorker {
public:
    // A null renderer reports a failed start. Install moves out what it keeps.
    using Install = void (*)(void*, unsigned id, std::unique_ptr<T>& built);

private:
    std::mutex mutex;
    std::condition_variable wake;
    std::optional<Request> next;
    std::vector<std::unique_ptr<T>> retired;
    std::atomic<unsigned> latest{0};
    bool quit = false;
    void* const context;
    const Install install;
    std::thread worker;

    void run() {
        enterThread("StudioControl", kNormal);
        std::unique_lock lock(mutex);
        while (true) {
            wake.wait(lock, [this] { return quit || next || !retired.empty(); });
            if (!retired.empty()) {
                // Release the previous vendor instance before creating another.
                std::vector<std::unique_ptr<T>> old;
                old.swap(retired);
                lock.unlock();
                old.clear();
                lock.lock();
                continue;
            }
            if (quit) return;
            const Request request = std::move(*next);
            next.reset();
            const unsigned id = latest;
            lock.unlock();
            {
                auto built = std::make_unique<T>();
                if (!built->start(request, [this, id] { return !current(id); })) built.reset();
                if (current(id)) install(context, id, built);
            }
            lock.lock();
        }
    }
    void notify() {
        if (!worker.joinable()) worker = std::thread([this] { run(); });
        wake.notify_one();
    }

public:
    RendererWorker(void* ctx, Install fn) : context(ctx), install(fn) {}
    bool current(unsigned id) const { return latest == id; }

    void request(Request value) {
        std::lock_guard lock(mutex);
        ++latest;
        next = std::move(value);
        notify();
    }
    void cancel() {
        std::lock_guard lock(mutex);
        ++latest;
        next.reset();
    }
    void retire(std::unique_ptr<T> old) {
        if (!old) return;
        std::lock_guard lock(mutex);
        retired.push_back(std::move(old));
        notify();
    }
    // Waits for at most one unfinished start and all pending teardown. Never
    // call this while holding the owner's lock.
    void finish() {
        {
            std::lock_guard lock(mutex);
            ++latest;
            next.reset();
            quit = true;
            wake.notify_one();
        }
        if (worker.joinable()) worker.join();
    }
    ~RendererWorker() { finish(); }
};
}
