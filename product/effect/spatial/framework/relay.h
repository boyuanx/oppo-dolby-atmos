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

#ifdef ROOMLAB_PIPELINE
    // One fixed 20 ms block of lookahead for the paced client only.
    float nextOutput[960*2]{};
    bool pending = false;
    bool deliver(float* out, int n) {
        std::lock_guard guard(state);
        if (retired || n != 960) return false;
        std::copy_n(nextOutput, n*2, out);
        pending = true;
        return true;
    }
    void prepare(const float* in, int n) {
        auto start = std::chrono::steady_clock::now();
        std::lock_guard guard(state);
        if (!pending) return; // STOP or RESET won the race.
        pending = false;
        // The previous reply is already published. Report this failure
        // explicitly on the next request instead of abandoning its queue.
        if (!processBlock(in, nextOutput, n, start)) retired = true;
    }
#endif

    bool stock(const float* in, float* out, int n) {
        IEffect::Status reply{};
#ifdef ROOMLAB_STOCK_ERROR
        if (blocks == 170) return false;
#endif
        if (!input.write(in, n*12) || event->wake(Port::ready) ||
            !status.readBlocking(&reply, 1, 80000000) || reply.status ||
            reply.fmqConsumed != n*12 || reply.fmqProduced != n*2 ||
            !output.read(out, n*2)) {
            __android_log_print(ANDROID_LOG_ERROR, "RoomLabFx", "stock failed block=%u", blocks);
            return false;
        }
        return true;
    }

#ifdef ROOMLAB_SMALL_BLOCKS
    // The AVD sink still consumes 4096 frames. Stage one 960-frame block
    // for this benchmark only. Delay measurements exclude this staging.
    float smallIn[960*12]{}, smallOut[960*2]{};
    int filled = 0;
#endif
    bool process(const float* in, float* out, int n) {
        auto start = std::chrono::steady_clock::now();
        std::lock_guard guard(state);
#ifdef ROOMLAB_SMALL_BLOCKS
        if (config.input.frameCount != 960) {
            while (n) {
                int batch = std::min(n, 960-filled);
                std::copy_n(in, batch*12, smallIn+filled*12);
                std::copy_n(smallOut+filled*2, batch*2, out);
                in += batch*12;
                out += batch*2;
                n -= batch;
                filled += batch;
                if (filled == 960) {
                    if (!processBlock(smallIn, smallOut, 960, start)) return false;
                    filled = 0;
                    start = std::chrono::steady_clock::now();
                }
            }
            return true;
        }
#endif
        return processBlock(in, out, n, start);
    }
    bool processBlock(const float* in, float* out, int n, std::chrono::steady_clock::time_point start) {
        using Clock = std::chrono::steady_clock;
        auto locked = Clock::now();
        if (retired) return false;
#ifdef ROOMLAB_STOCK_STALL
        if (blocks == 170) std::this_thread::sleep_for(std::chrono::milliseconds(24));
#endif
        if (!stock(in, out, n)) return false;
        auto rendered = Clock::now();
        // Aggregate counters only. Never retain or export test samples.
        for (int i = 0; i < n*12 && mask != 4095; ++i)
            if (in[i] != 0) mask |= 1u << (i%12);
        if (std::any_of(out, out+n*2, [](float x) { return x != 0; })) ++active;
#ifdef ROOMLAB_MODEL
        if (alternate) {
#ifdef ROOMLAB_PIPELINE
            // One queued period plus half the next. Keep the optional
            // worker's own wait capped at half a period.
            auto deadline = std::min(start + std::chrono::milliseconds(30),
                                     rendered + std::chrono::milliseconds(10));
#else
            auto deadline = std::min(start + std::chrono::microseconds(n*1000000LL/96000),
                                     rendered + std::chrono::milliseconds(25));
#endif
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
#ifdef ROOMLAB_PIPELINE
        if (cmd == CommandId::STOP || cmd == CommandId::RESET) {
            pending = false;
            std::fill_n(nextOutput, 960*2, 0.f);
        }
#endif
#ifdef ROOMLAB_SMALL_BLOCKS
        if (cmd == CommandId::STOP || cmd == CommandId::RESET) {
            filled = 0;
            std::fill_n(smallOut, 960*2, 0.f);
        }
#endif
        auto result = effect.command(cmd);
#ifdef ROOMLAB_MODEL
        if (result.isOk() && cmd == CommandId::START && !alternate) {
            // Cold initialization of the OEM room model can exceed the
            // live transaction deadline. Prime it on the control thread.
            if (!primed) {
                int frames = int(config.input.frameCount);
#ifdef ROOMLAB_SMALL_BLOCKS
                frames = 960;
#endif
                std::vector<float> silence(frames*12);
                auto begin = std::chrono::steady_clock::now();
                primed = stock(silence.data(), silence.data(), frames);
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
            auto processing = config;
#ifdef ROOMLAB_SMALL_BLOCKS
            processing.input.frameCount = processing.output.frameCount = 960;
#endif
#ifdef ROOMLAB_WORKER
            alternate.connect(processing);
#else
            auto next = std::make_unique<Alternate>();
            if (next->start(processing)) alternate = std::move(next);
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
#ifdef ROOMLAB_PIPELINE
        if (c.input.frameCount != 960) return false;
        port->start({this, [](void* ctx, const float*, float* dst, int n) {
            return static_cast<Relay*>(ctx)->deliver(dst, n);
        }}, [](void* ctx, const float* src, int n) {
            static_cast<Relay*>(ctx)->prepare(src, n);
        });
#else
        port->start({this, [](void* ctx, const float* in, float* out, int n) {
            return static_cast<Relay*>(ctx)->process(in, out, n);
        }});
#endif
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
