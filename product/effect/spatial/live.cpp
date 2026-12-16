// Emulator playback harness. Only low-level synthetic PCM enters AAudio.
#include <aidl/local/audio/ISpatializer.h>
#include <algorithm>
#include <chrono>
#include <cmath>
#include <cstdio>
#include <cstring>
#include <cstdlib>
#include <linux/futex.h>
#include <sys/mman.h>
#include <sys/syscall.h>
#include <unistd.h>
#include <vector>

using aidl::android::hardware::audio::effect::IEffect;
using aidl::local::audio::ISpatializer;
constexpr int samples = 480 * 12;
// The Xiaomi software effect's direct path arrives at frame 1,216 in calibration captures.
constexpr int vendorDelay = 1216;
constexpr float vendorProfileTrim = 1.f;
#include "../offline_fmq.h"
#include "session.h"
#include "bridge.h"
#include "playback.h"

static float syntheticSample(int pos, int channel) {
    if (pos < 0 || pos >= 144000) return 0;
    return .002f * ((pos * (channel + 1) % 257) - 128) / 128;
}

static int expectedFrames(int delay) {
    return ((144000 + delay + 479) / 480) * 480;
}

// Record the vendor effect's own offline output before opening a live endpoint.
static bool vendorExpected(int nc, int profile, std::vector<float>& expected) {
    Session session;
    auto e = session.connect("vendor");
    if (!e || !e->isRemote()) return false;
    IEffect::OpenEffectReturn mq;
    Stream stream;
    if (!ok(e->open(48000, nc, &mq), "expected open") || !ok(e->setEnabled(true), "expected level") ||
        !ok(e->setProfile(profile), "expected profile") ||
        !stream.bind(mq, 480*nc, 960) || !ok(e->start(), "expected start")) return false;
    expected.resize(expectedFrames(vendorDelay)*2);
    std::array<float, 480 * 12> input{};
    for (int t = 0; t < expectedFrames(vendorDelay); t += 480) {
        for (int i = 0; i < 480; ++i)
            for (int ch = 0; ch < nc; ++ch)
                input[i*nc+ch] = syntheticSample(t+i, ch);
        if (!stream.process(input.data(), t/480)) return false;
        std::copy_n(input.data(), 960, expected.data()+t*2);
    }
    if (!ok(e->stop(), "expected stop") || !ok(e->close(), "expected close")) return false;
    e.reset();
    return session.finish();
}

struct Source {
    Bridge& bridge;
    const int nc;
    const bool profiled;
    const bool vendor;
    const int profileDelay;
    const float profileTrim;
    std::vector<float> expected{};
    int verifiedWet = 0;
    int position = 0;
    float peak = 0;
    bool exact = true;
    int firstDry = -1;
    int verifiedDry = 0;
    std::array<float, 480 * 12> input{};
    std::atomic<int> progress{0};
    std::atomic<bool> primed{false};
    int burst = 0, previous = 0;
    Clock::time_point last{};
    // Compute the expected profile offline before opening the playback endpoint.
    void prepare(int profile) {
        auto model = std::make_unique<ProfileRenderer>();
        expected.resize(expectedFrames(profileDelay)*2);
        for (int t = 0; t < expectedFrames(profileDelay); t += 480) {
            for (int i = 0; i < 480; ++i)
                for (int ch = 0; ch < nc; ++ch) input[i*nc+ch] = syntheticSample(t+i, ch);
            model->render(input.data(), expected.data()+t*2, nc, profile);
        }
    }
    void render(float* output, int count) {
        while (count) {
            int n = std::min(count, 480);
            for (int i = 0; i < n; ++i)
                for (int ch = 0; ch < nc; ++ch)
                    input[i*nc+ch] = syntheticSample(position+i, ch);
            bridge.process(input.data(), output, n);
            if (bridge.fallback && firstDry < 0) firstDry = (bridge.processed * 480) + Bridge::delayFrames;
            for (int i = 0; i < 2*n; ++i) {
                peak = std::max(peak, std::abs(output[i]));
                int t = position + i/2, ear = i%2;
                auto in = [&](int ch) { return syntheticSample(t-Bridge::delayFrames-(profiled ? profileDelay : 0), ch); };
                if (!std::isfinite(output[i]) || std::abs(output[i]) > (vendor ? 1.f : .01f)) {
                    exact = false;
                    output[i] = 0;
                }
                int remote = t-Bridge::delayFrames;
                if (profiled && remote >= profileDelay && remote < 144000+profileDelay && (firstDry < 0 || t < firstDry)) {
                    if (std::abs(expected[remote*2+ear]-output[i]) > .0000001f) exact = false;
                    ++verifiedWet;
                }
                if (!profiled && nc == 2 && output[i] != in(ear)) exact = false;
                if (firstDry >= 0 && t >= firstDry + 96 && t < 144000 + Bridge::delayFrames + (profiled ? profileDelay : 0)) {
                    float dry = nc == 2 ? in(ear) : .30f*in(ear) + .09f*in(2) + .03f*in(3)
                        + .16f*(in(4+ear)+in(6+ear)) + .12f*in(8+ear) + .10f*in(10+ear);
                    if (profiled) dry *= profileTrim;
                    if (std::abs(output[i] - dry) > .0000001f) exact = false;
                    ++verifiedDry;
                }
            }
            output += n*2;
            position += n;
            count -= n;
        }
        progress.store(position);
    }
    static void callback(void* cookie, float* output, int count) {
        auto& src = *static_cast<Source*>(cookie);
        if (!src.primed.load()) {
            std::fill_n(output, count * 2, 0.f);
            return;
        }
        auto now = Clock::now();
        src.previous = now - src.last < std::chrono::milliseconds(2) ? src.previous + count : count;
        src.last = now;
        src.burst = std::max(src.burst, src.previous);
        src.render(output, count);
    }
};

int main(int argc, char** argv) {
    if (argc != 3 && argc != 4) return 2;
    if (argc == 4 && (strlen(argv[3]) != 1 || *argv[3] < '0' || *argv[3] > '3')) return 2;
    const bool profiled = argc == 4;
    int nc = !strcmp(argv[1], "stereo") ? 2 : !strcmp(argv[1], "multichannel") ? 12 : 0;
    bool liveFault = !strcmp(argv[2], "aaudio-disconnect");
    bool playback = liveFault || !strcmp(argv[2], "aaudio");
    bool fault = liveFault || !strcmp(argv[2], "disconnect");
    if (!nc || (!playback && !fault && strcmp(argv[2], "paced"))) return 2;
    const char* backend = getenv("SPATIAL_BACKEND");
    if (backend && strcmp(backend, "reference") && strcmp(backend, "vendor")) return 2;
    const bool vendor = backend && !strcmp(backend, "vendor");
    if (vendor && !profiled) return 2;
    const int profileDelay = vendor ? vendorDelay : ProfileRenderer::delay;
    const float profileTrim = vendor ? vendorProfileTrim : ProfileRenderer::trim;
    const int end = 144000 + Bridge::delayFrames + (profiled ? profileDelay : 0);
    std::vector<float> expected;
    if (vendor && !vendorExpected(nc, *argv[3]-'0', expected)) return 9;
    Session session;
    auto e = session.connect(vendor ? "vendor" : "reference");
    IEffect::OpenEffectReturn mq;
    Stream stream;
    if (!e || !e->isRemote() || !ok(e->open(48000, nc, &mq), "open") ||
        !ok(e->setEnabled(true), "level") || (profiled && !ok(e->setProfile(*argv[3]-'0'), "profile")) ||
        !stream.bind(mq, 480*nc, 960) ||
        !ok(e->start(), "start")) return 3;
    {
        Bridge bridge(stream, nc, profiled, profileDelay, profileTrim);
        Source source{bridge, nc, profiled, vendor, profileDelay, profileTrim};
        if (profiled && vendor) source.expected = std::move(expected);
        else if (profiled) source.prepare(*argv[3]-'0');
        int xruns = -1, injected = -1;
        if (playback) {
            Playback sink;
            if (!sink.start(&source, Source::callback)) return 4;
            // The sink can request its entire hardware buffer before the first clock tick.
            usleep(150000);
            source.primed = true;
            auto limit = Clock::now() + std::chrono::seconds(8);
            while (source.progress.load() < end && sink.healthy() && Clock::now() < limit) {
                if (liveFault && injected < 0 && source.progress.load() >= 38400) {
                    if (bridge.needsReconnect()) return 9;
                    injected = source.progress.load();
                    session.releaseWorker();
                }
                usleep(10000);
            }
            xruns = sink.xruns();
            if (!sink.stop() || source.position < end) return 5;
        } else {
            auto start = Clock::now();
            float output[2*960];
            constexpr int blocks[] = {127, 241, 512, 960, 80};
            for (int n = 0; source.position < end; ++n) {
                if (fault && n == 100) {
                    if (bridge.fallback || !bridge.processed || bridge.needsReconnect()) return 9;
                    injected = source.position;
                    session.releaseWorker();
                }
                source.render(output, blocks[n%5]);
                std::this_thread::sleep_until(start + std::chrono::microseconds(
                    int64_t(source.position)*1000000/48000));
            }
        }
        printf("channels=%d frames=%d remote=%u fallback=%u peak=%.7f exact=%d xruns=%d burst=%d dry_samples=%d wet_samples=%d\n",
               nc, source.position, bridge.processed, bridge.fallback, source.peak, source.exact, xruns, source.burst, source.verifiedDry, source.verifiedWet);
        if (!source.exact || source.peak <= 0 ||
            source.peak > (vendor ? 1.f : profiled ? .01f : .00201f) ||
            (profiled && source.verifiedWet < (fault ? 48000 : 288000)) ||
            (playback && xruns != 0) || !bridge.processed || (bridge.fallback > 0) != fault ||
            (fault && (injected < 0 || source.firstDry < injected || source.verifiedDry < 96000))) return 6;
    }
    if (!fault && (!ok(e->stop(), "stop") || !ok(e->close(), "close"))) return 7;
    e.reset();
    return session.finish() ? 0 : 8;
}
