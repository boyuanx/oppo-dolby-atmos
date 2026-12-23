// Host-only tests of the background renderer setup.
#include "renderer_worker.h"
#include <cassert>
#include <chrono>

namespace {
std::atomic<int> alive{0}, busy{0}, starts{0}, aborted{0};
std::atomic<bool> hold{false};

struct Busy {
    // Vendor setup and teardown never overlap.
    Busy() { assert(++busy == 1); }
    ~Busy() { --busy; }
};

struct Renderer {
    int hint = 0;
    std::thread::id thread;
    Renderer() { ++alive; }
    ~Renderer() {
        Busy guard;
        assert(thread == std::thread::id{} || thread == std::this_thread::get_id());
        --alive;
    }
    template<class Cancelled>
    bool start(const int& request, Cancelled cancelled) {
        Busy guard;
        ++starts;
        thread = std::this_thread::get_id();
        hint = request;
        while (hold) {
            if (cancelled()) {
                ++aborted;
                return false;
            }
            std::this_thread::yield();
        }
        return request != 13; // Unlucky renderers do not start.
    }
};

struct Owner {
    std::mutex control;
    std::unique_ptr<Renderer> active;
    int installed = 0, failed = 0;
    studio::RendererWorker<Renderer, int> worker{this, [](void* ctx, unsigned id, std::unique_ptr<Renderer>& built) {
        auto& self = *static_cast<Owner*>(ctx);
        std::lock_guard guard(self.control);
        if (!self.worker.current(id)) return;
        if (!built) {
            ++self.failed;
            return;
        }
        ++self.installed;
        self.active.swap(built);
    }};
    void select(int hint) {
        std::lock_guard guard(control);
        worker.retire(std::move(active));
        if (hint) worker.request(hint);
        else worker.cancel();
    }
    template<class Check> void until(Check check) {
        const auto deadline = std::chrono::steady_clock::now() + std::chrono::seconds(10);
        while (true) {
            {
                std::lock_guard guard(control);
                if (check()) return;
            }
            assert(std::chrono::steady_clock::now() < deadline);
            std::this_thread::yield();
        }
    }
    ~Owner() {
        {
            std::lock_guard guard(control);
            worker.cancel();
            worker.retire(std::move(active));
        }
        worker.finish();
    }
};
}

// The framework waits for one background call, even when the background thread
// has the next ones ready at once.
static void priority() {
    using namespace std::chrono_literals;
    studio::VendorLock lock;
    std::atomic<int> calls{0}, inside{0};
    std::atomic<bool> stop{false};
    std::thread background[2];
    for (auto& thread : background) thread = std::thread([&] {
        while (!stop) lock.yielding([&] {
            assert(++inside == 1);
            ++calls;
            std::this_thread::sleep_for(2ms);
            --inside;
        });
    });
    int passed = 0;
    for (int i = 0; i < 50; ++i) {
        const int seen = calls;
        while (calls == seen) std::this_thread::yield();
        const int before = calls;
        lock.lock();
        assert(++inside == 1);
        passed += calls - before;
        --inside;
        lock.unlock();
    }
    // None may pass once this thread is queued. Allow for being preempted first.
    assert(passed < 50);
    const int before = calls;
    while (calls < before + 4) std::this_thread::yield(); // Background work resumes.
    stop = true;
    for (auto& thread : background) thread.join();
    assert(lock.yielding([] { return 7; }) == 7);
}

int main() {
    priority();
    {
        Owner owner;
        owner.select(1);
        owner.until([&] { return owner.active && owner.active->hint == 1; });
        // The old instance is gone before the replacement starts.
        owner.select(2);
        owner.until([&] { return owner.active && owner.active->hint == 2; });
        assert(alive == 1 && owner.installed == 2);

        // A failed start is reported once and leaves nothing behind.
        owner.select(13);
        owner.until([&] { return owner.failed == 1; });
        owner.until([&] { return alive == 0; });
        assert(!owner.active);

        // A control call never waits for a start in progress. Only the latest
        // of several requests is delivered.
        hold = true;
        const int before = starts;
        owner.select(3);
        owner.until([&] { return starts == before + 1; });
        for (int hint : {4, 5, 6}) owner.select(hint);
        owner.until([&] { return aborted >= 1; });
        hold = false;
        owner.until([&] { return owner.active && owner.active->hint == 6; });
        assert(owner.installed == 3);

        // STOP during a start.
        hold = true;
        owner.select(7);
        owner.select(0);
        hold = false;
        owner.until([&] { return alive == 0; });
        assert(!owner.active && owner.installed == 3);
    }
    assert(!alive);
    {
        // The last client can leave during a start.
        Owner owner;
        hold = true;
        const int before = starts;
        owner.select(8);
        owner.until([&] { return starts == before + 1; });
    }
    hold = false;
    assert(!alive);
    // An idle worker has no thread and closes cleanly.
    { Owner owner; }
    {
        Owner owner;
        for (int i = 0; i < 2000; ++i) owner.select(i % 3 ? 20 + i : 0);
        owner.select(9);
        owner.until([&] { return owner.active && owner.active->hint == 9; });
    }
    assert(!alive && !busy);
}
