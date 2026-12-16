#include "stock_ring.h"
#include <cstdlib>
#include <memory>
#include <thread>

static void check(bool condition) { if (!condition) std::abort(); }
static float marker(uint64_t frame) { return float(frame % 999983 + 1); }

int main() {
    auto ring = std::make_unique<StockRing>();
    StockRing::Block in{};
    float out[960]{};
    check(!ring->pending() && !ring->read(0, out, 1));
    for (int i = 0; i < StockRing::capacity; ++i) check(ring->push(in.data(), 480));
    auto* held = ring->pending();
    check(held && !ring->push(in.data(), 1));
    ring->publish();
    check(!ring->push(in.data(), 480) && !ring->read(0, out, 1));

    ring = std::make_unique<StockRing>();
    constexpr int blocks = 36000; // Six minutes, 2,250 revolutions.
    std::thread worker([&] {
        for (int b = 0; b < blocks; ++b) {
            StockRing::Block* slot;
            while (!(slot = ring->pending())) std::this_thread::yield();
            for (int i = 0; i < 480; ++i) {
                float value = (*slot)[i*12+11];
                check(value == marker(b*480+i));
                (*slot)[2*i] = value;
                (*slot)[2*i+1] = -value;
            }
            ring->publish();
        }
    });
    for (int b = 0; b < blocks; ++b) {
        int t = b * 480;
        for (int i = 0; i < 480; ++i) in[i*12+11] = marker(t+i);
        check(ring->push(in.data(), 127));
        if (t >= StockRing::history) check(!ring->read(t-StockRing::history, out, 1));
        check(!ring->read(t, out, 1));
        check(ring->push(in.data()+127*12, 353));
        if (b >= 14) {
            int first = t-6680;
            while (ring->ready() < uint64_t(first+480)) std::this_thread::yield();
            check(ring->read(first, out, 480));
            for (int i = 0; i < 480; ++i)
                check(out[2*i] == marker(first+i) && out[2*i+1] == -marker(first+i));
        }
    }
    worker.join();
    check(ring->ready() == blocks*480);
}
