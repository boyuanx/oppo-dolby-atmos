// AIDL V3 session insert. No stock effect dependencies or global volume control.
#include <aidl/android/hardware/audio/effect/BnEffect.h>
#include <aidl/android/hardware/audio/effect/DefaultExtension.h>
#include <fmq/AidlMessageQueue.h>
#include <mutex>
#include <thread>
#include "controls.h"

using namespace aidl::android::hardware::audio::effect;
using namespace aidl::android::media::audio::common;
using Result = ndk::ScopedAStatus;
using Effect = std::shared_ptr<IEffect>;
using android::hardware::EventFlag;
template<typename T> using Queue = android::AidlMessageQueue<T, android::SynchronizedReadWrite>;

namespace {
const AudioUuid type{0x779c2e00,0xbefa,0x4cd6,0xaa01,{0x41,0xef,0xab,0x51,0xc9,0x31}};
const AudioUuid impl{0x779c2e01,0xbefa,0x4cd6,0xaa01,{0x41,0xef,0xab,0x51,0xc9,0x31}};
void describe(Descriptor& d) {
    d = {};
    d.common.id.type = type;
    d.common.id.uuid = impl;
    d.common.name = "Atmos EQ Studio";
    d.common.implementor = "Atmos EQ";
    d.common.flags.volume = Flags::Volume::NONE;
}

struct Stream {
    static constexpr uint32_t ready = 1u << 11;
    Queue<IEffect::Status> status{1,true};
    Queue<float> input, output;
    EventFlag* event = nullptr;
    std::vector<float> buffer;
    const int channels;
    std::mutex guard;
    atmos::Parametric dsp;
    bool active = false;
    uint32_t blocks = 0;
    std::atomic<bool> exit{false};
    std::thread worker;

    Stream(int samples, int n) : input(samples), output(samples), buffer(samples), channels(n) {}
    bool start(int rate, IEffect::OpenEffectReturn& mq) {
        if (!status.isValid() || !input.isValid() || !output.isValid() ||
            !dsp.configure(rate, channels) ||
            EventFlag::createEventFlag(status.getEventFlagWord(), &event)) return false;
        mq.statusMQ = status.dupeDesc();
        mq.inputDataMQ = input.dupeDesc();
        mq.outputDataMQ = output.dupeDesc();
        worker = std::thread([this] {
            while (!exit.load()) {
                uint32_t bits = 0;
                auto rc = event->wait(ready, &bits, 0, true);
                if (rc == -EINTR || rc == -EAGAIN) continue;
                if (rc != 0 || exit.load()) break;
                std::lock_guard lock(guard);
                if (exit.load()) break;
                const size_t n = input.availableToRead();
                if (!n) continue;
                IEffect::Status result{.status = -EINVAL};
                if (n <= buffer.size() && input.read(buffer.data(), n) &&
                    n % channels == 0 && output.availableToWrite() >= n) {
                    if (active) {
                        dsp.process(buffer.data(), buffer.data(), n / channels);
                    } else {
                        // A late request after STOP must complete without replaying PCM.
                        memset(buffer.data(), 0, n * sizeof(float));
                    }
                    if (output.write(buffer.data(), n)) {
                        result = {0, int(n), int(n)};
                        if (active) ++blocks;
                    }
                }
                // A malformed request can be retried once its input was consumed. A
                // blocked reply or leftover output requires a fresh queue pair.
                const bool dirty = result.status && (output.availableToRead() || input.availableToRead());
                if (!status.writeBlocking(&result, 1, 100000000) || dirty) break;
            }
            exit = true;
        });
        return true;
    }
    ~Stream() {
        exit = true;
        if (event) event->wake(ready);
        if (worker.joinable()) worker.join();
        if (event) EventFlag::deleteEventFlag(&event);
    }
};

class Dedicated final : public BnEffect {
    std::mutex mutex;
    std::unique_ptr<Stream> stream;
    Parameter::Common config;
    static Result bad() { return Result::fromExceptionCode(EX_ILLEGAL_ARGUMENT); }
    static Result wrongState() { return Result::fromExceptionCode(EX_ILLEGAL_STATE); }
public:
    Result open(const Parameter::Common& c, const std::optional<Parameter::Specific>& specific,
                OpenEffectReturn* out) override {
        std::lock_guard lock(mutex);
        if (stream) return wrongState();
        const auto& b = c.input.base;
        if (specific || c.session <= 0 || c.input != c.output || c.input.frameCount <= 0 ||
            c.input.frameCount > 8192 || b.sampleRate != 48000 ||
            b.format.type != AudioFormatType::PCM || b.format.pcm != PcmType::FLOAT_32_BIT ||
            b.channelMask.getTag() != AudioChannelLayout::layoutMask) return bad();
        int mask = b.channelMask.get<AudioChannelLayout::layoutMask>();
        if (mask != 3 && mask != 0x2d63f) return bad();
        int n = __builtin_popcount(mask);
        auto s = std::make_unique<Stream>(c.input.frameCount*n, n);
        if (!s->start(b.sampleRate, *out)) return wrongState();
        config = c;
        stream = std::move(s);
        return Result::ok();
    }
    Result reopen(OpenEffectReturn*) override {
        return Result::fromExceptionCode(EX_UNSUPPORTED_OPERATION);
    }
    Result close() override {
        std::lock_guard lock(mutex);
        if (stream && stream->active && !stream->exit) return wrongState();
        stream.reset();
        return Result::ok();
    }
    Result getDescriptor(Descriptor* out) override { describe(*out); return Result::ok(); }
    Result getState(State* out) override {
        std::lock_guard lock(mutex);
        if (stream && stream->exit) return wrongState();
        *out = !stream ? State::INIT : stream->active ? State::PROCESSING : State::IDLE;
        return Result::ok();
    }
    Result command(CommandId id) override {
        std::lock_guard lock(mutex);
        if (!stream) return wrongState();
        std::lock_guard audio(stream->guard);
        if (stream->exit) return wrongState();
        switch (id) {
            case CommandId::START: stream->active = true; break;
            case CommandId::STOP:
            case CommandId::RESET:
                // Do not reuse pending PCM across a reset. Recreate dirty queues.
                if (stream->input.availableToRead() || stream->output.availableToRead() ||
                    stream->status.availableToRead()) {
                    stream->exit = true;
                    return wrongState();
                }
                stream->active = false;
                stream->dsp.reset();
                break;
            default: return bad();
        }
        return Result::ok();
    }
    Result setParameter(const Parameter& p) override {
        std::lock_guard lock(mutex);
        if (!stream || stream->exit) return wrongState();
        if (p.getTag() == Parameter::common)
            return p.get<Parameter::common>() == config ? Result::ok() : bad();
        if (p.getTag() != Parameter::specific) return bad();
        const auto& s = p.get<Parameter::specific>();
        if (s.getTag() != Parameter::Specific::vendorEffect) return bad();
        std::optional<DefaultExtension> payload;
        if (s.get<Parameter::Specific::vendorEffect>().extension.getParcelable(&payload) ||
            !payload) return bad();
        std::lock_guard audio(stream->guard);
        return atmos::setControl(stream->dsp, payload->bytes.data(), payload->bytes.size())
                ? Result::ok() : bad();
    }
    Result getParameter(const Parameter::Id& id, Parameter* out) override {
        std::lock_guard lock(mutex);
        if (!stream || stream->exit) return wrongState();
        if (id.getTag() == Parameter::Id::vendorEffectTag) {
            std::optional<DefaultExtension> payload;
            if (id.get<Parameter::Id::vendorEffectTag>().extension.getParcelable(&payload) ||
                !payload || (payload->bytes.size() != 16 && payload->bytes.size() != 32)) return bad();
            int32_t request[4];
            memcpy(request, payload->bytes.data(), sizeof(request));
            if (request[1] != 4 || request[2] != 16 || request[3] != 3) return bad();
            std::lock_guard audio(stream->guard);
            const auto& base = config.input.base;
            const int32_t info[]{0,4,16,3,base.sampleRate,
                base.channelMask.get<AudioChannelLayout::layoutMask>(),stream->active,int32_t(stream->blocks)};
            payload->bytes.resize(sizeof(info));
            memcpy(payload->bytes.data(), info, sizeof(info));
            VendorExtension ext;
            if (ext.extension.setParcelable(*payload)) return wrongState();
            *out = Parameter::make<Parameter::specific>(
                    Parameter::Specific::make<Parameter::Specific::vendorEffect>(ext));
            return Result::ok();
        }
        if (id.getTag() != Parameter::Id::commonTag ||
            id.get<Parameter::Id::commonTag>() != Parameter::common) return bad();
        *out = Parameter::make<Parameter::common>(config);
        return Result::ok();
    }
};
}

extern "C" binder_exception_t queryEffect(const AudioUuid* id, Descriptor* out) {
    if (!id || !out || *id != impl) return EX_ILLEGAL_ARGUMENT;
    describe(*out);
    return EX_NONE;
}
extern "C" binder_exception_t createEffect(const AudioUuid* id, Effect* out) {
    if (!id || !out || *id != impl) return EX_ILLEGAL_ARGUMENT;
    *out = ndk::SharedRefBase::make<Dedicated>();
    return EX_NONE;
}
extern "C" binder_exception_t destroyEffect(const Effect& effect) {
    return effect && effect->close().isOk() ? EX_NONE : EX_ILLEGAL_STATE;
}
