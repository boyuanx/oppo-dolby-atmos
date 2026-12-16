#pragma once
#include <condition_variable>
#include <memory>
#include <mutex>
#include <thread>

// RoomLab has a single remote effect. Keep all optional worker Binder
// calls, including cleanup after a late open, off the factory threads.
// The worker build pins the plugin until process exit (-z nodelete).
namespace {
class WorkerControl {
    inline static std::atomic<bool> busy{false};
    struct State {
        Parameter::Common config;
        ndk::SpAIBinder owner;
        Alternate renderer;
        std::condition_variable changed;
        std::mutex mutex;
        bool done = false, ready = false, released = false;
    };
    std::shared_ptr<State> current;

    static void run(std::shared_ptr<State> task) {
        bool ready = task->renderer.start(task->config, task->owner);
        {
            std::unique_lock lock(task->mutex);
            task->ready = ready;
            task->done = true;
            task->changed.notify_one();
            task->changed.wait(lock, [&] { return task->released; });
        }
        // Only this thread may destroy the renderer. A timed-out request
        // cannot publish into a later track or hold a pointer to the relay.
        task.reset();
        busy.store(false);
        __android_log_print(ANDROID_LOG_INFO, "RoomLabFx", "control released");
    }
  public:
    WorkerControl() = default;
    WorkerControl(const WorkerControl&) = delete;
    WorkerControl& operator=(const WorkerControl&) = delete;
    ~WorkerControl() { reset(); }
    explicit operator bool() const { return bool(current); }
    Alternate* operator->() { return &current->renderer; }

    void connect(const Parameter::Common& config, const ndk::SpAIBinder& owner) {
        if (current || busy.exchange(true)) return;
        auto task = std::make_shared<State>();
        task->config = config;
        task->owner = owner;
        auto begin = std::chrono::steady_clock::now();
        std::unique_lock lock(task->mutex);
        std::thread(run, task).detach();
        bool done = task->changed.wait_until(lock, begin + std::chrono::milliseconds(75),
                                              [&] { return task->done; });
        auto us = std::chrono::duration_cast<std::chrono::microseconds>(
            std::chrono::steady_clock::now()-begin).count();
        __android_log_print(ANDROID_LOG_INFO, "RoomLabFx", "control timeout=%d us=%lld",
                            !done, (long long)us);
        if (done && task->ready) current = std::move(task);
        else {
            task->released = true;
            task->changed.notify_one();
            task.reset();
        }
    }
    void reset() {
        if (!current) return;
        std::lock_guard lock(current->mutex);
        current->released = true;
        current->changed.notify_one();
        current.reset();
    }
};
}
