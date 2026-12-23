#pragma once
#include "../effect_port.h"
#include <android/log.h>
#ifdef ROOMLAB_SESSION
#include "session_gate.h"
#endif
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
    std::atomic<bool>* const failed;
    std::unique_ptr<Port> port;
    std::mutex state;
    bool retired = false;
    Parameter::Common config;
#ifdef ROOMLAB_SESSION
    roomlab::SessionGate gate;
    unsigned matched = 0;
    roomlab::DeviceGate device;
#endif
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
    // One negotiated block, fixed for the lifetime of this instance.
    std::vector<float> nextOutput;
    bool pending = false;
#endif
#if defined(ROOMLAB_MEASURE) && (defined(ROOMLAB_PIPELINE) || defined(ROOMLAB_SESSION))
    // Synthetic end marker, isolated by at least one second of silence.
    int64_t frame = 0, lastInput = -1, lastPeak = -1;
    int64_t silentInput = 0, unexpectedOutput = 0;
    float peak = 0;
    void observe(const float* in, const float* out, int n) {
        for (int i = 0; i < n; ++i, ++frame) {
            if (frame == silentInput &&
                std::all_of(in+i*12, in+(i+1)*12, [](float v) { return v == 0; })) {
                ++silentInput;
                if (out[i*2] != 0 || out[i*2+1] != 0) ++unexpectedOutput;
            }
            if (in[i*12] != 0) {
                if (lastInput >= 0 && frame-lastInput > 24000)
                    __android_log_print(ANDROID_LOG_INFO, "RoomLabFx",
                        "gap frames=%lld priorPeak=%lld", (long long)(frame-lastInput),
                        (long long)lastPeak);
                lastInput = frame;
                lastPeak = -1;
                peak = 0;
            }
            if (lastInput < 0) continue;
            float value = std::max(std::abs(out[i*2]), std::abs(out[i*2+1]));
            if (value > peak) {
                peak = value;
                lastPeak = frame-lastInput;
            }
        }
    }
    void reportTail() {
        if (!frame) return;
        bool queued = false;
#ifdef ROOMLAB_PIPELINE
        queued = std::any_of(nextOutput.begin(), nextOutput.end(), [](float v) { return v != 0; });
#endif
        __android_log_print(ANDROID_LOG_INFO, "RoomLabFx",
            "tail frames=%lld lastInput=%lld peakOffset=%lld silentInput=%lld unexpectedOutput=%lld queued=%d",
            (long long)frame, (long long)lastInput, (long long)lastPeak,
            (long long)silentInput, (long long)unexpectedOutput,
            int(queued));
        frame = 0;
        silentInput = unexpectedOutput = 0;
        lastInput = lastPeak = -1;
        peak = 0;
    }
#endif
#ifdef ROOMLAB_SESSION
    void checkSession(const float* in, int n) {
        // Sample before acknowledging this buffer. The next insert may run
        // as soon as the framework receives the reply.
        bool match = gate.accept(config.ioHandle, in, n*12);
        matched += match;
        if (alternate) alternate->session(match);
    }
#endif
#ifdef ROOMLAB_PIPELINE
    bool deliver(const float* in, float* out, int n) {
        std::lock_guard guard(state);
        if (retired || n != config.input.frameCount) return false;
#ifdef ROOMLAB_SESSION
        checkSession(in, n);
#endif
        std::copy(nextOutput.begin(), nextOutput.end(), out);
#ifdef ROOMLAB_SESSION
        if (alternate) alternate->beforeReply(out, n);
#endif
#ifdef ROOMLAB_MEASURE
        observe(in, out, n);
#endif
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
        if (!processBlock(in, nextOutput.data(), n, start)) retired = true;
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
            !output.read(out, n*2) ||
            !std::all_of(out, out+n*2, [](float v) { return std::isfinite(v); })) {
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
#if defined(ROOMLAB_SESSION) && !defined(ROOMLAB_PIPELINE)
        if (n != config.input.frameCount) return false;
        checkSession(in, n);
        auto stockStart = Clock::now();
#else
        auto stockStart = locked;
#endif
#ifdef ROOMLAB_STOCK_STALL
#if defined(ROOMLAB_SESSION) && !defined(ROOMLAB_PIPELINE)
        // Exercise the 6.5-second insert while it is still attached.
        constexpr unsigned stallBlock = 55;
#else
        constexpr unsigned stallBlock = 170;
#endif
        if (blocks == stallBlock) std::this_thread::sleep_for(std::chrono::milliseconds(24));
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
            auto half = std::chrono::microseconds(n*1000000LL/96000);
            auto deadline = std::min(start + 3*half,
                rendered + std::min(half, std::chrono::microseconds(25000)));
#else
            auto deadline = std::min(start + std::chrono::microseconds(n*1000000LL/96000),
                                     rendered + std::chrono::milliseconds(25));
#endif
            alternate->mix(in, out, n, deadline);
        } else {
            for (int i = 0; i < n*2; ++i) out[i] *= stockGain;
        }
#endif
#if defined(ROOMLAB_SESSION) && !defined(ROOMLAB_PIPELINE)
        observe(in, out, n);
#endif
        auto end = Clock::now();
        auto micros = [](Clock::duration d) {
            return std::chrono::duration_cast<std::chrono::microseconds>(d).count();
        };
        auto us = micros(end-start);
        if (us > worstUs) {
            lockUs = micros(locked-start);
            stockUs = micros(rendered-stockStart);
            otherUs = micros(end-rendered + (stockStart-locked));
        }
        totalUs += us;
        worstUs = std::max<int64_t>(worstUs, us);
        ++blocks;
        return true;
    }
  public:
    // The flag must outlive the relay. getState reads it without a lock.
    Relay(const IEffect::OpenEffectReturn& mq, std::atomic<bool>* flag)
        : status(mq.statusMQ, false), input(mq.inputDataMQ, false), output(mq.outputDataMQ, false),
          failed(flag) {}
#ifdef ROOMLAB_ROUTE_GUARD
#ifdef ROOMLAB_SESSION
    Result selectDevice(IEffect& effect, const Parameter& p, bool eligible) {
        // The emulator repeats the old wired description on unplug.
        // Revoke before forwarding any update, even an identical one.
        routeChanged();
        auto result = effect.setParameter(p);
        device.select(eligible, result.isOk());
        return result;
    }
#endif
    void routeChanged() {
        std::lock_guard guard(state);
        if (alternate) alternate->revoke();
    }
#endif
    Result command(IEffect& effect, CommandId cmd) {
        std::lock_guard guard(state);
#ifdef ROOMLAB_SESSION
        bool eligibleForStart = cmd == CommandId::START && device.start();
#endif
        if ((retired || port->failed) && cmd == CommandId::START)
            return Result::fromExceptionCode(EX_ILLEGAL_STATE);
        if (cmd == CommandId::STOP || cmd == CommandId::RESET) {
#if defined(ROOMLAB_MEASURE) && (defined(ROOMLAB_PIPELINE) || defined(ROOMLAB_SESSION))
            reportTail();
#endif
#ifdef ROOMLAB_PIPELINE
            pending = false;
            std::fill(nextOutput.begin(), nextOutput.end(), 0.f);
#endif
        }
#ifdef ROOMLAB_SMALL_BLOCKS
        if (cmd == CommandId::STOP || cmd == CommandId::RESET) {
            filled = 0;
            std::fill_n(smallOut, 960*2, 0.f);
        }
#endif
        auto result = effect.command(cmd);
#ifdef ROOMLAB_SESSION
        if (result.isOk() && (cmd == CommandId::STOP || cmd == CommandId::RESET)) device.stop();
#endif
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
#ifdef ROOMLAB_SESSION
            gate.reset();
            if (!eligibleForStart) {
                __android_log_print(ANDROID_LOG_INFO, "RoomLabFx", "stock only: no eligible output");
                return result;
            }
#endif
            alternate.connect(processing, effect.asBinder());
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
#if defined(ROOMLAB_SESSION) && !defined(ROOMLAB_PIPELINE)
        // Only the 85.33 ms emulator period covers the stock queue timeout.
        if (c.input.frameCount != 4096) return false;
#endif
        config = c;
        if (!status.isValid() || !input.isValid() || !output.isValid() ||
            !status.getEventFlagWord() ||
            EventFlag::createEventFlag(status.getEventFlagWord(), &event)) return false;
        port = std::make_unique<Port>(c.input.frameCount, std::make_shared<PortStatus>(), failed);
        if (!port->bind(out)) return false;
#ifdef ROOMLAB_PIPELINE
        nextOutput.resize(c.input.frameCount*2);
        port->start({this, [](void* ctx, const float* src, float* dst, int n) {
            return static_cast<Relay*>(ctx)->deliver(src, dst, n);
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
#ifdef ROOMLAB_SESSION
        __android_log_print(ANDROID_LOG_INFO, "RoomLabFx", "gate matched=%u blocks=%u different=%u", matched, blocks, gate.different);
#endif
#if defined(ROOMLAB_MEASURE) && (defined(ROOMLAB_PIPELINE) || defined(ROOMLAB_SESSION))
        reportTail();
#endif
        if (event) EventFlag::deleteEventFlag(&event);
        __android_log_print(ANDROID_LOG_INFO, "RoomLabFx",
            "relay blocks=%u active=%u input=%03x meanUs=%lld maxUs=%lld lockUs=%lld stockUs=%lld otherUs=%lld",
            blocks, active, mask, (long long)(blocks ? totalUs/blocks : 0), (long long)worstUs,
            (long long)lockUs, (long long)stockUs, (long long)otherUs);
    }
};
}
