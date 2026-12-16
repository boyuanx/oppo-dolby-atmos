// RoomLab-only synthetic FMQ client. No AudioTrack, hardware sink or audio capture.
#include <aidl/android/hardware/audio/effect/IFactory.h>
#include <android/binder_manager.h>
#ifdef ROOMLAB_LAYOUTS
#include <aidl/android/hardware/audio/effect/DefaultExtension.h>
#endif
#include <android/log.h>
#include <algorithm>
#include <chrono>
#include <cstdint>
#include <cmath>
#include <cstring>
#include <linux/futex.h>
#include <sys/mman.h>
#include <sys/syscall.h>
#include <pthread.h>
#include <thread>
#include <unistd.h>
#include "level.h"

namespace {
using namespace aidl::android::hardware::audio::effect;
using namespace aidl::android::media::audio::common;
using namespace std::chrono_literals;
constexpr int frames = 960, samples = frames * 12;
#ifdef ROOMLAB_PIPELINE
constexpr int staging = 1;
#else
constexpr int staging = 0;
#endif
#include "../../offline_fmq.h"

struct Control {
    uint64_t prefix = 0, tail = 0, activePrefix = 0, prior = 0, stockDigest = 0;
    float stock[96*2]{};
};

bool play(IEffect& effect, IEffect* insert, int run, Control& reference) {
#ifdef ROOMLAB_REJECT_DIRECT
    // Only the first open negotiates a relay. Compare all 750 payload
    // blocks across the change in queue depth, excluding initial silence.
    const int staging = run == 0 ? 1 : 0;
#endif
    Parameter::Common c;
    c.session = 1;
    c.ioHandle = run == 5 ? 2 : 1;
    c.input.frameCount = frames;
    c.input.base.sampleRate = 48000;
    c.input.base.channelMask = AudioChannelLayout::make<AudioChannelLayout::layoutMask>(0x2d63f);
    c.input.base.format.type = AudioFormatType::PCM;
    c.input.base.format.pcm = PcmType::FLOAT_32_BIT;
    c.output = c.input;
    c.output.base.channelMask = AudioChannelLayout::make<AudioChannelLayout::layoutMask>(3);
    IEffect::OpenEffectReturn mq;
    Stream stream;
    Stream session;
    if (insert) {
        auto config = c;
        config.output = config.input;
        IEffect::OpenEffectReturn queues;
        if (!ok(insert->open(config, std::nullopt, &queues), "insert open") ||
            !session.bind(queues) || !ok(insert->command(CommandId::START), "insert start"))
            return false;
    }
    auto level = Parameter::make<Parameter::specific>(Parameter::Specific::make<
        Parameter::Specific::spatializer>(Spatializer::make<Spatializer::spatializationLevel>(
            Spatialization::Level::MULTICHANNEL)));
    const auto opening = Clock::now();
    if (!ok(effect.open(c, std::nullopt, &mq), "open") ||
        !stream.bind(mq, samples, frames*2)) return false;
#ifdef ROOMLAB_SESSION
    AudioDeviceDescription hp;
#ifdef ROOMLAB_A2DP
    hp.type = AudioDeviceType::OUT_DEVICE;
    hp.connection = "bt-a2dp";
#else
    hp.type = AudioDeviceType::OUT_HEADPHONE;
    hp.connection = "analog";
#endif
    auto device = Parameter::make<Parameter::deviceDescription>(
        std::vector<AudioDeviceDescription>{hp});
    if (!ok(effect.setParameter(device), "device")) return false;
#endif
    if (!ok(effect.setParameter(level), "level") ||
        !ok(effect.command(CommandId::START), "start")) return false;

    auto startup = std::chrono::duration_cast<std::chrono::microseconds>(Clock::now()-opening);
    float block[samples];
    // Only the synthetic transition needs a short in-memory stock reference.
    uint64_t digest = 14695981039346656037ULL, trimmed = digest;
#ifdef ROOMLAB_SESSION
    uint64_t prefix = digest, tail = digest, prior = digest;
    float previous[2]{};
    bool transition = true;
#endif
    auto update = [](uint64_t& value, float sample) {
        uint32_t bits;
        memcpy(&bits, &sample, sizeof(bits));
        value = (value ^ bits) * 1099511628211ULL;
    };
    float peak = 0;
    int peakFrame = -1;
    int late = 0, active = 0;
    long long worst = 0, wake = 0;
#ifdef ROOMLAB_A2DP
    // One impulse per channel every 300 ms. Track both ears and the noise
    // floor immediately before each response, without retaining output PCM.
    float ears[12][2]{}, floor[12]{};
    constexpr int toneStart = 280;
#else
    constexpr int toneStart = 100;
#endif
    auto due = Clock::now() + 20ms;
    for (int n = 0; n < 750+staging; ++n, due += 20ms) {
        if (n < toneStart || n == 750) {
            std::fill_n(block, samples, 0.f);
            if (n == 50) block[0] = .001f;
#ifdef ROOMLAB_A2DP
            if (n >= 100 && n < toneStart && (n-100)%15 == 0)
                block[(n-100)/15] = .001f;
#endif
        } else {
            for (int i = 0; i < samples; ++i)
                block[i] = .0001f * std::sin(2*M_PI*(n*frames+i/12)*(220+20*(i%12))/48000);
        }
        std::this_thread::sleep_until(due);
        auto start = Clock::now();
#ifdef ROOMLAB_SESSION
        if (run == 4 && n == 300 && !ok(effect.setParameter(device), "device update")) return false;
#endif
        if (insert) {
            // Include both queue round trips in the 20 ms budget. The
            // synthetic interruption lasts one block, then Studio resumes.
            // Keep the spatializer input identical to the stock control.
            float last = block[samples-1];
            if (run == 2 && n == 300) block[samples-1] += .00001f;
            if (!(run == 3 && n == 300) && !session.process(block, n)) return false;
            if (run == 2 && n == 300) block[samples-1] = last;
        }
        if (!stream.process(block, n)) {
            auto elapsed = std::chrono::duration_cast<std::chrono::microseconds>(Clock::now()-start);
            __android_log_print(ANDROID_LOG_ERROR, "RoomPace", "failedBlock=%d waitUs=%lld",
                n, (long long)elapsed.count());
            return false;
        }
        auto end = Clock::now();
        auto us = [](Clock::duration t) -> long long {
            return std::chrono::duration_cast<std::chrono::microseconds>(t).count();
        };
        wake = std::max(wake, us(start-due));
        worst = std::max(worst, us(end-due));
        late += end >= due+20ms;
#ifdef ROOMLAB_SESSION
        if (n == 299) std::copy_n(block + frames*2-2, 2, previous);
        if (n == 300) {
            if (run == 0) std::copy_n(block, 96*2, reference.stock);
            if (run >= 2) {
                float expected[96*2];
                fadeToStock(expected, reference.stock, previous, 96);
                transition = std::equal(expected, expected+96*2, block);
            }
        }
#endif
        bool signal = false;
        for (int i = 0; i < frames*2; ++i) {
            if (!std::isfinite(block[i]) || std::abs(block[i]) > .1f) return false;
            if (n < staging) {
                if (block[i] != 0) return false;
                continue;
            }
#ifdef ROOMLAB_SESSION
            // Include the already-prepared reply from the first post-fade sample.
            if (n < 300) update(prefix, block[i]);
            if (n == 299) update(prior, block[i]);
            if (n > 300 || (n == 300 && i >= 96*2)) update(tail, block[i]);
#endif
            update(digest, block[i]);
            update(trimmed, .1f * block[i]);
            if (n >= 50 && n < 100 && std::abs(block[i]) > peak) {
                peak = std::abs(block[i]);
                peakFrame = (n-50)*frames + i/2;
            }
#ifdef ROOMLAB_A2DP
            int offset = n - (100 + staging) + 1;
            if (offset >= 0 && offset < 180) {
                int channel = offset / 15;
                float& value = offset%15 == 0 ? floor[channel] : ears[channel][i%2];
                value = std::max(value, std::abs(block[i]));
            }
#endif
            signal |= block[i] != 0;
        }
        if (n >= toneStart+staging && signal) ++active;
    }
    __android_log_print(ANDROID_LOG_INFO, "RoomPace",
        "blocks=%d activeTones=%d wakeMaxUs=%lld finishMaxUs=%lld late=%d",
        750+staging, active, wake, worst, late);
    __android_log_print(ANDROID_LOG_INFO, "RoomPace",
        "openToStartUs=%lld peakFrame=%d peak=%.9g digest=%016llx trimmed=%016llx",
        (long long)startup.count(), peakFrame, peak, (unsigned long long)digest,
        (unsigned long long)trimmed);
    int innerPeak = peakFrame - staging*frames;
#ifdef ROOMLAB_SESSION
    if (run == 0) {
        reference.prefix = prefix;
        reference.tail = tail;
        reference.prior = prior;
    }
    if (run == 1) reference.activePrefix = prefix;
    bool stockPrefix = prefix == reference.prefix, stockTail = tail == reference.tail;
    bool activePrefix = prior != reference.prior && prefix == reference.activePrefix;
    __android_log_print(ANDROID_LOG_INFO, "RoomPace",
        "trial=%d stockPrefix=%d stockTail=%d activePrefix=%d fadeMatch=%d",
        run, stockPrefix, stockTail, activePrefix, transition);
#ifdef ROOMLAB_EXPECT_STOCK
    // No additional alignment delay or fade when the worker never opened.
    if (!run) reference.stockDigest = digest;
    if (innerPeak != 296 || digest != reference.stockDigest) return false;
#else
    if (run && (!activePrefix || !transition)) return false;
    if (stockPrefix != (run == 0) || stockTail != (run != 1) || innerPeak == 296) return false;
#endif
#endif
#ifdef ROOMLAB_A2DP
    bool complete = true;
    for (int ch = 0; ch < 12; ++ch) {
        if (run <= 1) __android_log_print(ANDROID_LOG_INFO, "RoomPace",
            "channel=%d left=%.7g right=%.7g prior=%.7g", ch, ears[ch][0], ears[ch][1], floor[ch]);
        float left = ears[ch][0], right = ears[ch][1];
        complete &= std::min(left, right) > std::max(1e-9f, 10*floor[ch]);
        // Android 7.1.4 pairs are left then right, except center and LFE.
        if (ch == 2 || ch == 3) complete &= std::max(left, right) < 2*std::min(left, right);
        else complete &= ch%2 == 0 ? left > right : right > left;
    }
    if (!complete) return false;
#endif
    return !late && active >= 750 - toneStart - 2 &&
        (innerPeak == 296 || innerPeak == 1696 || innerPeak == 1920);
}

#ifdef ROOMLAB_LAYOUTS
bool layout(IEffect& effect, int mask) {
    Parameter::Common c;
    c.session = c.ioHandle = 1;
    c.input.frameCount = frames;
    c.input.base.sampleRate = 48000;
    c.input.base.channelMask = AudioChannelLayout::make<AudioChannelLayout::layoutMask>(mask);
    c.input.base.format.type = AudioFormatType::PCM;
    c.input.base.format.pcm = PcmType::FLOAT_32_BIT;
    c.output = c.input;
    c.output.base.channelMask = AudioChannelLayout::make<AudioChannelLayout::layoutMask>(3);
    IEffect::OpenEffectReturn queues;
    Stream stream;
    int channels = __builtin_popcount(mask);
    if (!ok(effect.open(c, std::nullopt, &queues), "layout open") ||
        !stream.bind(queues, frames*channels, frames*2)) return false;
    auto level = Parameter::make<Parameter::specific>(Parameter::Specific::make<
        Parameter::Specific::spatializer>(Spatializer::make<Spatializer::spatializationLevel>(
            channels == 2 ? Spatialization::Level::NONE : Spatialization::Level::MULTICHANNEL)));
    if (!ok(effect.setParameter(level), "layout level")) return false;
    int32_t words[] = {0, 4, 4, 0x100100ba, channels};
    DefaultExtension ext;
    ext.bytes.resize(sizeof(words));
    memcpy(ext.bytes.data(), words, sizeof(words));
    VendorExtension vendor;
    if (vendor.extension.setParcelable(ext) ||
        !ok(effect.setParameter(Parameter::make<Parameter::specific>(
            Parameter::Specific::make<Parameter::Specific::spatializer>(
                Spatializer::make<Spatializer::vendor>(vendor)))), "layout count") ||
        !ok(effect.command(CommandId::START), "layout start")) return false;

    float block[samples];
    uint64_t digest = 14695981039346656037ULL;
    int active = 0;
    for (int n = 0; n < 32; ++n) {
        std::fill_n(block, samples, 0.f);
        if (n >= 4 && n < 4 + channels) block[n-4] = .001f;
        if (!stream.process(block, n)) return false;
        bool signal = false;
        for (int i = 0; i < frames*2; ++i) {
            if (!std::isfinite(block[i]) || std::abs(block[i]) > .1f) return false;
            signal |= block[i] != 0;
            uint32_t bits;
            memcpy(&bits, &block[i], sizeof(bits));
            digest = (digest ^ bits) * 1099511628211ULL;
        }
        active += signal;
    }
    __android_log_print(ANDROID_LOG_INFO, "RoomPace", "layout=%x active=%d digest=%016llx",
                        mask, active, (unsigned long long)digest);
    return ok(effect.command(CommandId::STOP), "layout stop") && active > 0;
}
#endif

void runTrials() {
    std::this_thread::sleep_for(15s);
    const AudioUuid id{0x779c2e03,0xbefa,0x4cd6,0xaa01,{0x41,0xef,0xab,0x51,0xc9,0x31}};
    auto factory = IFactory::fromBinder(ndk::SpAIBinder(
        AServiceManager_checkService("android.hardware.audio.effect.IFactory/default")));
#ifdef ROOMLAB_LAYOUTS
    if (!factory) return;
    for (int mask : {3, 0x3f, 0x63f, 3}) {
        std::shared_ptr<IEffect> effect;
        if (!ok(factory->createEffect(id, &effect), "layout create") || !effect) return;
        bool passed = layout(*effect, mask);
        bool closed = effect->close().isOk();
        bool destroyed = factory->destroyEffect(effect).isOk();
        __android_log_print(ANDROID_LOG_INFO, "RoomPace",
            "mask=%x passed=%d closed=%d destroyed=%d", mask, passed, closed, destroyed);
        if (!closed || !destroyed) return;
    }
    return;
#endif
    Control reference;
#ifdef ROOMLAB_EXPECT_STOCK
    constexpr int first = 0, last = 1;
#elif defined(ROOMLAB_LATE_REPLY)
    constexpr int first = 0, last = 5;
#elif defined(ROOMLAB_SESSION)
    constexpr int first = 0, last = 4; // Delayed stock without the insert.
#else
    constexpr int first = 1, last = 3;
#endif
    for (int run = first; run <= last; ++run) {
        std::shared_ptr<IEffect> effect;
        __android_log_print(ANDROID_LOG_INFO, "RoomPace", "begin=%d", run);
        if (!factory || !ok(factory->createEffect(id, &effect), "create") || !effect) {
            __android_log_print(ANDROID_LOG_ERROR, "RoomPace", "factory unavailable");
            return;
        }
        std::shared_ptr<IEffect> insert;
#ifdef ROOMLAB_SESSION
        const AudioUuid studio{0x779c2e01,0xbefa,0x4cd6,0xaa01,{0x41,0xef,0xab,0x51,0xc9,0x31}};
        if (run && (!ok(factory->createEffect(studio, &insert), "create insert") || !insert)) {
            factory->destroyEffect(effect);
            __android_log_print(ANDROID_LOG_ERROR, "RoomPace", "insert unavailable");
            return;
        }
#endif
        bool passed = play(*effect, insert.get(), run, reference);
        bool cleanup = ok(effect->command(CommandId::STOP), "stop");
        if (insert) {
            bool stopped = insert->command(CommandId::STOP).isOk();
            bool closed = insert->close().isOk();
            bool destroyed = factory->destroyEffect(insert).isOk();
            __android_log_print(ANDROID_LOG_INFO, "RoomPace",
                "insert run=%d stopped=%d closed=%d destroyed=%d", run, stopped, closed, destroyed);
            cleanup &= stopped && closed && destroyed;
        }
        bool closed = effect->close().isOk();
        bool destroyed = factory->destroyEffect(effect).isOk();
        __android_log_print(ANDROID_LOG_INFO, "RoomPace",
            "run=%d timing=%d closed=%d destroyed=%d", run, passed && cleanup, closed, destroyed);
        if (!cleanup || !closed || !destroyed || (run == 0 && !passed)) return;
        std::this_thread::sleep_for(2s);
    }
}
}

void startRoomPace() {
    // The stock room-model loader exceeds Android's default thread stack.
    pthread_attr_t attr;
    if (pthread_attr_init(&attr)) return;
    pthread_t thread;
    if (pthread_attr_setstacksize(&attr, 4 * 1024 * 1024) ||
        pthread_attr_setdetachstate(&attr, PTHREAD_CREATE_DETACHED) ||
        pthread_create(&thread, &attr, [](void*) -> void* {
            runTrials();
            return nullptr;
        }, nullptr)) {
        __android_log_print(ANDROID_LOG_ERROR, "RoomPace", "thread unavailable");
    }
    pthread_attr_destroy(&attr);
}
