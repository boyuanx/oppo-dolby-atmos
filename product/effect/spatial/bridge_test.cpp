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

static void parallelReturn(int nc, int delay) {
    Stream stream{480 * nc};
    Bridge bridge(stream, nc, true, 1216, 1.f, delay);
    float input[480 * 12]{}, stereo[960]{};
    auto marker = [](int t) { return t < 0 ? 0.f : ((t % 103) + 1) / 256.f; };
    for (int pos = 0; pos < 13000; pos += 157) {
        for (int i = 0; i < 157; ++i) {
            stereo[i*2] = marker(pos+i-delay);
            stereo[i*2+1] = -stereo[i*2];
        }
        // Exercise in-place replacement of the parallel return.
        bridge.process(input, stereo, 157, stereo);
        for (int i = 0; i < 157; ++i) {
            float expected = marker(pos+i-Bridge::delayFrames-1216);
            assert(stereo[i*2] == expected && stereo[i*2+1] == -expected);
        }
        if (bridge.needsReconnect()) stream.release = true;
    }
    assert(bridge.fallback && !bridge.processed);
}

static void burstDelay() {
    assert(Bridge::playbackDelay(962, 2886) == 3840); // Oppo
    assert(Bridge::playbackDelay(2180, 4360) == 5280); // Stock AVD
    assert(Bridge::playbackDelay(3000, 6000) == 6720);
    assert(Bridge::playbackDelay(4096, 4096) == 4800);
    assert(Bridge::playbackDelay(960, 3360) == 3840);
    assert(Bridge::playbackDelay(960, 3361) == 4320);
    assert(!Bridge::playbackDelay(0, 480));
    assert(!Bridge::playbackDelay(960, 480));
    assert(!Bridge::playbackDelay(9600, 9600));
    const int delay = Bridge::playbackDelay(4098, 8196);
    assert(delay == 9120);
    Stream stream{960};
    Bridge bridge(stream, 2, false, 0, 1.f, 0, false, false, delay);
    assert(bridge.latency() == delay);
    float input[960], output[960];
    std::fill_n(input, 960, .25f);
    for (int i = 0; i < delay / 480; ++i) {
        bridge.process(input, output, 480);
        for (float v : output) assert(v == 0);
    }
    assert(!bridge.needsReconnect());
    bridge.process(input, output, 480);
    stream.release = true;
    assert(bridge.fallback == 1 && bridge.processed == 0);
    for (float v : output) assert(v == .25f);
    for (int bad : {0, 3839, 3841, 10080}) {
        Bridge invalid(stream, 2, false, 0, 1.f, 0, false, false, bad);
        assert(invalid.needsReconnect());
    }
    Bridge concurrent(stream, 2, false, 0, 1.f, 0, false, true);
    assert(concurrent.latency() == 5760);
}

int main() {
    burstDelay();
    for (int nc : {2, 12}) {
        for (int delay : {0, 317, 1216}) parallelReturn(nc, delay);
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
    Bridge late(validProfile, 2, true, 1216, 1.f, 1217);
    assert(late.needsReconnect());
    float silence[2]{1, 1};
    late.process(nullptr, silence, 1);
    assert(!silence[0] && !silence[1]);
    Stream missing{960};
    missing.release = true;
    Bridge limited(missing, 2, true, 1216, 1.f, 296, true);
    float block[960], out[960];
    std::fill_n(block, 960, .25f);
    for (int i = 0; i < 8; ++i) limited.process(block, out, 480, block);
    limited.process(block, out, 480);
    assert(limited.needsReconnect());
    for (int i = 0; i < 16; ++i) {
        limited.process(block, out, 480, block);
        for (float v : out) assert(v == 0);
    }
}
