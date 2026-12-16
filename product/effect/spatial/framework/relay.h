#pragma once
#include "../effect_port.h"
#include <android/log.h>
#ifdef ROOMLAB_MODEL
#include "alternate.h"
#ifdef ROOMLAB_WORKER
#include "control.h"
#endif
#endif

// Disposable framework benchmark. One Port consumes the framework queues,
// keeping the OEM effect's own queues private to this instance.
namespace {
class Relay {
    Fmq<IEffect::Status> status;
    Fmq<float> input, output;
    EventFlag* event = nullptr;
    std::unique_ptr<Port> port;
    std::mutex state;
    bool retired = false;
    Parameter::Common config;
#ifdef ROOMLAB_MODEL
#ifdef ROOMLAB_WORKER
    WorkerControl alternate;
#else
    std::unique_ptr<Alternate> alternate;
#endif
    bool primed = false;
#endif
    unsigned blocks = 0, active = 0, mask = 0;
    int64_t worstUs = 0, totalUs = 0;
    int64_t lockUs = 0, stockUs = 0, otherUs = 0;

    bool stock(const float* in, float* out, int n) {
        IEffect::Status reply{};
        if (!input.write(in, n*12) || event->wake(Port::ready) ||
            !status.readBlocking(&reply, 1, 80000000) || reply.status ||
            reply.fmqConsumed != n*12 || reply.fmqProduced != n*2 ||
            !output.read(out, n*2)) {
            __android_log_print(ANDROID_LOG_ERROR, "RoomLabFx", "stock failed block=%u", blocks);
            return false;
        }
        return true;
    }

    bool process(const float* in, float* out, int n) {
        using Clock = std::chrono::steady_clock;
        auto start = Clock::now();
        std::lock_guard guard(state);
        auto locked = Clock::now();
        if (retired) return false;
        if (!stock(in, out, n)) return false;
        auto rendered = Clock::now();
        // Aggregate counters only. Never retain or export test samples.
        for (int i = 0; i < n*12 && mask != 4095; ++i)
            if (in[i] != 0) mask |= 1u << (i%12);
        if (std::any_of(out, out+n*2, [](float x) { return x != 0; })) ++active;
#ifdef ROOMLAB_MODEL
        if (alternate) {
            // Reserve at most half the 4096-frame period for the complete
            // exchange. A slow stock block must not consume the model's
            // entire budget, or a healthy worker can be retired at startup.
            auto deadline = std::min(start + std::chrono::microseconds(42666),
                                     rendered + std::chrono::milliseconds(25));
            alternate->mix(in, out, n, deadline);
        } else {
            for (int i = 0; i < n*2; ++i) out[i] *= ProfileRenderer::trim;
        }
#endif
        auto end = Clock::now();
        auto micros = [](Clock::duration d) {
            return std::chrono::duration_cast<std::chrono::microseconds>(d).count();
        };
        auto us = micros(end-start);
        if (us > worstUs) {
            lockUs = micros(locked-start);
            stockUs = micros(rendered-locked);
            otherUs = micros(end-rendered);
        }
        totalUs += us;
        worstUs = std::max<int64_t>(worstUs, us);
        ++blocks;
        return true;
    }
  public:
    explicit Relay(const IEffect::OpenEffectReturn& mq)
        : status(mq.statusMQ, false), input(mq.inputDataMQ, false), output(mq.outputDataMQ, false) {}
    Result command(IEffect& effect, CommandId cmd) {
        std::lock_guard guard(state);
        if ((retired || port->stop) && cmd == CommandId::START)
            return Result::fromExceptionCode(EX_ILLEGAL_STATE);
        auto result = effect.command(cmd);
#ifdef ROOMLAB_MODEL
        if (result.isOk() && cmd == CommandId::START && !alternate) {
            // Cold initialization of the OEM room model can exceed the
            // live transaction deadline. Prime it on the control thread.
            if (!primed) {
                std::vector<float> silence(4096*12);
                auto begin = std::chrono::steady_clock::now();
                primed = stock(silence.data(), silence.data(), 4096);
                auto elapsed = std::chrono::steady_clock::now() - begin;
                __android_log_print(ANDROID_LOG_INFO, "RoomLabFx", "stock prime=%d us=%lld",
                    primed, (long long)std::chrono::duration_cast<std::chrono::microseconds>(elapsed).count());
                if (!primed) {
                    // An overdue response must never be mistaken for the
                    // next stream's prime. Require a fresh effect instance.
                    retired = true;
                    effect.command(CommandId::STOP);
                    return Result::fromExceptionCode(EX_ILLEGAL_STATE);
                }
            }
#ifdef ROOMLAB_WORKER
            alternate.connect(config);
#else
            auto next = std::make_unique<Alternate>();
            if (next->start(config)) alternate = std::move(next);
#endif
            __android_log_print(ANDROID_LOG_INFO, "RoomLabFx", "alternate active=%d", bool(alternate));
        } else if (cmd == CommandId::STOP || cmd == CommandId::RESET) {
            alternate.reset();
        }
#endif
        return result;
    }
    bool bind(const Parameter::Common& c, IEffect::OpenEffectReturn& out) {
        config = c;
        if (!status.isValid() || !input.isValid() || !output.isValid() ||
            !status.getEventFlagWord() ||
            EventFlag::createEventFlag(status.getEventFlagWord(), &event)) return false;
        port = std::make_unique<Port>(c.input.frameCount);
        if (!port->bind(out)) return false;
        port->start({this, [](void* ctx, const float* in, float* out, int n) {
            return static_cast<Relay*>(ctx)->process(in, out, n);
        }});
        return true;
    }
    ~Relay() {
        port.reset();
        if (event) EventFlag::deleteEventFlag(&event);
        __android_log_print(ANDROID_LOG_INFO, "RoomLabFx",
            "relay blocks=%u active=%u input=%03x meanUs=%lld maxUs=%lld lockUs=%lld stockUs=%lld otherUs=%lld",
            blocks, active, mask, (long long)(blocks ? totalUs/blocks : 0), (long long)worstUs,
            (long long)lockUs, (long long)stockUs, (long long)otherUs);
    }
};
}
