#include "channel_meter.h"
#include <cassert>
#include <cmath>
#include <cstdio>
#include <limits>
#include <vector>

static void testQuantize() {
    using M = studio::ChannelMeter;
    assert(M::quantize(0.0f) == 0);
    assert(M::quantize(-0.5f) == 0);
    assert(M::quantize(std::numeric_limits<float>::quiet_NaN()) == 0);
    assert(M::quantize(1e-6f) == 0);
    assert(M::quantize(M::kFloorLin) == 0);
    assert(M::quantize(1.0f) == 255);
    assert(M::quantize(1.8f) == 255);

    // -54 dBFS is the exact midpoint of [-108, 0]
    float mid = std::pow(10.0f, -54.0f / 20.0f);
    uint8_t midQ = M::quantize(mid);
    assert(midQ >= 127 && midQ <= 128);

    // -6 dBFS
    float m6 = std::pow(10.0f, -6.0f / 20.0f);
    uint8_t m6Q = M::quantize(m6);
    assert(m6Q >= 240 && m6Q <= 242);

    // -78 dBFS (-24 dBFS signal at -54 dB volume) stays well above zero
    float m78 = std::pow(10.0f, -78.0f / 20.0f);
    uint8_t m78Q = M::quantize(m78);
    assert(m78Q >= 70 && m78Q <= 72);
}

static void testPushAndPeakHold() {
    using M = studio::ChannelMeter;
    M meter;
    constexpr int frames = 480;
    std::vector<float> buf(frames * M::kChannels, 0.0f);

    // Channel 0: DC 0.5 (-6 dBFS RMS & peak)
    // Channel 3: 1 kHz sine (48-sample period at 48 kHz), peak 1.0 (0 dBFS peak, -3 dBFS RMS)
    // Channel 10: single transient impulse 0.8 (-1.9 dBFS peak, tiny RMS)
    for (int i = 0; i < frames; ++i) {
        buf[i * M::kChannels + 0] = 0.5f;
        buf[i * M::kChannels + 3] = std::sin(2.0f * 3.14159265f * i / 48.0f);
        if (i == 100) buf[i * M::kChannels + 10] = 0.8f;
    }
    meter.push(buf.data(), frames);

    // Push a silent block; peak must remain held until snapshot()
    std::vector<float> silence(frames * M::kChannels, 0.0f);
    meter.push(silence.data(), frames);

    uint8_t snap[M::kPayloadBytes]{};
    meter.snapshot(snap);
    uint32_t seq = 0;
    std::memcpy(&seq, snap, 4);
    assert(seq == 2);

    // RMS reflects latest block (silence)
    for (int c = 0; c < M::kChannels; ++c) {
        assert(snap[4 + c] == 0);
    }
    // Peak preserved the earlier transients
    assert(snap[16 + 0] >= 240 && snap[16 + 0] <= 242);
    assert(snap[16 + 3] == 255);
    assert(snap[16 + 10] >= 249 && snap[16 + 10] <= 252);
    assert(snap[16 + 1] == 0);

    // Next snapshot clears held peaks while keeping blocks monotonic
    meter.snapshot(snap);
    std::memcpy(&seq, snap, 4);
    assert(seq == 2);
    for (int c = 0; c < M::kChannels; ++c) {
        assert(snap[16 + c] == 0);
    }

    // Push active block again and verify RMS values directly
    meter.push(buf.data(), frames);
    meter.snapshot(snap);
    assert(snap[4 + 0] >= 240 && snap[4 + 0] <= 242);
    assert(snap[4 + 3] >= 247 && snap[4 + 3] <= 249);
    assert(snap[4 + 10] >= 186 && snap[4 + 10] <= 188);
    assert(snap[16 + 10] >= 249 && snap[16 + 10] <= 252);

    // reset() zeroes levels without rewinding blocks
    meter.push(buf.data(), frames);
    meter.reset();
    meter.snapshot(snap);
    std::memcpy(&seq, snap, 4);
    assert(seq == 4);
    for (int c = 0; c < M::kChannels; ++c) {
        assert(snap[4 + c] == 0 && snap[16 + c] == 0);
    }
}

// No reads while hidden. Reopening must report the latest RMS and the largest
// quantized peak since the previous read, including a transient in the first block.
static void testDelayedRead() {
    using M = studio::ChannelMeter;
    M meter;
    uint8_t expected[M::kChannels]{}, snap[M::kPayloadBytes]{};
    float frame[M::kChannels]{};
    for (int i = 0; i < 1000; ++i) {
        for (int c = 0; c < M::kChannels; ++c) {
            frame[c] = (c % 2 ? -1.f : 1.f) * (1000 - i) / (1000.f * (c + 1));
            expected[c] = std::max(expected[c], M::quantize(std::fabs(frame[c])));
        }
        meter.push(frame, 1);
    }
    meter.snapshot(snap);
    for (int c = 0; c < M::kChannels; ++c) {
        assert(snap[4 + c] == M::quantize(std::sqrt(frame[c] * frame[c])));
        assert(snap[16 + c] == expected[c]);
    }
}

static void testConcurrentSnapshots() {
    using M = studio::ChannelMeter;
    M meter;
    std::atomic<bool> started{false};
    std::thread writer([&] {
        while (!started.load()) std::this_thread::yield();
        float frame[M::kChannels];
        for (int i = 1; i <= 20000; ++i) {
            std::fill_n(frame, M::kChannels, i % 2 ? 0.5f : 0.125f);
            meter.push(frame, 1);
        }
    });
    uint32_t seq = 0;
    started.store(true);
    while (seq < 20000) {
        uint8_t snap[M::kPayloadBytes];
        meter.snapshot(snap);
        uint32_t previous = seq;
        std::memcpy(&seq, snap, 4);
        assert(seq >= previous);
        uint8_t rms = M::quantize(!seq ? 0.f : seq % 2 ? 0.5f : 0.125f);
        uint8_t peak = seq == previous ? 0 : seq - previous > 1 ? M::quantize(0.5f) : rms;
        for (int c = 0; c < M::kChannels; ++c) {
            assert(snap[4 + c] == rms);
            assert(snap[16 + c] == peak);
        }
    }
    writer.join();
}

static void testWireFormat() {
    using M = studio::ChannelMeter;
    M meter;

    std::vector<uint8_t> req(16 + M::kPayloadBytes, 0);
    int32_t h[4] = {0, 4, static_cast<int32_t>(M::kPayloadBytes), static_cast<int32_t>(M::kParamKey)};
    std::memcpy(req.data(), h, sizeof(h));
    assert(M::parseRequest(req.data(), req.size()));
    assert(M::parseRequest(req.data(), 16));

    // Short buffer (< 16-byte header)
    assert(!M::parseRequest(req.data(), 15));
    assert(!M::parseRequest(nullptr, req.size()));

    // Larger reply-sized buffer
    std::vector<uint8_t> larger(64, 0);
    std::memcpy(larger.data(), h, sizeof(h));
    assert(M::parseRequest(larger.data(), larger.size()));

    // Wrong key
    int32_t badKey[4] = {0, 4, static_cast<int32_t>(M::kPayloadBytes), 0x100};
    std::memcpy(req.data(), badKey, sizeof(badKey));
    assert(!M::parseRequest(req.data(), req.size()));

    // Wrong value size
    int32_t badSize[4] = {0, 4, 4, static_cast<int32_t>(M::kParamKey)};
    std::memcpy(req.data(), badSize, sizeof(badSize));
    assert(!M::parseRequest(req.data(), req.size()));

    // Wrong param size
    int32_t badPSize[4] = {0, 8, static_cast<int32_t>(M::kPayloadBytes), static_cast<int32_t>(M::kParamKey)};
    std::memcpy(req.data(), badPSize, sizeof(badPSize));
    assert(!M::parseRequest(req.data(), req.size()));

    // Reply wire layout
    float frame[M::kChannels]{};
    frame[2] = 0.5f;
    meter.push(frame, 1);

    std::vector<uint8_t> rep;
    meter.writeReply(rep);
    assert(rep.size() == 16 + M::kPayloadBytes);
    int32_t rh[4]{};
    std::memcpy(rh, rep.data(), sizeof(rh));
    assert(rh[0] == 0);
    assert(rh[1] == 4);
    assert(rh[2] == static_cast<int32_t>(M::kPayloadBytes));
    assert(static_cast<uint32_t>(rh[3]) == M::kParamKey);
    uint32_t seq = 0;
    std::memcpy(&seq, rep.data() + 16, 4);
    assert(seq == 1);
    assert(rep[16 + 4 + 2] >= 240 && rep[16 + 4 + 2] <= 242);
    assert(rep[16 + 16 + 2] >= 240 && rep[16 + 16 + 2] <= 242);
    assert(rep[16 + 4 + 0] == 0);
}

int main() {
    testQuantize();
    testPushAndPeakHold();
    testDelayedRead();
    testConcurrentSnapshots();
    testWireFormat();
    std::puts("channel_meter_test passed");
    return 0;
}
