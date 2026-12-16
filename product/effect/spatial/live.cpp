// Synthetic playback harness. Phone timing tests send silence to AAudio.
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
constexpr int returnDelay = 317; // Synthetic second renderer, intentionally off the block boundary.
#include "../offline_fmq.h"
#include "session.h"
#include "bridge.h"
#include "playback.h"

#include "stimulus.h"
#include "stock_effect.h"
#include "stock_ring.h"

#include "expected.h"

struct Source {
    Bridge& bridge;
    const int nc;
    const bool profiled;
    const bool vendor;
    const int profileDelay;
    const float profileTrim;
    const bool parallel;
    const bool limited;
    double blockEnergy = 0, returnEnergy = 0, totalEnergy = 0, totalStock = 0;
    float blockPeak = 0, returnPeak = 0;
    int checkedBlocks = 0, lateFrames = 0, excessBlocks = 0, dryErrors = 0;
    int minSlack = 144480;
    std::vector<float> expected{};
    std::vector<float> stock{};
    std::unique_ptr<StockRing> ring{};
    std::atomic<bool> stockFailed{false};
    int verifiedWet = 0;
    float stockAt(int frame, int ear) const {
        return frame >= 0 && frame < int(stock.size()/2) ? stock[frame*2+ear] : 0.f;
    }
    int position = 0;
    float peak = 0;
    bool exact = true;
    int firstDry = -1;
    int verifiedDry = 0;
    std::array<float, 480 * 12> input{};
    std::array<float, 960> stereo{};
    std::atomic<int> progress{0};
    std::atomic<bool> primed{false};
    int burst = 0, previous = 0, steadyBurst = 0;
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
            if (ring) {
                n = std::min(n, 480-position%480);
                const int total = int(stock.size()/2);
                const int copied = std::min(n, total-position);
                if (copied > 0 && !ring->push(input.data(), copied)) stockFailed = true;
                if (position%480 == 0) {
                    const int first = position-bridge.latency()-profileDelay+stockDelay;
                    const int begin = std::max(first, 0);
                    const int length = std::min(first+480, total) - begin;
                    if (first >= 0 && first+480 <= total)
                        minSlack = std::min(minSlack, int(ring->ready())-first-480);
                    if (length > 0 && !ring->read(begin, stereo.data()+(begin-first)*2, length)) {
                        lateFrames += length;
                        stockFailed = true;
                    }
                    if (!bridge.supplyAligned(stereo.data())) exact = false;
                    stereo.fill(0);
                }
                if (stockFailed) {
                    exact = false;
                    bridge.process(input.data(), output, n, nullptr);
                }
            } else if (parallel) {
                for (int i = 0; i < n; ++i)
                    for (int ear = 0; ear < 2; ++ear)
                        stereo[i*2+ear] = stock.empty() ? -syntheticSample(position+i-returnDelay, ear)
                                                       : stockAt(position+i, ear);
            }
            if (!stockFailed) bridge.process(input.data(), output, n, parallel ? stereo.data() : nullptr);
            if (bridge.fallback && firstDry < 0) firstDry = (bridge.processed * 480) + bridge.latency();
            for (int i = 0; i < 2*n; ++i) {
                peak = std::max(peak, std::abs(output[i]));
                int t = position + i/2, ear = i%2;
                auto in = [&](int ch) { return syntheticSample(t-bridge.latency()-(profiled ? profileDelay : 0), ch); };
                if (!std::isfinite(output[i]) || std::abs(output[i]) > (vendor ? 1.f : .01f)) {
                    exact = false;
                    output[i] = 0;
                }
                int remote = t-bridge.latency();
                if (limited && remote >= 0 && (firstDry < 0 || t < firstDry)) {
                    float ref = stockAt(remote-profileDelay+stockDelay, ear);
                    blockEnergy += double(output[i])*output[i];
                    returnEnergy += double(ref)*ref;
                    blockPeak = std::max(blockPeak, std::abs(output[i]));
                    returnPeak = std::max(returnPeak, std::abs(ref));
                    if (remote%480 == 479 && ear == 1) {
                        if (blockEnergy > returnEnergy * 1.00001 + 1e-12 ||
                            blockPeak > returnPeak + 1e-7f) ++excessBlocks;
                        totalEnergy += blockEnergy;
                        totalStock += returnEnergy;
                        ++checkedBlocks;
                        blockPeak = returnPeak = 0;
                        blockEnergy = returnEnergy = 0;
                    }
                }
                if (profiled && remote >= profileDelay && remote < 144000+profileDelay && (firstDry < 0 || t < firstDry)) {
                    if (!limited && std::abs(expected[remote*2+ear]-output[i]) > .0000001f) exact = false;
                    ++verifiedWet;
                }
                if (!profiled && nc == 2 && output[i] != in(ear)) exact = false;
                if (firstDry >= 0 && t >= firstDry + 96 && t < 144000 + bridge.latency() + (profiled ? profileDelay : 0)) {
                    float dry = nc == 2 ? in(ear) : .30f*in(ear) + .09f*in(2) + .03f*in(3)
                        + .16f*(in(4+ear)+in(6+ear)) + .12f*in(8+ear) + .10f*in(10+ear);
                    if (parallel) dry = stock.empty() ? -in(ear) :
                        stockAt(t-bridge.latency()-profileDelay+stockDelay, ear);
                    if (profiled) dry *= profileTrim;
                    if (std::abs(output[i] - dry) > .0000001f) ++dryErrors;
                    ++verifiedDry;
                }
            }
            output += n*2;
            position += n;
            count -= n;
        }
        progress.store(position);
    }
    // Keep the measured signal out of the sink even if Android reroutes it.
    std::array<float, 480 * 2> scratch{};
    static void silentCallback(void* cookie, float* output, int count) {
        auto& src = *static_cast<Source*>(cookie);
        std::fill_n(output, count * 2, 0.f);
        callback(cookie, src.scratch.data(), count);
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
        if (src.position >= 48000) src.steadyBurst = std::max(src.steadyBurst, src.previous);
        src.render(output, count);
    }
};

// Consume only blocks already submitted by the source callback. The
// saved response is used only as a test oracle. Never wait in the callback.
struct StockPump {
    Source& src;
    std::atomic<bool> stop{false}, started{false};
    std::atomic<int> result{-1};
    StockThread thread;

    explicit StockPump(Source& source) : src(source) {}
    ~StockPump() {
        stop = true;
        thread.join();
    }
    bool start() {
        src.ring = std::make_unique<StockRing>();
        if (!thread.start([this] {
            result = withStock([&](Stream& stock) {
                started = true;
                for (int t = 0; t < int(src.stock.size()/2); t += 480) {
                    StockRing::Block* block;
                    while (!(block = src.ring->pending())) {
                        if (stop || src.stockFailed) return 1;
                        usleep(250);
                    }
                    if (!stock.process(block->data(), t/480)) return 2;
                    if (memcmp(block->data(), src.stock.data()+t*2, 960*sizeof(float))) return 3;
                    src.ring->publish();
                }
                return 0;
            });
        })) return false;
        auto limit = Clock::now()+std::chrono::seconds(3);
        while (!started && result == -1 && Clock::now() < limit)
            usleep(1000);
        return started;
    }
    bool finish() {
        thread.join();
        printf("concurrent_stock_frames=%d result=%d\n", int(src.ring->ready()), result.load());
        return result == 0;
    }
};

int main(int argc, char** argv) {
    if (argc != 3 && argc != 4) return 2;
    if (argc == 4 && (strlen(argv[3]) != 1 || *argv[3] < '0' || *argv[3] > '3')) return 2;
    const bool profiled = argc == 4;
    int nc = !strcmp(argv[1], "stereo") ? 2 : !strcmp(argv[1], "multichannel") ? 12 : 0;
    bool liveFault = !strcmp(argv[2], "aaudio-disconnect");
    const bool silent = !strcmp(argv[2], "aaudio-silent");
    bool playback = silent || liveFault || !strcmp(argv[2], "aaudio");
    bool fault = liveFault || !strcmp(argv[2], "disconnect");
    if (!nc || (!playback && !fault && strcmp(argv[2], "paced"))) return 2;
    const char* backend = getenv("SPATIAL_BACKEND");
    if (backend && strcmp(backend, "reference") && strcmp(backend, "vendor")) return 2;
    const bool vendor = backend && !strcmp(backend, "vendor");
    const char* second = getenv("SPATIAL_PARALLEL");
    const bool dual = second && !strcmp(second, "dual");
    const bool limited = dual || (second && !strcmp(second, "limited"));
    const bool replay = limited || (second && !strcmp(second, "stock"));
    if (replay && (!vendor || nc != 12)) return 2;
    const bool parallel = replay || (second && !strcmp(second, "1"));
    const int returnFrames = replay ? stockDelay : parallel ? returnDelay : 0;
    if (parallel && !profiled) return 2;
    if (vendor && !profiled) return 2;
    const int profileDelay = vendor ? vendorDelay : ProfileRenderer::delay;
    const float profileTrim = vendor ? vendorProfileTrim : ProfileRenderer::trim;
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
        Playback sink;
        const char* compact = getenv("SPATIAL_TWO_BURSTS");
        const bool twoBursts = compact && !strcmp(compact, "1");
        if (playback && !sink.open(twoBursts)) return 4;
        const int delayFrames = playback ? Bridge::playbackDelay(sink.burstFrames(), sink.bufferFrames())
                                   : Bridge::delayFrames;
        if (!delayFrames || (dual && delayFrames > Bridge::concurrentFrames)) {
            fprintf(stderr, "Unsupported AAudio burst=%d buffer=%d dual=%d\n",
                    sink.burstFrames(), sink.bufferFrames(), dual);
            return 4;
        }
        Bridge bridge(stream, nc, profiled, profileDelay, profileTrim, returnFrames, limited, dual,
                      dual ? Bridge::delayFrames : delayFrames);
        const int end = 144000 + bridge.latency() + (profiled ? profileDelay : 0);
        Source source{bridge, nc, profiled, vendor, profileDelay, profileTrim, parallel, limited};
        if (parallel) printf("parallel_return_delay=%d\n", returnFrames);
        if (replay) {
            FILE* f = fopen("stock.f32", "rb");
            if (!f) return 11;
            source.stock.resize(2 * expectedFrames(stockDelay));
            auto& data = source.stock;
            bool valid = fread(data.data(), sizeof(float), data.size(), f) == data.size() &&
                         fgetc(f) == EOF && !ferror(f);
            fclose(f);
            if (!valid || !std::all_of(data.begin(), data.end(), [](float x) {
                    return std::isfinite(x) && std::abs(x) <= .1f;
                })) return 11;
            double wetEnergy = 0, stockEnergy = 0;
            for (int i = 0; i < 144000*2; ++i) {
                float x = data[i+stockDelay*2], y = expected[i+vendorDelay*2];
                if (!std::isfinite(y)) return 11;
                wetEnergy += y*y;
                stockEnergy += x*x;
            }
            if (stockEnergy <= 0 || wetEnergy <= 0) return 11;
            printf("vendor_minus_stock_db=%.3f\n", 10*std::log10(wetEnergy/stockEnergy));
        }
        if (profiled && vendor) source.expected = std::move(expected);
        else if (profiled) source.prepare(*argv[3]-'0');
        StockPump pump(source);
        if (dual && !pump.start()) return 13;
        int xruns = -1, injected = -1;
        if (playback) {
            std::vector<double> queue;
            queue.reserve(800);
            if (!sink.start(&source, silent ? Source::silentCallback : Source::callback)) return 4;
            const int buffer = sink.bufferFrames(), burst = sink.burstFrames();
            printf("buffer_frames=%d burst_frames=%d silent=%d\n", buffer, burst, silent);
            // The sink can request its entire hardware buffer before the first clock tick.
            usleep(150000);
            source.primed = true;
            auto limit = Clock::now() + std::chrono::seconds(8);
            while (source.progress.load() < end && sink.healthy() && Clock::now() < limit) {
                double ms;
                if (source.progress.load() >= 24000 && sink.queueMillis(ms)) queue.push_back(ms);
                if (liveFault && injected < 0 && source.progress.load() >= 38400) {
                    if (bridge.needsReconnect()) {
                        sink.stop();
                        fprintf(stderr, "Early fallback before requested exit: progress=%d burst=%d late=%d\n",
                                source.position, source.burst, source.lateFrames);
                        return 9;
                    }
                    injected = source.progress.load();
                    session.releaseWorker();
                }
                usleep(10000);
            }
            xruns = sink.xruns();
            if (!sink.stop() || source.position < end) return 5;
            std::sort(queue.begin(), queue.end());
            printf("delay_frames=%d steady_burst=%d queue_samples=%zu", end - 144000, source.steadyBurst, queue.size());
            if (!queue.empty())
                printf(" queue_p50_ms=%.2f queue_p95_ms=%.2f", queue[queue.size()/2],
                       queue[queue.size()*95/100]);
            printf("\n");
            if (twoBursts && (buffer != 2 * burst || queue.size() < 100)) {
                fprintf(stderr, "Inconclusive two-burst timing experiment\n");
                return 10;
            }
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
        if (dual && !pump.finish()) return 14;
        if (source.lateFrames || source.excessBlocks || source.dryErrors) source.exact = false;
        if (dual) printf("stock_slack_frames=%d late_frames=%d excess_blocks=%d dry_errors=%d\n",
                         source.minSlack, source.lateFrames, source.excessBlocks, source.dryErrors);
        if (fault) {
            const int fade = profiled || nc == 12 ? 96 : 0;
            printf("release_request_frame=%d fade_start_frame=%d fully_dry_frame=%d transition_frames=%d\n",
                   injected, source.firstDry, source.firstDry + fade, source.firstDry + fade - injected);
        }
        if (limited) {
            if (!source.checkedBlocks || source.totalEnergy <= 0 || source.totalStock <= 0) return 12;
            printf("limited_blocks=%d limited_minus_stock_db=%.3f\n", source.checkedBlocks,
                   10*std::log10(source.totalEnergy/source.totalStock));
        }
        printf("channels=%d frames=%d remote=%u fallback=%u peak=%.7f %s=%d xruns=%d burst=%d dry_samples=%d wet_samples=%d\n",
               nc, source.position, bridge.processed, bridge.fallback, source.peak, limited ? "bounds_ok" : "exact", source.exact, xruns, source.burst, source.verifiedDry, source.verifiedWet);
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
