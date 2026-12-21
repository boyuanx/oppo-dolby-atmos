// AIDL V3 spatializer input adapter for the pinned Xiaomi speaker endpoints.
#include "effect_port.h"
#include "speaker_lfe.h"
#include "bluetooth_route.h"
#include "live_eq.h"
#include <aidl/android/hardware/audio/effect/DefaultExtension.h>
#include <android/log.h>
#include <dlfcn.h>

using namespace aidl::android::hardware::audio::effect;
using namespace aidl::android::media::audio::common;
using Effect = std::shared_ptr<IEffect>;
using Result = ndk::ScopedAStatus;

extern "C" binder_exception_t queryEffect(const AudioUuid*, Descriptor*);
extern "C" binder_exception_t createEffect(const AudioUuid*, Effect*);
extern "C" binder_exception_t destroyEffect(const Effect&);

namespace {
struct Backend {
    void* handle = dlopen("libswspatializeraidl.so", RTLD_NOW | RTLD_LOCAL);
    using Init = void* (*)(void*, void*);
    using Shutdown = void (*)(void*);
    Init init = handle ? reinterpret_cast<Init>(dlsym(handle, "dap_cpdp_init")) : nullptr;
    Shutdown shutdown = handle ? reinterpret_cast<Shutdown>(dlsym(handle, "dap_cpdp_shutdown")) : nullptr;
    studio::LiveEq::Getter gains = handle ? reinterpret_cast<studio::LiveEq::Getter>(
            dlsym(handle, "dap_cpdp_vis_bands_get")) : nullptr;
    decltype(&queryEffect) query = handle ? reinterpret_cast<decltype(query)>(dlsym(handle, "queryEffect")) : nullptr;
    decltype(&createEffect) create = handle ? reinterpret_cast<decltype(create)>(dlsym(handle, "createEffect")) : nullptr;
    decltype(&destroyEffect) destroy = handle ? reinterpret_cast<decltype(destroy)>(dlsym(handle, "destroyEffect")) : nullptr;
};
const Backend& backend() {
    static Backend library;
    return library;
}

struct Bridge {
    Fmq<IEffect::Status> status;
    Fmq<float> input, output;
    EventFlag* event = nullptr;
    Port port;
    std::vector<float> scratch;
    std::mutex audio;
    studio::SpeakerMix mix;
    studio::BluetoothRoute bluetooth;
    studio::ChannelMeter* meter = nullptr;
    unsigned blocks = 0, folded = 0;
    bool retired = false;

    Bridge(const IEffect::OpenEffectReturn& mq, int n, studio::ChannelMeter* m)
        : status(mq.statusMQ, false), input(mq.inputDataMQ, false), output(mq.outputDataMQ, false),
          port(n), scratch(n*12), meter(m) {}
    bool bind(IEffect::OpenEffectReturn& mq) {
        if (!status.isValid() || !input.isValid() || !output.isValid() ||
            !status.getEventFlagWord() ||
            EventFlag::createEventFlag(status.getEventFlagWord(), &event) || !port.bind(mq))
            return false;
        port.start({this, [](void* ctx, const float* src, float* dst, int n) {
            return static_cast<Bridge*>(ctx)->process(src, dst, n);
        }});
        return true;
    }
    bool process(const float* src, float* dst, int n) {
        std::lock_guard guard(audio);
        if (retired) return false;
        ++blocks;
        if (meter) meter->push(src, n);
        if (mix.a2dp) {
            auto path = bluetooth.prepare(src, n);
            if (path == studio::BluetoothRoute::Path::Direct) {
                bluetooth.finish(path, src, dst, n);
                return true;
            }
            const float* dolbyInput = src;
            if (path == studio::BluetoothRoute::Path::FadeToDirect) {
                std::fill_n(scratch.data(), n*12, 0.f);
                dolbyInput = scratch.data();
            }
            IEffect::Status reply{};
            bool ok = input.write(dolbyInput, n*12) && !event->wake(Port::ready) &&
                status.readBlocking(&reply, 1, 80000000) && !reply.status &&
                reply.fmqConsumed == n*12 && reply.fmqProduced == n*2 && output.read(dst, n*2);
            if (ok) bluetooth.finish(path, src, dst, n);
            return ok;
        }
        if (mix.enabled()) {
            std::copy_n(src, n*12, scratch.data());
            studio::SpeakerMix::fold(scratch.data(), n);
            src = scratch.data();
            ++folded;
        }
        IEffect::Status reply{};
        return input.write(src, n*12) && !event->wake(Port::ready) &&
            status.readBlocking(&reply, 1, 80000000) && !reply.status &&
            reply.fmqConsumed == n*12 && reply.fmqProduced == n*2 && output.read(dst, n*2);
    }
    ~Bridge() {
        port.stop = true;
        if (port.event) port.event->wake(Port::ready);
        if (port.worker.joinable()) port.worker.join();
        if (event) EventFlag::deleteEventFlag(&event);
    }
};

using Action = studio::SpeakerMix::Action;
static_assert(int(AudioDeviceType::OUT_DEVICE) == studio::SpeakerMix::kOutDevice);
static_assert(int(AudioDeviceType::OUT_HEADPHONE) == studio::SpeakerMix::kOutHeadphone);
static_assert(int(AudioDeviceType::OUT_HEADSET) == studio::SpeakerMix::kOutHeadset);
static_assert(int(AudioDeviceType::OUT_SPEAKER) == studio::SpeakerMix::kOutSpeaker);

Action update(studio::SpeakerMix& mix, const Parameter& p) {
    if (p.getTag() == Parameter::deviceDescription) {
        const auto& devices = p.get<Parameter::deviceDescription>();
        const bool single = devices.size() == 1;
        mix.setDevice(single, single ? int(devices[0].type) : 0,
                single ? std::string_view(devices[0].connection) : std::string_view{});
    } else if (p.getTag() == Parameter::specific) {
        const auto& s = p.get<Parameter::specific>();
        if (s.getTag() != Parameter::Specific::spatializer) return Action::Forward;
        const auto& spatial = s.get<Parameter::Specific::spatializer>();
        if (spatial.getTag() != Spatializer::vendor) return Action::Forward;
        std::optional<DefaultExtension> ext;
        if (!spatial.get<Spatializer::vendor>().extension.getParcelable(&ext) && ext)
            return mix.parameter(ext->bytes.data(), ext->bytes.size());
    }
    return Action::Forward;
}

class Adapter final : public IEffectDelegator {
    Effect original;
    std::mutex control;
    studio::ChannelMeter meter;
    studio::LiveEq live;
    std::unique_ptr<Bridge> bridge;
    Parameter::Common config;
    studio::SpeakerMix route;

    void negotiate(OpenEffectReturn* out) {
        const auto& b = config.input.base;
        auto expected = config.input;
        expected.base.channelMask = AudioChannelLayout::make<AudioChannelLayout::layoutMask>(3);
        if (config.input.frameCount > 0 && config.input.frameCount <= 4096 &&
            config.output == expected && b.sampleRate == 48000 && b.format.type == AudioFormatType::PCM &&
            b.format.pcm == PcmType::FLOAT_32_BIT &&
            b.channelMask == AudioChannelLayout::make<AudioChannelLayout::layoutMask>(0x2d63f)) {
            auto candidate = std::make_unique<Bridge>(*out, config.input.frameCount, &meter);
            candidate->mix = route;
            OpenEffectReturn mq;
            if (candidate->bind(mq)) {
                bridge = std::move(candidate);
                *out = std::move(mq);
            }
        }
    }

    // Keep servicing the original queues if the backend rejects the transition.
    Result transition(OpenEffectReturn* out) {
        std::lock_guard guard(control);
        std::unique_lock<std::mutex> block;
        if (bridge) block = std::unique_lock(bridge->audio);
        studio::LiveEq::Scope scope(live);
        auto result = out ? original->reopen(out) : original->close();
        if (!result.isOk()) return result;
        if (bridge) {
            bridge->retired = true;
            block.unlock();
            bridge.reset();
        }
        meter.reset();
        if (out) {
            route.bluetooth = 0;
            negotiate(out);
        } else {
            live.clear();
            route = {};
        }
        return result;
    }
public:
    explicit Adapter(const Effect& e) : IEffectDelegator(e), original(e) {}
    ~Adapter() override {
        bridge.reset();
        backend().destroy(original);
    }
    Result open(const Parameter::Common& c, const std::optional<Parameter::Specific>& specific,
                OpenEffectReturn* out) override {
        std::lock_guard guard(control);
        if (bridge) return Result::fromExceptionCode(EX_ILLEGAL_STATE);
        studio::LiveEq::Scope scope(live);
        auto result = original->open(c, specific, out);
        if (result.isOk()) {
            config = c;
            negotiate(out);
        }
        return result;
    }
    Result close() override { return transition(nullptr); }
    Result reopen(OpenEffectReturn* out) override { return transition(out); }
    Result setParameter(const Parameter& p) override {
        std::lock_guard guard(control);
        std::unique_lock<std::mutex> block;
        if (bridge) block = std::unique_lock(bridge->audio);
        auto next = route;
        auto action = update(next, p);
        if (action == Action::Invalid) return Result::fromExceptionCode(EX_ILLEGAL_ARGUMENT);
        studio::LiveEq::Scope scope(live);
        auto result = (action == Action::Local || action == Action::Bluetooth) ? Result::ok() : original->setParameter(p);
        if (result.isOk()) {
            if (p.getTag() == Parameter::common) config = p.get<Parameter::common>();
            if (next.speaker != route.speaker || next.profile != route.profile || action == Action::Local)
                __android_log_print(ANDROID_LOG_INFO, "StudioLFE", "speaker=%d profile=%d fold=%d include=%d",
                                    next.speaker, next.profile, next.enabled(), next.includeLfe);
            if (p.getTag() == Parameter::deviceDescription) {
                const auto& devices = p.get<Parameter::deviceDescription>();
                const bool single = devices.size() == 1;
                __android_log_print(ANDROID_LOG_INFO, "StudioBT", "dev=%zu type=%d conn=%s directRoute=%d",
                    devices.size(), single ? int(devices[0].type) : 0,
                    single ? studio::SpeakerMix::connectionLabel(devices[0].connection) : "", next.a2dp);
            }
            if (p.getTag() == Parameter::deviceDescription || action == Action::Bluetooth) {
                if (next.a2dp != route.a2dp || next.bluetooth != route.bluetooth || action == Action::Bluetooth)
                    __android_log_print(ANDROID_LOG_INFO, "StudioBT", "a2dp=%d source=%d direct=%u dolby=%u",
                        next.a2dp, next.bluetooth, bridge ? bridge->bluetooth.directBlocks : 0,
                        bridge ? bridge->bluetooth.dolbyBlocks : 0);
                if (bridge) {
                    if (action == Action::Bluetooth) bridge->bluetooth.renew(next.bluetooth);
                    else bridge->bluetooth = {};
                }
            }
            route = next;
            if (bridge) bridge->mix = route;
        }
        return result;
    }
    Result getParameter(const Parameter::Id& id, Parameter* out) override {
        const VendorExtension* ext = nullptr;
        if (id.getTag() == Parameter::Id::spatializerTag) {
            const auto& sp = id.get<Parameter::Id::spatializerTag>();
            if (sp.getTag() == Spatializer::Id::vendorExtensionTag)
                ext = &sp.get<Spatializer::Id::vendorExtensionTag>();
        } else if (id.getTag() == Parameter::Id::vendorEffectTag) {
            ext = &id.get<Parameter::Id::vendorEffectTag>();
        }
        if (ext) {
            std::optional<DefaultExtension> req;
            if (ext->extension.getParcelable(&req) || !req) return original->getParameter(id, out);
            auto key = studio::LiveEq::request(req->bytes.data(), req->bytes.size());
            if (key || studio::ChannelMeter::parseRequest(req->bytes.data(), req->bytes.size())) {
                if (!out) return Result::fromExceptionCode(EX_ILLEGAL_ARGUMENT);
                DefaultExtension rep;
                {
                    // Serialize peak consumption with other readers and resets.
                    // The audio processing thread never takes this control lock.
                    std::lock_guard guard(control);
                    if (key) {
                        bool ieq = bridge && route.profile >= 4 && route.profile <= 7;
                        live.reply(key, meter, rep.bytes, ieq ? backend().gains : nullptr);
                    } else meter.writeReply(rep.bytes);
                }
                VendorExtension v;
                if (v.extension.setParcelable(rep) != STATUS_OK)
                    return Result::fromExceptionCode(EX_ILLEGAL_STATE);
                *out = Parameter::make<Parameter::specific>(
                        Parameter::Specific::make<Parameter::Specific::vendorEffect>(v));
                return Result::ok();
            }
        }
        return original->getParameter(id, out);
    }
    Result command(CommandId id) override {
        std::lock_guard guard(control);
        studio::LiveEq::Scope scope(live);
        if (!bridge) return original->command(id);
        std::lock_guard block(bridge->audio);
        if (id == CommandId::START && bridge->port.stop)
            return Result::fromExceptionCode(EX_ILLEGAL_STATE);
        if (id == CommandId::STOP) {
            if (route.a2dp)
                __android_log_print(ANDROID_LOG_INFO, "StudioBT", "a2dp=%d source=%d direct=%u dolby=%u",
                    route.a2dp, route.bluetooth, bridge->bluetooth.directBlocks,
                    bridge->bluetooth.dolbyBlocks);
            __android_log_print(ANDROID_LOG_INFO, "StudioLFE", "blocks=%u folded=%u",
                                bridge->blocks, bridge->folded);
            bridge->blocks = bridge->folded = 0;
        }
        if (id == CommandId::STOP || id == CommandId::RESET) {
            bridge->bluetooth = {};
            route.bluetooth = 0;
            meter.reset();
        }
        return original->command(id);
    }
};
}

// The pinned renderer is a local dependency of this adapter. Observe its
// lifetime calls only. PCM processing and all parameter setters stay untouched.
extern "C" void* dap_cpdp_init(void* info, void* memory) {
    void* state = backend().init(info, memory);
    studio::LiveEq::initialized(state);
    return state;
}
extern "C" void dap_cpdp_shutdown(void* state) {
    studio::LiveEq::retiring(state);
    backend().shutdown(state);
}

extern "C" binder_exception_t queryEffect(const AudioUuid* id, Descriptor* out) {
    return backend().query ? backend().query(id, out) : EX_ILLEGAL_STATE;
}
extern "C" binder_exception_t createEffect(const AudioUuid* id, Effect* out) {
    if (!backend().init || !backend().shutdown) return EX_ILLEGAL_STATE;
    if (!id || !out || !backend().create || !backend().destroy) return EX_ILLEGAL_ARGUMENT;
    Effect e;
    int version = 0;
    if (backend().create(id, &e) != EX_NONE || !e) return EX_ILLEGAL_STATE;
    if (!e->getInterfaceVersion(&version).isOk() || version != IEffect::version) {
        backend().destroy(e);
        return EX_ILLEGAL_STATE;
    }
    *out = ndk::SharedRefBase::make<Adapter>(e);
    return EX_NONE;
}
extern "C" binder_exception_t destroyEffect(const Effect& e) {
    // The adapter releases the original when its last client goes away.
    return e ? EX_NONE : EX_ILLEGAL_ARGUMENT;
}
