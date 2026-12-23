// Isolated standard IEffect client boundary. No system factory registration.
#include "effect_port.h"
#include <mutex>
#include <thread>

namespace {
using namespace aidl::android::hardware::audio::effect;
using namespace aidl::android::media::audio::common;
using Result = ndk::ScopedAStatus;
class Effect final : public BnEffect {
    std::mutex mutex;
    std::unique_ptr<Port> port;
    EndpointCallback callback;
    Parameter::Common config;
    bool spent = false;
    static Result bad() { return Result::fromExceptionCode(EX_ILLEGAL_ARGUMENT); }
    static Result wrong() { return Result::fromExceptionCode(EX_ILLEGAL_STATE); }
    static Result unsupported() { return Result::fromExceptionCode(EX_UNSUPPORTED_OPERATION); }
  public:
    explicit Effect(EndpointCallback cb) : callback(cb) {}
    Result open(const Parameter::Common& c, const std::optional<Parameter::Specific>& specific,
                OpenEffectReturn* out) override {
        std::lock_guard lock(mutex);
        if (port || spent) return wrong();
        const auto& b = c.input.base;
        auto expected = c.input;
        expected.base.channelMask = AudioChannelLayout::make<AudioChannelLayout::layoutMask>(3);
        if (!callback.render || specific || c.session < 0 || c.output != expected ||
            c.input.frameCount < 1 || c.input.frameCount > 8192 || b.sampleRate != 48000 ||
            b.format.type != AudioFormatType::PCM || b.format.pcm != PcmType::FLOAT_32_BIT ||
            !b.format.encoding.empty() || b.channelMask.getTag() != AudioChannelLayout::layoutMask ||
            b.channelMask.get<AudioChannelLayout::layoutMask>() != 0x2d63f) return bad();
        auto next = std::make_unique<Port>(int(c.input.frameCount));
        if (!next->bind(*out)) return wrong();
        config = c;
        port = std::move(next);
        return Result::ok();
    }
    Result reopen(OpenEffectReturn*) override { return unsupported(); }
    Result close() override {
        std::lock_guard lock(mutex);
        if (port && port->worker.joinable() && !port->failed) return wrong();
        port.reset();
        return Result::ok();
    }
    Result command(CommandId cmd) override {
        std::lock_guard lock(mutex);
        if (!port) return wrong();
        if (cmd == CommandId::START) {
            if (spent || port->input.availableToRead()) return wrong();
            spent = true;
            port->start(callback);
        } else if (cmd == CommandId::STOP || cmd == CommandId::RESET) {
            // Retire all in-flight data. A new stream needs fresh renderer state.
            spent = true;
            port.reset();
        } else return bad();
        return Result::ok();
    }
    Result getState(State* out) override {
        std::lock_guard lock(mutex);
        if (port && port->failed) return wrong();
        *out = !port ? State::INIT : spent ? State::PROCESSING : State::IDLE;
        return Result::ok();
    }
    Result getDescriptor(Descriptor* out) override {
        *out = {};
        out->common.id.type = {int32_t(0xccd4cf09),0xa79d,0x46c2,0x9aae,{6,0xa1,0x69,0x8d,0x6c,0x8f}};
        out->common.id.uuid = {0x779c2e03,0xbefa,0x4cd6,0xaa01,{0x41,0xef,0xab,0x51,0xc9,0x31}};
        out->common.name = "Private headphone route";
        out->common.implementor = "Atmos EQ";
        out->common.flags.volume = Flags::Volume::NONE;
        return Result::ok();
    }
    Result setParameter(const Parameter&) override { return unsupported(); }
    Result getParameter(const Parameter::Id& id, Parameter* out) override {
        std::lock_guard lock(mutex);
        if (!port) return wrong();
        if (id.getTag() != Parameter::Id::commonTag ||
            id.get<Parameter::Id::commonTag>() != Parameter::common) return unsupported();
        *out = Parameter::make<Parameter::common>(config);
        return Result::ok();
    }
};
}

std::shared_ptr<aidl::android::hardware::audio::effect::IEffect>
makeEndpoint(EndpointCallback callback) {
    return ndk::SharedRefBase::make<Effect>(callback);
}
