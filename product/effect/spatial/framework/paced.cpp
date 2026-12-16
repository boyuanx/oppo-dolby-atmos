// RoomLab-only synthetic FMQ client. No AudioTrack, hardware sink or audio capture.
#include <aidl/android/hardware/audio/effect/IFactory.h>
#include <android/binder_manager.h>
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

bool play(IEffect& effect) {
    Parameter::Common c;
    c.session = 1;
    c.ioHandle = 1;
    c.input.frameCount = frames;
    c.input.base.sampleRate = 48000;
    c.input.base.channelMask = AudioChannelLayout::make<AudioChannelLayout::layoutMask>(0x2d63f);
    c.input.base.format.type = AudioFormatType::PCM;
    c.input.base.format.pcm = PcmType::FLOAT_32_BIT;
    c.output = c.input;
    c.output.base.channelMask = AudioChannelLayout::make<AudioChannelLayout::layoutMask>(3);
    IEffect::OpenEffectReturn mq;
    Stream stream;
    auto level = Parameter::make<Parameter::specific>(Parameter::Specific::make<
        Parameter::Specific::spatializer>(Spatializer::make<Spatializer::spatializationLevel>(
            Spatialization::Level::MULTICHANNEL)));
    const auto opening = Clock::now();
    if (!ok(effect.open(c, std::nullopt, &mq), "open") ||
        !stream.bind(mq, samples, frames*2) || !ok(effect.setParameter(level), "level") ||
        !ok(effect.command(CommandId::START), "start")) return false;

    auto startup = std::chrono::duration_cast<std::chrono::microseconds>(Clock::now()-opening);
    float block[samples];
    // Compare separate stock and missing-worker images without storing any PCM.
    uint64_t digest = 14695981039346656037ULL, trimmed = digest;
    auto update = [](uint64_t& value, float sample) {
        uint32_t bits;
        memcpy(&bits, &sample, sizeof(bits));
        value = (value ^ bits) * 1099511628211ULL;
    };
    float peak = 0;
    int peakFrame = -1;
    int late = 0, active = 0;
    long long worst = 0, wake = 0;
    auto due = Clock::now() + 20ms;
    for (int n = 0; n < 750+staging; ++n, due += 20ms) {
        if (n < 100 || n == 750) {
            std::fill_n(block, samples, 0.f);
            if (n == 50) block[0] = .001f;
        } else {
            for (int i = 0; i < samples; ++i)
                block[i] = .0001f * std::sin(2*M_PI*(n*frames+i/12)*(220+20*(i%12))/48000);
        }
        std::this_thread::sleep_until(due);
        auto start = Clock::now();
        if (!stream.process(block, n)) {
            auto elapsed = std::chrono::duration_cast<std::chrono::microseconds>(Clock::now()-start);
            __android_log_print(ANDROID_LOG_ERROR, "RoomPace", "failedBlock=%d waitUs=%lld",
                n, (long long)elapsed.count());
            effect.command(CommandId::STOP);
            return false;
        }
        auto end = Clock::now();
        auto us = [](Clock::duration t) -> long long {
            return std::chrono::duration_cast<std::chrono::microseconds>(t).count();
        };
        wake = std::max(wake, us(start-due));
        worst = std::max(worst, us(end-due));
        late += end >= due+20ms;
        bool signal = false;
        for (int i = 0; i < frames*2; ++i) {
            if (!std::isfinite(block[i]) || std::abs(block[i]) > .1f) return false;
            if (n < staging) {
                if (block[i] != 0) return false;
                continue;
            }
            update(digest, block[i]);
            update(trimmed, .1f * block[i]);
            if (n >= 50 && n < 100 && std::abs(block[i]) > peak) {
                peak = std::abs(block[i]);
                peakFrame = (n-50)*frames + i/2;
            }
            signal |= block[i] != 0;
        }
        if (n >= 100+staging && signal) ++active;
    }
    __android_log_print(ANDROID_LOG_INFO, "RoomPace",
        "blocks=%d activeTones=%d wakeMaxUs=%lld finishMaxUs=%lld late=%d",
        750+staging, active, wake, worst, late);
    __android_log_print(ANDROID_LOG_INFO, "RoomPace",
        "openToStartUs=%lld peakFrame=%d peak=%.9g digest=%016llx trimmed=%016llx",
        (long long)startup.count(), peakFrame, peak, (unsigned long long)digest,
        (unsigned long long)trimmed);
    int innerPeak = peakFrame - staging*frames;
    return ok(effect.command(CommandId::STOP), "stop") && !late && active >= 648 &&
        (innerPeak == 296 || innerPeak == 1696 || innerPeak == 1920);
}

void runTrials() {
    std::this_thread::sleep_for(15s);
    const AudioUuid id{0x779c2e03,0xbefa,0x4cd6,0xaa01,{0x41,0xef,0xab,0x51,0xc9,0x31}};
    auto factory = IFactory::fromBinder(ndk::SpAIBinder(
        AServiceManager_checkService("android.hardware.audio.effect.IFactory/default")));
    for (int run = 1; run <= 3; ++run) {
        std::shared_ptr<IEffect> effect;
        __android_log_print(ANDROID_LOG_INFO, "RoomPace", "begin=%d", run);
        if (!factory || !ok(factory->createEffect(id, &effect), "create") || !effect) {
            __android_log_print(ANDROID_LOG_ERROR, "RoomPace", "factory unavailable");
            return;
        }
        bool passed = play(*effect);
        bool closed = effect->close().isOk();
        bool destroyed = factory->destroyEffect(effect).isOk();
        __android_log_print(ANDROID_LOG_INFO, "RoomPace",
            "run=%d timing=%d closed=%d destroyed=%d", run, passed, closed, destroyed);
        if (!closed || !destroyed) return;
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
