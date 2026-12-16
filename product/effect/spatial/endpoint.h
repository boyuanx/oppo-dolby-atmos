#pragma once
#include "stock_ring.h"

// Called from an effect FMQ thread. One route per stream, with renderer
// startup, configuration and shutdown performed by the control thread.
class Endpoint {
    Bridge& bridge;
    StockRing& stock;
    const int latency;
    int64_t position = 0;
    bool failed = false;
    std::array<float, 960> aligned{};
    static constexpr int frames = StockRing::frames;
    static constexpr int shift = vendorDelay-stockDelay;
    static_assert(shift >= 0 && Bridge::concurrentFrames + shift + frames <= StockRing::history);

  public:
    Endpoint(Bridge& b, StockRing& r) : bridge(b), stock(r), latency(b.latency()+shift) {}
    bool render(const float* in, float* out, int count) {
        if (failed || !in || !out || count <= 0 || count > 8192) return false;
        while (count > 0) {
            int offset = position % frames;
            int n = std::min(count, frames-offset);
            if (!stock.push(in, n)) return fail();
            if (!offset) {
                const int64_t first = position-latency;
                const int skip = int(std::clamp<int64_t>(-first, 0, frames));
                if (skip < frames && !stock.read(first+skip, aligned.data()+2*skip, frames-skip))
                    return fail();
                if (!bridge.supplyAligned(aligned.data())) return fail();
                aligned.fill(0);
            }
            bridge.process(in, out, n, aligned.data());
            in += n*12;
            out += n*2;
            position += n;
            count -= n;
        }
        return true;
    }
  private:
    bool fail() {
        failed = true;
        return false;
    }
};
