#pragma once
#include "../profiles/model.h"
#include <array>

#ifdef ROOMLAB_WORKER
#include <aidl/local/audio/ISpatializer.h>
#include <android/binder_manager.h>
using aidl::local::audio::ISpatializer;
#else
#include "../../dap/profile.h"
std::shared_ptr<IEffect> makeReference();
#endif

namespace {
// RoomLab only. Keep the stock processor running, even during a wet render.
// One 480-frame staging block plus the model response, less the stock peak.
class Alternate {
#ifdef ROOMLAB_NATIVE
    static constexpr int delay = 1216;
#else
    static constexpr int delay = ProfileRenderer::delay;
#endif
    static constexpr int hop = 480, shift = hop + delay - 296;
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
    std::array<float, shift*2> history{};
    int pos = 0, at = 0, fade = 0;
    float last[2]{};
    bool failed = false;
    unsigned good = 0, changed = 0, blended = 0;
#ifdef ROOMLAB_LOSS
    // Compare the completed relay buffer to a separately shifted stock block.
    std::array<float, (4096+shift)*2> check{};
    unsigned frames = 0, compared = 0, mismatches = 0;
#endif

    bool exchange(Clock::time_point deadline) {
        if (Clock::now() >= deadline || !input->write(pending.data(), pending.size()) ||
            event->wake(Port::ready)) return false;
        IEffect::Status reply{};
        auto ns = std::chrono::duration_cast<std::chrono::nanoseconds>(deadline - Clock::now()).count();
        if (ns <= 0 || !status->readBlocking(&reply, 1, ns) || reply.status ||
            reply.fmqConsumed != hop*12 || reply.fmqProduced != hop*2 ||
            !output->read(wet.data(), wet.size())) return false;
        float peak = 0, limit = 0;
        double energy = 0, ceiling = 0;
        for (int i = 0; i < hop*2; ++i) {
            if (!std::isfinite(wet[i])) return false;
            peak = std::max(peak, std::abs(wet[i]));
            limit = std::max(limit, std::abs(dry[i]));
            energy += double(wet[i])*wet[i];
            ceiling += double(dry[i])*dry[i];
        }
        float gain = peak > limit ? limit/peak : 1.f;
        if (energy > ceiling) gain = std::min(gain, float(std::sqrt(ceiling/energy)));
        for (auto& v : wet) v *= gain;
        return true;
    }
  public:
    bool start(Parameter::Common c) {
        c.session = 1;
        c.input.frameCount = c.output.frameCount = hop;
        IEffect::OpenEffectReturn mq;
#ifdef ROOMLAB_WORKER
        worker = ISpatializer::fromBinder(ndk::SpAIBinder(
            AServiceManager_checkService("local.audio.ISpatializer/roomlab")));
        if (!worker || !worker->open(48000, 12, &mq).isOk()) return false;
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
    void mix(const float* in, float* out, int n, Clock::time_point deadline) {
#ifdef ROOMLAB_LOSS
        std::copy_n(out, n*2, check.data()+shift*2);
#endif
        for (int i = 0; i < n; ++i) {
            for (int ear = 0; ear < 2; ++ear) {
                int k = pos*2 + ear;
                float stock = history[at*2+ear];
                history[at*2+ear] = out[i*2+ear]*ProfileRenderer::trim;
                float v = failed ? stock : wet[k];
                if (fade) v += (last[ear]-stock)*(fade/96.f);
                if (!failed) {
                    last[ear] = v;
                    changed += v != stock;
                }
                out[i*2+ear] = v;
            }
            if (fade) { --fade; ++blended; }
            at = (at+1)%shift;
            if (failed) continue;
            std::copy_n(in + i*12, 12, pending.data()+pos*12);
            if (++pos == hop) {
                pos = 0;
                // The next full stock block already exists in delayed history.
                for (int j = 0; j < hop*2; ++j) dry[j] = history[(at*2+j)%(shift*2)];
                if (exchange(deadline)) ++good;
                else { failed = true; fade = 96; }
            }
        }
#ifdef ROOMLAB_LOSS
        for (int j = 0; j < n*2; ++j) {
            if (frames+j/2 < 601*hop+96) continue;
            ++compared;
            mismatches += out[j] != check[j]*ProfileRenderer::trim;
        }
        frames += n;
        memmove(check.data(), check.data()+n*2, shift*2*sizeof(float));
#endif
    }
    ~Alternate() {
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
#ifdef ROOMLAB_LOSS
        __android_log_print(ANDROID_LOG_INFO, "RoomLabFx", "compared=%u mismatches=%u",
                            compared, mismatches);
#endif
    }
};
}
