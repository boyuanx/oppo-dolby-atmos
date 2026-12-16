#pragma once
#include "../profiles/model.h"
#include <array>
#include "level.h"

#ifdef ROOMLAB_WORKER
#include <aidl/local/audio/ISpatializer.h>
#include <android/binder_manager.h>
using aidl::local::audio::ISpatializer;
#else
#include "../../dap/profile.h"
std::shared_ptr<IEffect> makeReference();
#endif

namespace {
#ifdef ROOMLAB_STOCK_LEVEL
constexpr float stockGain = 1.f;
#ifdef ROOMLAB_VERIFIED
// Process lifetime only. Never change queue depth on a running stream.
std::atomic<bool> vendorRejected{false};
#endif
#else
constexpr float stockGain = ProfileRenderer::trim;
#endif
// RoomLab only. Keep the stock processor running, even during a wet render.
// One 480-frame staging block plus the model response, less the stock peak.
class Alternate {
#ifdef ROOMLAB_NATIVE
#ifdef ROOMLAB_FALLBACK
    // Deprecated bypass-free fallback mode.
    static constexpr int delay = ProfileRenderer::delay;
#else
    static constexpr int delay = 1216;
#endif
#else
    static constexpr int delay = ProfileRenderer::delay;
#endif
    static constexpr int hop = 480, maxShift = hop + delay - 296;
    int shift = maxShift;
    using Clock = std::chrono::steady_clock;
#ifdef ROOMLAB_WORKER
    std::shared_ptr<ISpatializer> worker;
    bool owned = false;
#else
    Effect effect = makeReference();
#endif
    std::unique_ptr<Fmq<IEffect::Status>> status;
    std::unique_ptr<Fmq<float>> input, output;
    EventFlag* event = nullptr;
    std::array<float, hop*12> pending{};
    std::array<float, hop*2> wet{}, dry{};
    std::array<float, maxShift*2> history{};
    int pos = 0, at = 0, fade = 0;
    float last[2]{};
    bool failed = false;
    bool revoked = false;
#ifdef ROOMLAB_SESSION
    bool admitted = false;
    unsigned warmHops = 0;
#ifdef ROOMLAB_PIPELINE
    std::array<float, 4096*2> queuedStock{};
    float delivered[2]{};
    bool returnedWet = false, replaced = false;
#endif
#endif
    unsigned good = 0, changed = 0, blended = 0;
#if defined(ROOMLAB_LOSS) || defined(ROOMLAB_MEASURE)
    // Compare the completed relay buffer to a separately shifted stock block.
    std::array<float, (4096+maxShift)*2> check{};
    uint64_t frames = 0, compared = 0, mismatches = 0;
    uint64_t compareFrom = UINT64_MAX;
#endif

#ifdef ROOMLAB_MEASURE
    // Buffered sessions audit the delivered reply after any substitution.
    // Keep the 480-frame windows continuous across framework calls.
    double returnedEnergy = 0, stockEnergy = 0, totalReturn = 0, totalStock = 0;
    double preparedStockEnergy = 0;
    float returnedPeak = 0, stockLimit = 0;
    uint64_t windows = 0, excess = 0;
    void audit(float result, float stock, uint64_t sample) {
        returnedEnergy += double(result)*result;
        stockEnergy += double(stock)*stock;
        returnedPeak = std::max(returnedPeak, std::abs(result));
        stockLimit = std::max(stockLimit, std::abs(stock));
        if ((sample+1)%(hop*2)) return;
        ++windows;
        excess += !std::isfinite(returnedEnergy) || !std::isfinite(stockEnergy) ||
                  returnedEnergy > stockEnergy*1.000001 || returnedPeak > stockLimit;
        totalReturn += returnedEnergy;
        totalStock += stockEnergy;
        returnedPeak = stockLimit = 0;
        returnedEnergy = stockEnergy = 0;
    }
    // Synthetic AVD only. Check the first 4096 frames from the first nonzero
    // input, across FMQ boundaries. Reject a non-isolated or silent pulse.
    int pulseAge = -1, stockPeak = -1, relayPeak = -1;
    float stockMax = 0, relayMax = 0, rawMax = 0;
    int rawPeak = -1;
    float inputPeak = 0;
    double pulseStock = 0, pulseRaw = 0, pulseLimited = 0;
    bool pulseFailed = false;
    struct Silence {
        double sum = 0, squares = 0;
        float peak = 0;
        void add(float v) {
            sum += v;
            squares += double(v)*v;
            peak = std::max(peak, std::abs(v));
        }
    };
    Silence quietStock, quietRaw, quietLimited;
    int quietFrames = 0;
    bool ended = false;
    std::array<float, hop*2> raw{};
    unsigned nonzero = 0;
    void measure(const float* src, const float* stock, const float* result) {
        if (pulseAge >= 4096) {
            // Measure only uninterrupted silence starting a second after the
            // pulse. Compare the same source interval on all three paths.
            if (ended || nonzero != 1 || failed ||
                std::any_of(src, src+12, [](float v) { return v != 0; })) {
                ended = true;
                return;
            }
            if (pulseAge++ >= 48000+shift) {
                ++quietFrames;
                for (int ear = 0; ear < 2; ++ear) {
                    quietStock.add(dry[pos*2+ear]);
                    quietRaw.add(raw[pos*2+ear]);
                    quietLimited.add(result[ear]);
                }
            }
            return;
        }
        for (int ch = 0; ch < 12; ++ch) {
            if (src[ch] == 0) continue;
            ++nonzero;
            if (pulseAge < 0 && ch == 0) {
                pulseAge = 0;
                inputPeak = std::abs(src[ch]);
            }
        }
        if (pulseAge < 0) return;
        pulseFailed |= failed;
#ifdef ROOMLAB_SESSION
        // Delayed stock can peak at exactly the same offset as the worker.
        // Require a settled worker throughout the marker observation.
        pulseFailed |= !admitted || revoked || good < warmHops ||
                       (good == warmHops && pos < 96);
#endif
        for (int ear = 0; ear < 2; ++ear) {
            // Use the same source interval for stock and delayed returns.
            if (pulseAge < 4096-shift) pulseStock += double(stock[ear])*stock[ear];
            if (pulseAge >= shift && !failed) {
                float sample = raw[pos*2+ear];
                pulseRaw += double(sample)*sample;
                pulseLimited += double(result[ear])*result[ear];
            }
            if (!failed && std::abs(raw[pos*2+ear]) > rawMax) {
                rawMax = std::abs(raw[pos*2+ear]);
                rawPeak = pulseAge;
            }
            if (std::abs(stock[ear]) > stockMax) {
                stockMax = std::abs(stock[ear]);
                stockPeak = pulseAge;
            }
            if (std::abs(result[ear]) > relayMax) {
                relayMax = std::abs(result[ear]);
                relayPeak = pulseAge;
            }
        }
        ++pulseAge;
    }
#endif

#ifdef ROOMLAB_LATE_REPLY
    bool delayReply = false;
#endif
    const char* failure = nullptr;
    long long marginUs = 0;
    bool exchange(Clock::time_point deadline) {
        auto reject = [&](const char* reason) {
            failure = reason;
            marginUs = std::chrono::duration_cast<std::chrono::microseconds>(
                deadline - Clock::now()).count();
            return false;
        };
        if (Clock::now() >= deadline) return reject("before-write");
        if (!input->write(pending.data(), pending.size())) return reject("input");
        if (event->wake(Port::ready)) return reject("wake");
        IEffect::Status reply{};
        auto ns = std::chrono::duration_cast<std::chrono::nanoseconds>(deadline - Clock::now()).count();
        if (ns <= 0) return reject("before-wait");
        if (!status->readBlocking(&reply, 1, ns)) return reject("status-wait");
        if (reply.status || reply.fmqConsumed != hop*12 || reply.fmqProduced != hop*2)
            return reject("status");
        if (!output->read(wet.data(), wet.size())) return reject("output");
#ifdef ROOMLAB_LATE_REPLY
        // Simulate a descheduled consumer after the final hop of input 298.
        if (delayReply && good == 595) std::this_thread::sleep_until(deadline);
#endif
        if (Clock::now() >= deadline) return reject("late-reply");
#ifdef ROOMLAB_MEASURE
        raw = wet;
#endif
        return limitToStock(wet.data(), dry.data(), hop*2) || reject("level");
    }
  public:
    bool start(Parameter::Common c, const ndk::SpAIBinder& owner = {}) {
        // RoomLab front-left impulse peaks. The larger stock transaction
        // incurs an additional 480 frames before the direct response.
        if (c.input.frameCount != 960 && c.input.frameCount != 4096) return false;
        shift = hop + delay - (c.input.frameCount == 960 ? 296 : 776);
#ifdef ROOMLAB_LATE_REPLY
        delayReply = c.ioHandle == 2 && c.input.frameCount == 960;
#endif
        c.session = 1;
        c.input.frameCount = c.output.frameCount = hop;
        IEffect::OpenEffectReturn mq;
#ifdef ROOMLAB_WORKER
        worker = ISpatializer::fromBinder(ndk::SpAIBinder(
            AServiceManager_checkService("local.audio.ISpatializer/roomlab")));
        if (!worker) return false;
        auto opened = worker->openOwned(48000, 12, owner, &mq);
        if (!opened.isOk()) {
#if defined(ROOMLAB_VERIFIED) && defined(ROOMLAB_STOCK_LEVEL)
            if (opened.getExceptionCode() == EX_SERVICE_SPECIFIC &&
                opened.getServiceSpecificError() == ISpatializer::INCOMPATIBLE_PLATFORM)
                vendorRejected = true;
#endif
            return false;
        }
        owned = true;
        if (!worker->setEnabled(true).isOk() ||
            !worker->setProfile(2).isOk() || !worker->start().isOk()) return false;
#else
        if (!effect || !effect->open(c, std::nullopt, &mq).isOk() ||
            !effect->setParameter(Parameter::make<Parameter::specific>(
                Parameter::Specific::make<Parameter::Specific::spatializer>(
                    Spatializer::make<Spatializer::spatializationLevel>(
                        Spatialization::Level::MULTICHANNEL)))).isOk() ||
            !requestProfile(*effect, 2).isOk()) return false;
        if (!effect->command(CommandId::START).isOk()) return false;
#endif
        status = std::make_unique<Fmq<IEffect::Status>>(mq.statusMQ, false);
        input = std::make_unique<Fmq<float>>(mq.inputDataMQ, false);
        output = std::make_unique<Fmq<float>>(mq.outputDataMQ, false);
        return status->isValid() && input->isValid() && output->isValid() &&
            status->getEventFlagWord() &&
            !EventFlag::createEventFlag(status->getEventFlagWord(), &event) &&
            exchange(Clock::now() + std::chrono::milliseconds(100));
    }
    void revoke() {
#if !defined(ROOMLAB_SESSION) || !defined(ROOMLAB_PIPELINE)
        if (failed) return;
#endif
        if (revoked) return;
        revoked = true;
#if defined(ROOMLAB_SESSION) && defined(ROOMLAB_PIPELINE)
        // Do not finish a partial wet hop after the output has changed.
        if (admitted && !failed) {
            failed = true;
            compareFrom = frames;
        }
#endif
        __android_log_print(ANDROID_LOG_INFO, "RoomLabFx", "route revoked hops=%u", good);
    }
#ifdef ROOMLAB_SESSION
#ifdef ROOMLAB_PIPELINE
    void beforeReply(float* out, int n) {
        // The previous input has already been rendered. A route change or
        // lost insert can invalidate it before the client collects it.
        if (revoked && admitted && !replaced) {
            std::copy_n(queuedStock.data(), n*2, out);
            if (returnedWet) {
                fadeToStock(out, queuedStock.data(), delivered, 96);
                limitSplit(out, queuedStock.data(), 96, hop - int((frames-n)%hop));
                blended = 96;
            }
            fade = 0;
            replaced = true;
        }
        std::copy_n(out + n*2-2, 2, delivered);
        // Exclude the startup silence and any uncollected final block.
        if (frames >= uint64_t(n)) {
            for (int j = 0; j < n*2; ++j)
                audit(out[j], queuedStock[j], (frames-n)*2+j);
        }
        // A hop completed at the very end of a block has not played yet.
        returnedWet = admitted && !failed && (good > warmHops || (good == warmHops && pos > 0));
    }
#endif
    void session(bool match) {
        if (admitted && !match) revoke();
        if (!admitted && !revoked && match) {
            // Do not count leading padding in the first hop as source audio.
            warmHops = (pos + hop + delay + hop - 1) / hop;
            admitted = true;
        }
    }
#endif
    void mix(const float* in, float* out, int n, Clock::time_point deadline) {
#if defined(ROOMLAB_LOSS) || defined(ROOMLAB_MEASURE)
        std::copy_n(out, n*2, check.data()+shift*2);
#endif
        for (int i = 0; i < n; ++i) {
            for (int ear = 0; ear < 2; ++ear) {
                int k = pos*2 + ear;
                float stock = history[at*2+ear];
#if defined(ROOMLAB_SESSION) && defined(ROOMLAB_PIPELINE)
                queuedStock[2*i+ear] = stock;
#endif
                history[at*2+ear] = out[i*2+ear]*stockGain;
                float v = failed ? stock : wet[k];
#ifdef ROOMLAB_SESSION
                if (!admitted || good < warmHops) v = stock;
#endif
                if (fade) v = wet[(96-fade)*2+ear];
                if (!failed) {
                    last[ear] = v;
                    changed += v != stock;
                }
#ifdef ROOMLAB_MEASURE
                preparedStockEnergy += double(stock)*stock;
#endif
                out[i*2+ear] = v;
            }
#ifdef ROOMLAB_MEASURE
            measure(in+i*12, check.data()+2*(shift+i), out+i*2);
#endif
            if (fade) { --fade; ++blended; }
            at = (at+1)%shift;
            if (failed) continue;
#ifdef ROOMLAB_SESSION
            // Preserve the delayed stock clock. The first partial hop has
            // silent padding and never contains pre-admission input.
            if (!admitted) {
                pos = (pos+1)%hop;
                continue;
            }
#endif
            if (!revoked) std::copy_n(in + i*12, 12, pending.data()+pos*12);
            if (++pos == hop) {
                pos = 0;
                // The next full stock block already exists in delayed history.
                for (int j = 0; j < hop*2; ++j) dry[j] = history[(at*2+j)%(shift*2)];
                if (!revoked && exchange(deadline)) {
                    ++good;
#ifdef ROOMLAB_SESSION
                    if (good == warmHops) {
                        for (int k = 0; k < 96*2; ++k)
                            wet[k] = dry[k] + (wet[k]-dry[k])*(float(k/2)/96);
                        if (!limitToStock(wet.data(), dry.data(), hop*2)) wet = dry;
                    }
#endif
                } else {
                    failed = true;
                    fade = 96;
#ifdef ROOMLAB_SESSION
                    if (good < warmHops) fade = 0;
#endif
                    if (fade) fadeToStock(wet.data(), dry.data(), last, fade);
#if defined(ROOMLAB_LOSS) || defined(ROOMLAB_MEASURE)
                    compareFrom = frames+i+1+fade;
#endif
                }
#if defined(ROOMLAB_SESSION) && defined(ROOMLAB_PIPELINE)
                limitSplit(wet.data(), dry.data(), failed ? fade : hop, n-i-1);
#endif
            }
        }
#if defined(ROOMLAB_LOSS) || defined(ROOMLAB_MEASURE)
        for (int j = 0; j < n*2; ++j) {
#if defined(ROOMLAB_MEASURE) && !(defined(ROOMLAB_SESSION) && defined(ROOMLAB_PIPELINE))
            audit(out[j], check[j]*stockGain, frames*2+j);
#endif
#ifdef ROOMLAB_SESSION
            if (admitted && frames+j/2 < compareFrom) continue;
#else
            if (frames+j/2 < compareFrom) continue;
#endif
            ++compared;
            mismatches += out[j] != check[j]*stockGain;
        }
        frames += n;
        memmove(check.data(), check.data()+n*2, shift*2*sizeof(float));
#endif
    }
    ~Alternate() {
#ifdef ROOMLAB_MEASURE
        if (failure) __android_log_print(ANDROID_LOG_INFO, "RoomLabFx",
            "exchange failed=%s hops=%u marginUs=%lld", failure, good, marginUs);
        __android_log_print(ANDROID_LOG_INFO, "RoomLabFx",
#if defined(ROOMLAB_SESSION) && defined(ROOMLAB_PIPELINE)
            "delivered level gain=%.1f windows=%llu excess=%llu energyRatio=%.6f",
#else
            "prepared level gain=%.1f windows=%llu excess=%llu energyRatio=%.6f",
#endif
            stockGain, (unsigned long long)windows, (unsigned long long)excess,
            totalStock > 0 ? totalReturn/totalStock : -1.);
        bool valid = nonzero == 1 && pulseAge >= 4096 && !pulseFailed &&
            rawPeak >= 0 && stockPeak >= 0 && relayPeak >= 0;
        if (valid) __android_log_print(ANDROID_LOG_INFO, "RoomLabFx",
            "marker input=%.8g stock=%.8g raw=%.8g limited=%.8g rawToStock=%.8g kept=%.8g",
            inputPeak, stockMax, rawMax, relayMax,
            pulseStock > 0 ? pulseRaw/pulseStock : -1.,
            pulseRaw > 0 ? pulseLimited/pulseRaw : -1.);
        if (valid && quietFrames) {
            double count = quietFrames*2.;
            __android_log_print(ANDROID_LOG_INFO, "RoomLabFx",
                "silence frames=%d stockRms=%.8g stockMean=%.8g stockPeak=%.8g rawRms=%.8g limitedRms=%.8g",
                quietFrames, std::sqrt(quietStock.squares/count), quietStock.sum/count, quietStock.peak,
                std::sqrt(quietRaw.squares/count), std::sqrt(quietLimited.squares/count));
            // Match the denominator to the same prepared frames, including
            // the last partial window omitted from the 10 ms limit audit.
            double allStock = preparedStockEnergy;
            if (allStock > 0) __android_log_print(ANDROID_LOG_INFO, "RoomLabFx",
                "stock fractions lateSilence=%.8g lateMean=%.8g",
                quietStock.squares/allStock, quietStock.sum*quietStock.sum/(count*allStock));
        }
        __android_log_print(ANDROID_LOG_INFO, "RoomLabFx",
            "pulse valid=%d stockPeak=%d relayPeak=%d rawPeak=%d",
            valid, stockPeak, relayPeak, rawPeak);
#endif
#ifdef ROOMLAB_WORKER
        if (owned) {
            worker->stop();
            worker->close();
        }
#else
        if (effect) {
            effect->command(CommandId::STOP);
            effect->close();
        }
#endif
        if (event) EventFlag::deleteEventFlag(&event);
        __android_log_print(ANDROID_LOG_INFO, "RoomLabFx",
            "model hops=%u changed=%u failed=%d fadeFrames=%u",
            good, changed, failed, blended);
#if defined(ROOMLAB_LOSS) || defined(ROOMLAB_MEASURE)
        // Session trials also compare the stock prefix before admission.
        // Count post-fade samples separately so a prefix cannot prove recovery.
        uint64_t recovered = frames > compareFrom ? (frames-compareFrom)*2 : 0;
        __android_log_print(ANDROID_LOG_INFO, "RoomLabFx",
                            "compared=%llu mismatches=%llu postFade=%llu",
                            (unsigned long long)compared, (unsigned long long)mismatches,
                            (unsigned long long)recovered);
#endif
    }
};
}
