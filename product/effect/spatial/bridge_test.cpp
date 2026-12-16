// Host-only tests. Hold a render past its deadline, then deliver a stale result.
#include <cassert>
#include <atomic>
#include <cstdint>
#include <limits>
#include <thread>

struct Stream {
    int count, produced = 960;
    std::atomic<bool> entered{false}, release{false}, returned{false};

    bool process(float* block, int) {
        entered = true;
        while (!release.load()) std::this_thread::yield();
        for (int i = 0; i < produced; ++i) block[i] = -1.f;
        returned = true;
        return true;
    }
};

#include "bridge.h"

int main() {
    for (int nc : {2, 12}) {
        Stream stream{480 * nc};
        Bridge bridge(stream, nc);
        float input[480*12], output[960];
        std::fill_n(input, 480*nc, 4.f);
        for (int i = 0; i < Bridge::delayFrames / 480; ++i) {
            bridge.process(input, output, 480);
            for (float v : output) assert(v == 0);
        }
        while (!stream.entered.load()) std::this_thread::yield();
        assert(!bridge.needsReconnect());
        std::fill_n(input, 480*nc, std::numeric_limits<float>::infinity());
        for (int i = 0; i < Bridge::delayFrames / 480; ++i) {
            bridge.process(input, output, 480);
            for (float v : output) assert(std::abs(v - (nc == 2 ? 1.f : .96f)) < .000001f);
            assert(bridge.needsReconnect());
            stream.release = true;
            while (!stream.returned.load()) std::this_thread::yield();
        }
        // A late reply must never replace the fallback at the next ring wrap.
        bridge.process(input, output, 480);
        for (float v : output) assert(v == 0);
        assert(bridge.processed == 0);
    }
    Stream mismatch{960};
    Bridge wrong(mismatch, 12);
    assert(wrong.needsReconnect());
    Stream validProfile{960};
    Bridge profiled(validProfile, 2, true, 1216, 1.f);
    assert(!profiled.needsReconnect());
    Stream zeroDelay{960};
    Bridge invalidZero(zeroDelay, 2, true, 0, 1.f);
    assert(invalidZero.needsReconnect());
    Stream longDelay{960};
    Bridge invalidLong(longDelay, 2, true, ProfileRenderer::delay + 1, 1.f);
    assert(invalidLong.needsReconnect());
}
