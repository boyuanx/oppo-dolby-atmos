// Emulator playback harness. Only low-level synthetic PCM enters AAudio.
#include <aidl/local/audio/ISpatializer.h>
#include <algorithm>
#include <chrono>
#include <cmath>
#include <cstdio>
#include <cstring>
#include <linux/futex.h>
#include <sys/mman.h>
#include <sys/syscall.h>
#include <unistd.h>
#include <vector>

using aidl::android::hardware::audio::effect::IEffect;
using aidl::local::audio::ISpatializer;
constexpr int samples = 480 * 12;
#include "../offline_fmq.h"
#include "session.h"
#include "bridge.h"
#include "playback.h"

struct Source {
    Bridge& bridge;
    const int nc;
    const bool profiled;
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
    static float sample(int pos, int channel) {
        if (pos < 0 || pos >= 144000) return 0;
        return .002f * ((pos * (channel + 1) % 257) - 128) / 128;
    }
    // Compute the expected profile offline before opening the playback endpoint.
    void prepare(int profile) {
        auto model = std::make_unique<ProfileRenderer>();
        expected.resize((144000+ProfileRenderer::delay)*2);
        for (int t = 0; t < 144000+ProfileRenderer::delay; t += 480) {
            for (int i = 0; i < 480; ++i)
                for (int ch = 0; ch < nc; ++ch) input[i*nc+ch] = sample(t+i, ch);
            model->render(input.data(), expected.data()+t*2, nc, profile);
        }
    }
    void render(float* output, int count) {
        while (count) {
            int n = std::min(count, 480);
            for (int i = 0; i < n; ++i)
                for (int ch = 0; ch < nc; ++ch)
                    input[i*nc+ch] = sample(position+i, ch);
            bridge.process(input.data(), output, n);
            if (bridge.fallback && firstDry < 0) firstDry = (bridge.processed * 480) + Bridge::delayFrames;
            for (int i = 0; i < 2*n; ++i) {
                peak = std::max(peak, std::abs(output[i]));
                int t = position + i/2, ear = i%2;
                auto in = [&](int ch) { return sample(t-Bridge::delayFrames-(profiled ? ProfileRenderer::delay : 0), ch); };
                if (!std::isfinite(output[i]) || std::abs(output[i]) > .01f) {
                    exact = false;
                    output[i] = 0;
                }
                int remote = t-Bridge::delayFrames;
                if (profiled && remote >= ProfileRenderer::delay && remote < 144000+ProfileRenderer::delay && (firstDry < 0 || t < firstDry)) {
                    if (std::abs(expected[remote*2+ear]-output[i]) > .0000001f) exact = false;
                    ++verifiedWet;
                }
                if (!profiled && nc == 2 && output[i] != in(ear)) exact = false;
                if (firstDry >= 0 && t >= firstDry + 96 && t < 144000 + Bridge::delayFrames + (profiled ? ProfileRenderer::delay : 0)) {
                    float dry = nc == 2 ? in(ear) : .30f*in(ear) + .09f*in(2) + .03f*in(3)
                        + .16f*(in(4+ear)+in(6+ear)) + .12f*in(8+ear) + .10f*in(10+ear);
                    if (profiled) dry *= ProfileRenderer::trim;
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
    const int end = 144000 + Bridge::delayFrames + (profiled ? ProfileRenderer::delay : 0);
    Session session;
    auto e = session.connect("reference");
    IEffect::OpenEffectReturn mq;
    Stream stream;
    if (!e || !e->isRemote() || !ok(e->open(48000, nc, &mq), "open") ||
        !ok(e->setEnabled(true), "level") || (profiled && !ok(e->setProfile(*argv[3]-'0'), "profile")) ||
        !stream.bind(mq, 480*nc, 960) ||
        !ok(e->start(), "start")) return 3;
    {
        Bridge bridge(stream, nc, profiled);
        Source source{bridge, nc, profiled};
        if (profiled) source.prepare(*argv[3]-'0');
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
        if (!source.exact || source.peak <= 0 || source.peak > (profiled ? .01f : .00201f) ||
            (profiled && source.verifiedWet < (fault ? 48000 : 288000)) ||
            (playback && xruns != 0) || !bridge.processed || (bridge.fallback > 0) != fault ||
            (fault && (injected < 0 || source.firstDry < injected || source.verifiedDry < 96000))) return 6;
    }
    if (!fault && (!ok(e->stop(), "stop") || !ok(e->close(), "close"))) return 7;
    e.reset();
    return session.finish() ? 0 : 8;
}
