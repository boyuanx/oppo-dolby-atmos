// AIDL effect V3. Keep system volume in AudioFlinger on every channel.
// The platform processor still owns all DSP parameters, buffers and audio threads.
#include <aidl/android/hardware/audio/effect/BnEffect.h>
#include <dlfcn.h>
#include <memory>

namespace fx = aidl::android::hardware::audio::effect;
using aidl::android::media::audio::common::AudioUuid;
using Effect = std::shared_ptr<fx::IEffect>;
using Result = ndk::ScopedAStatus;

extern "C" binder_exception_t createEffect(const AudioUuid*, Effect*);
extern "C" binder_exception_t destroyEffect(const Effect&);
extern "C" binder_exception_t queryEffect(const AudioUuid*, fx::Descriptor*);

namespace {
static_assert(fx::IEffect::version == 3);
struct Factory {
#ifdef ATMOS_OFFLINE_TEST
    void* handle = dlopen("libdynamicsprocessingaidl.so", RTLD_LOCAL | RTLD_NOW);
#else
    void* handle = dlopen("/vendor/lib64/soundfx/libatmosstockdp.so", RTLD_LOCAL | RTLD_NOW);
#endif
    decltype(&createEffect) create = handle ? reinterpret_cast<decltype(create)>(dlsym(handle, "createEffect")) : nullptr;
    decltype(&destroyEffect) destroy = handle ? reinterpret_cast<decltype(destroy)>(dlsym(handle, "destroyEffect")) : nullptr;
    decltype(&queryEffect) query = handle ? reinterpret_cast<decltype(query)>(dlsym(handle, "queryEffect")) : nullptr;
    bool ready() const { return create && destroy && query; }
};

const Factory& backend() {
    static const Factory instance;
    return instance;
}

bool configure(fx::Descriptor& d) {
    auto& f = d.common.flags;
    if (d.common.name != "DynamicsProcessing" || d.common.id.proxy ||
            f.type != fx::Flags::Type::INSERT || f.volume != fx::Flags::Volume::CTRL)
        return false;
    f.volume = fx::Flags::Volume::NONE;
    d.common.name = "Atmos EQ Mixer v1";
    return true;
}

class MixerEffect final : public fx::IEffectDelegator {
public:
    explicit MixerEffect(const Effect& e) : IEffectDelegator(e) {}
    Result getDescriptor(fx::Descriptor* out) override {
        auto result = IEffectDelegator::getDescriptor(out);
        if (result.isOk() && !configure(*out))
            return Result::fromExceptionCode(EX_ILLEGAL_STATE);
        return result;
    }
    Result setParameter(const fx::Parameter& value) override {
        // Reject inconsistent callers instead of applying volume a second time.
        if (value.getTag() == fx::Parameter::volumeStereo)
            return Result::fromExceptionCode(EX_UNSUPPORTED_OPERATION);
        return IEffectDelegator::setParameter(value);
    }
};
}

extern "C" binder_exception_t queryEffect(const AudioUuid* id, fx::Descriptor* out) {
    if (!id || !out) return EX_ILLEGAL_ARGUMENT;
    if (!backend().ready()) return EX_ILLEGAL_STATE;
    auto result = backend().query(id, out);
    if (result != EX_NONE) return result;
    return configure(*out) ? EX_NONE : EX_ILLEGAL_STATE;
}

extern "C" binder_exception_t createEffect(const AudioUuid* id, Effect* out) {
    if (!id || !out) return EX_ILLEGAL_ARGUMENT;
    fx::Descriptor d;
    auto result = queryEffect(id, &d);
    if (result != EX_NONE) return result;
    Effect effect;
    result = backend().create(id, &effect);
    if (result != EX_NONE) return result;
    int version = 0;
    if (!effect || !effect->getInterfaceVersion(&version).isOk() || version != fx::IEffect::version)
        return EX_ILLEGAL_STATE;
    *out = ndk::SharedRefBase::make<MixerEffect>(effect);
    return EX_NONE;
}

extern "C" binder_exception_t destroyEffect(const Effect& effect) {
    if (!backend().ready()) return EX_ILLEGAL_STATE;
    return backend().destroy(effect);
}
