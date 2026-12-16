// Standard AIDL V3 effect boundary test. No playback or system registration.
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
#include "../offline_fmq.h"
#include "session.h"
#include "bridge.h"
#include "stimulus.h"
#include "expected.h"
#include "stock_effect.h"
#include "endpoint.h"
#include "endpoint_effect.h"

using namespace aidl::android::hardware::audio::effect;
using namespace aidl::android::media::audio::common;

struct StockWorker {
    StockRing& queue;
    std::atomic<bool> stop{false}, started{false};
    std::atomic<int> result{-1};
    StockThread worker;
    explicit StockWorker(StockRing& q) : queue(q) {}
    bool start() {
        if (!worker.start([this] {
            result = withStock([this](Stream& fx) {
                started = true;
                for (unsigned n = 0; !stop;) {
                    auto* b = queue.pending();
                    if (!b) { usleep(250); continue; }
                    if (!fx.process(b->data(), n++)) return 1;
                    queue.publish();
                }
                return 0;
            });
        })) return false;
        auto deadline = Clock::now()+std::chrono::seconds(3);
        while (!started && result < 0 && Clock::now() < deadline) usleep(1000);
        return started;
    }
    void finish() {
        stop = true;
        worker.join();
    }
    ~StockWorker() { finish(); }
};

static int exercise(Stream& wet, Session& session, bool fault, const std::vector<float>& raw) {
    auto queue = std::make_unique<StockRing>();
    StockWorker stock(*queue);
    if (!stock.start()) return 4;
    auto owner = std::make_unique<Bridge>(wet, 12, true, vendorDelay, 1.f, stockDelay, true, true);
    Bridge& bridge = *owner;
    Endpoint route(bridge, *queue);
    auto effect = makeEndpoint({&route, [](void* ctx, const float* in, float* out, int n) {
        return static_cast<Endpoint*>(ctx)->render(in, out, n);
    }});
    auto client = ndk::SharedRefBase::make<BpEffect>(effect->asBinder());
    Parameter::Common c;
    c.session = 1;
    c.ioHandle = 1;
    c.input.frameCount = 960;
    c.input.base.sampleRate = 48000;
    c.input.base.channelMask = AudioChannelLayout::make<AudioChannelLayout::layoutMask>(0x2d63f);
    c.input.base.format.type = AudioFormatType::PCM;
    c.input.base.format.pcm = PcmType::FLOAT_32_BIT;
    c.output = c.input;
    IEffect::OpenEffectReturn mq;
    if (client->open(c, std::nullopt, &mq).isOk()) return 5;
    c.output.base.channelMask = AudioChannelLayout::make<AudioChannelLayout::layoutMask>(3);
    Stream io;
    if (!ok(client->open(c, std::nullopt, &mq), "endpoint open") ||
        !io.bind(mq, 960*12, 960*2) || !ok(client->command(CommandId::START), "endpoint start")) return 6;
    std::vector<float> oracle(144480*2);
    FILE* ref = fopen("stock.f32", "rb");
    if (!ref || fread(oracle.data(), sizeof(float), oracle.size(), ref) != oracle.size()) return 7;
    fclose(ref);
    constexpr int delay = Bridge::concurrentFrames+vendorDelay-stockDelay;
    constexpr int lengths[] = {127, 241, 512, 960, 80};
    int pos = 0, released = -1;
    std::vector<float> rendered;
    rendered.reserve(320000);
    auto start = Clock::now();
    double slowest = 0;
    for (int block = 0; pos < delay+144480; ++block) {
        if (fault && pos >= 38400 && released < 0) {
            if (bridge.needsReconnect()) return 8;
            released = pos;
            session.releaseWorker();
        }
        float pcm[960*12];
        int n = lengths[block%5];
        for (int i = 0; i < n*12; ++i) pcm[i] = syntheticSample(pos+i/12, i%12);
        io.count = n*12;
        io.produced = n*2;
        auto tick = Clock::now();
        if (!io.process(pcm, block)) return 9;
        slowest = std::max(slowest, std::chrono::duration<double,std::milli>(Clock::now()-tick).count());
        rendered.insert(rendered.end(), pcm, pcm+n*2);
        pos += n;
        std::this_thread::sleep_until(start+std::chrono::microseconds(int64_t(pos)*1000000/48000));
    }
    if (!ok(client->command(CommandId::STOP), "stop") ||
        client->command(CommandId::START).isOk() ||
        !ok(client->close(), "close") || client->open(c, std::nullopt, &mq).isOk()) return 10;
    stock.finish();
    int fade = int(bridge.processed)*480 + Bridge::concurrentFrames;
    if (stock.result != 0 || !bridge.processed || bool(bridge.fallback) != fault ||
        (fault && (fade < released || fade-released > Bridge::concurrentFrames))) return 11;
    // Scale a separate offline render using the measured stock peak and energy.
    // Check each output sample, including both sides of the handoff.
    int matches = 0, changed = 0, verified = 0, blended = 0;
    float gain = 1;
    double wetEnergy = 0;
    auto stockAt = [&](int t, int ear) { return t < delay ? 0.f : oracle[(t-delay)*2+ear]; };
    constexpr int startWet = Bridge::concurrentFrames;
    // The last 440 stock frames do not cover an entire limiter window.
    // Only compare blocks for which both independent renders are complete.
    const int covered = std::min(int(raw.size()/2), int(oracle.size()/2)+delay-startWet);
    const int wetEnd = startWet + (covered / 480)*480;
    if (covered < 144000 || int(rendered.size()/2) < delay+int(oracle.size()/2)) return 16;
    for (int t = 0; t < delay+144480; ++t) {
        if (t >= startWet && t < std::min(fade,wetEnd) && t%480 == 0) {
            double energy = 0, target = 0;
            float peak = 0, ceiling = 0;
            for (int i = 0; i < 960; ++i) {
                float w = raw[(t-startWet)*2+i], r = stockAt(t+i/2, i%2);
                if (!std::isfinite(w)) return 17;
                energy += double(w)*w;
                target += double(r)*r;
                peak = std::max(peak, std::abs(w));
                ceiling = std::max(ceiling, std::abs(r));
            }
            gain = std::min({1.f, gain+.02f, peak > 0 ? ceiling/peak : 1.f,
                             energy > 0 ? float(std::sqrt(target/energy)) : 1.f});
        }
        for (int ear = 0; ear < 2; ++ear) {
            float x = rendered[t*2+ear], expected = t < delay ? 0 : oracle[(t-delay)*2+ear];
            if (!std::isfinite(x) || !std::isfinite(expected) || std::abs(x) > .1f) return 12;
            if (t < Bridge::concurrentFrames && x != 0) return 13;
            if (t >= startWet && t < std::min(fade,wetEnd)) {
                float ratio = std::min(1.f, (t-startWet+1)/240.f);
                float w = raw[(t-startWet)*2+ear]*gain;
                if (std::abs(x - (expected + ratio*(w-expected))) > 1e-6f) return 18;
                wetEnergy += double(x)*x;
                ++verified;
            }
            if (fault && t >= fade && t < fade+96) {
                float last = rendered[(fade-1)*2+ear];
                float blend = expected + (last-expected)*((fade+96-t)/96.f);
                if (std::abs(x-blend) > 1e-7f) return 19;
                ++blended;
            }
            if (fault && t >= fade+96) {
                if (std::abs(x-expected) > 1e-7f) return 14;
                ++matches;
            } else if (t < fade && std::abs(x-expected) > 1e-5f) ++changed;
        }
    }
    printf("verified_wet=%d verified_fade=%d wet_energy=%.6f\n", verified, blended, wetEnergy);
    if (verified < (fault ? 48000 : 288000) || wetEnergy < 1e-8 || blended != (fault ? 192 : 0)) return 20;
    printf("endpoint_frames=%d changed=%d verified_stock=%d release_to_stock_frames=%d max_fmq_ms=%.3f\n",
           pos, changed, matches, fault ? fade+96-released : 0, slowest);
    return changed > 48000 && (!fault || matches > 96000) ? 0 : 15;
}

int main(int argc, char** argv) {
    if (argc != 3 || strlen(argv[1]) != 1 || argv[1][0] < '0' || argv[1][0] > '3' ||
        (strcmp(argv[2], "paced") && strcmp(argv[2], "disconnect"))) return 1;
    bool fault = !strcmp(argv[2], "disconnect");
    std::vector<float> raw;
    if (!vendorExpected(12, argv[1][0]-'0', raw)) return 21;
    Session session;
    auto fx = session.connect("vendor");
    IEffect::OpenEffectReturn mq;
    Stream wet;
    if (!fx || !fx->isRemote() || !ok(fx->open(48000,12,&mq), "open") ||
        !ok(fx->setEnabled(true), "enable") || !ok(fx->setProfile(argv[1][0]-'0'), "profile") ||
        !wet.bind(mq, samples, 960) || !ok(fx->start(), "start")) return 2;
    int rc = exercise(wet, session, fault, raw);
    if (!fault && (!ok(fx->stop(), "stop") || !ok(fx->close(), "close"))) return 3;
    fx.reset();
    return session.finish() ? rc : 16;
}
