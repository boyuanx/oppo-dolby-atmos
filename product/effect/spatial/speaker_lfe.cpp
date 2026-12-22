// AIDL V3 spatializer input adapter for the pinned Xiaomi speaker endpoints.
#include "effect_port.h"
#include "speaker_lfe.h"
#include "bluetooth_route.h"
#include "live_eq.h"
#include "stereo_upmix.h"
#include "../tx_stereo.h"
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
    studio::LiveEq::OutputMode mode = handle ? reinterpret_cast<studio::LiveEq::OutputMode>(
            dlsym(handle, "dap_cpdp_output_mode_set")) : nullptr;
    studio::LiveEq::SurroundDecoder decoder = handle ? reinterpret_cast<studio::LiveEq::SurroundDecoder>(
            dlsym(handle, "dap_cpdp_surround_decoder_enable_set")) : nullptr;
    decltype(&queryEffect) query = handle ? reinterpret_cast<decltype(query)>(dlsym(handle, "queryEffect")) : nullptr;
    decltype(&createEffect) create = handle ? reinterpret_cast<decltype(create)>(dlsym(handle, "createEffect")) : nullptr;
    decltype(&destroyEffect) destroy = handle ? reinterpret_cast<decltype(destroy)>(dlsym(handle, "destroyEffect")) : nullptr;
};
const Backend& backend() {
    static Backend library;
    return library;
}

struct Queues {
    Fmq<IEffect::Status> status;
    Fmq<float> input, output;
    EventFlag* event = nullptr;

    explicit Queues(const IEffect::OpenEffectReturn& mq)
        : status(mq.statusMQ, false), input(mq.inputDataMQ, false), output(mq.outputDataMQ, false) {}
    ~Queues() { if (event) EventFlag::deleteEventFlag(&event); }
    bool bind() {
        return status.isValid() && input.isValid() && output.isValid() && status.getEventFlagWord() &&
            !EventFlag::createEventFlag(status.getEventFlagWord(), &event);
    }
    bool process(const float* src, int samples, float* dst, int frames, int timeout = 80000000) {
        IEffect::Status reply{};
        return input.write(src, samples) && !event->wake(Port::ready) &&
            status.readBlocking(&reply, 1, timeout) && !reply.status &&
            reply.fmqConsumed == samples && reply.fmqProduced == frames*2 && output.read(dst, frames*2);
    }
};

// One private 2-in/2-out Xiaomi instance per confirmed stereo selection.
// Construction, parameter changes and teardown stay on the control thread.
struct StereoEffect {
    Effect effect;
    studio::LiveEq live;
    studio::StereoUpmix mix;
    std::unique_ptr<Queues> queues;
    bool opened = false, running = false;
    enum State { Ready, Warming, Processing, Retired };
    std::atomic<State> state{Ready};

    bool start(const AudioUuid& id, Parameter::Common config, const Parameter& device, int hint) {
        studio::LiveEq::Scope scope(live);
        if (backend().create(&id, &effect) != EX_NONE || !effect) return false;
        config.input = config.output;
        IEffect::OpenEffectReturn mq;
        if (!effect->open(config, std::nullopt, &mq).isOk()) return false;
        opened = true;
        queues = std::make_unique<Queues>(mq);
        if (!queues->bind() || !effect->setParameter(device).isOk()) return false;
        auto level = Spatializer::make<Spatializer::spatializationLevel>(Spatialization::Level::MULTICHANNEL);
        if (!effect->setParameter(Parameter::make<Parameter::specific>(
                Parameter::Specific::make<Parameter::Specific::spatializer>(level))).isOk()) return false;
        int32_t words[] = {0, 4, 4, 0x100, studio::SpeakerMix::stereoProfile(hint)};
        DefaultExtension ext;
        ext.bytes.resize(sizeof(words));
        std::memcpy(ext.bytes.data(), words, sizeof(words));
        VendorExtension v;
        if (v.extension.setParcelable(ext) != STATUS_OK ||
            !effect->setParameter(Parameter::make<Parameter::specific>(
                Parameter::Specific::make<Parameter::Specific::spatializer>(
                    Spatializer::make<Spatializer::vendor>(v)))).isOk()) return false;
        running = effect->command(CommandId::START).isOk();
        // Profile 4 supplies IEQ without Leveler or Surround boost. Mobile
        // must never feed its processed stereo through a second virtualizer.
        return running && (!studio::SpeakerMix::mobileIeq(hint) ||
                live.mobileIeq(backend().mode, backend().decoder));
    }
    ~StereoEffect() {
        studio::LiveEq::Scope scope(live);
        if (running) effect->command(CommandId::STOP);
        if (opened) effect->close();
        if (effect) backend().destroy(effect);
    }
    bool process(const float* src, float* scratch, float* dst, int frames) {
        if (state == Retired) return false;
        if (!mix.process(src, scratch, dst, frames, [this](float* in, float* out, int n) {
                return queues->process(in, 2*n, out, n, 20000000);
            })) {
            state = Retired; // Never consume a late or malformed reply.
            return false;
        }
        state = mix.audible() ? Processing : Warming;
        return true;
    }
};

struct Bridge {
    Queues original;
    std::unique_ptr<StereoEffect> stereo;
    studio::UpmixTail tail;
    Port port;
    std::vector<float> scratch;
    std::mutex audio;
    studio::SpeakerMix mix;
    studio::BluetoothRoute bluetooth;
    atmos::TxStereo mobile;
    studio::ChannelMeter* meter = nullptr;
    unsigned blocks = 0, folded = 0;
    bool retired = false, pendingReopen = false;

    Bridge(const IEffect::OpenEffectReturn& mq, int n, studio::ChannelMeter* m)
        : original(mq), port(n), scratch(n*12), meter(m) {}
    bool bind(IEffect::OpenEffectReturn& mq) {
        if (!original.bind() || !port.bind(mq)) return false;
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
            using Path = studio::BluetoothRoute::Path;
            if (path == Path::StereoEffect) {
                if (stereo && stereo->process(src, scratch.data(), dst, n)) {
                    if (studio::SpeakerMix::mobileIeq(mix.bluetooth)) ++bluetooth.mobileIeqBlocks;
                    else ++bluetooth.upmixBlocks;
                    // Apply Mobile after IEQ's dry/wet gain matching.
                    if (studio::SpeakerMix::postMobile(mix.bluetooth)) mobile.process(dst, n);
                    tail.finish(stereo->mix.audible(), dst, n);
                    return true;
                }
                ++bluetooth.directBlocks;
                if (studio::SpeakerMix::postMobile(mix.bluetooth)) {
                    // IEQ failed. Keep Mobile on the manual stereo fallback
                    // without ever enabling a second copy in the insert.
                    bluetooth.finish(Path::Direct, src, dst, n);
                    mobile.process(dst, n);
                    tail.finish(false, dst, n);
                    return true;
                }
                path = Path::Direct;
            } else {
                if (studio::SpeakerMix::postMobile(mix.bluetooth)) mobile.reset();
                if (stereo && stereo->state != StereoEffect::Ready) stereo->state = StereoEffect::Retired;
            }
            if (path != Path::Direct) {
                const float* dolbyInput = src;
                if (path == Path::FadeToDirect) {
                    std::fill_n(scratch.data(), n*12, 0.f);
                    dolbyInput = scratch.data();
                }
                if (!original.process(dolbyInput, n*12, dst, n)) return false;
            }
            bluetooth.finish(path, src, dst, n);
            tail.finish(false, dst, n);
            return true;
        }
        if (mix.enabled()) {
            std::copy_n(src, n*12, scratch.data());
            studio::SpeakerMix::fold(scratch.data(), n);
            src = scratch.data();
            ++folded;
        }
        return original.process(src, n*12, dst, n);
    }
    // Read under the control lock. Only the worker changes the atomic state.
    int activeStereo() const {
        if (port.stop || !stereo || stereo->state != StereoEffect::Processing || !bluetooth.fresh())
            return -1;
        return mix.bluetooth;
    }
    ~Bridge() {
        port.stop = true;
        if (port.event) port.event->wake(Port::ready);
        if (port.worker.joinable()) port.worker.join();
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
    AudioUuid uuid;
    Parameter device;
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
    Adapter(const Effect& e, const AudioUuid& id) : IEffectDelegator(e), original(e), uuid(id) {}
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
        auto next = route;
        auto action = update(next, p);
        if (action == Action::Invalid) return Result::fromExceptionCode(EX_ILLEGAL_ARGUMENT);
        // Prepare a replacement without holding up the audio thread. Swap
        // between blocks and destroy the previous instance after unlocking.
        std::unique_ptr<StereoEffect> replacement;
        bool replace = false;
        if (bridge && action == Action::Bluetooth) {
            const bool stereo = studio::SpeakerMix::stereoEffect(next.bluetooth);
            const bool edit = studio::SpeakerMix::postMobile(next.bluetooth) &&
                              studio::SpeakerMix::postMobile(route.bluetooth);
            replace = !stereo || (!edit && next.bluetooth != route.bluetooth) || !bridge->stereo ||
                    bridge->stereo->state == StereoEffect::Retired || !bridge->bluetooth.fresh();
            if (stereo && replace && !bridge->pendingReopen) {
                replacement = std::make_unique<StereoEffect>();
                if (!replacement->start(uuid, config, device, next.bluetooth)) {
                    __android_log_print(ANDROID_LOG_WARN, "StudioBT", "stereo renderer unavailable");
                    replacement.reset();
                }
            }
        }
        std::unique_lock<std::mutex> block;
        if (bridge) block = std::unique_lock(bridge->audio);
        if (bridge && action == Action::Bluetooth && studio::SpeakerMix::postMobile(next.bluetooth)) {
            if (!bridge->mobile.adjust((next.bluetooth >> 2) & 3, next.bluetooth & 3))
                return Result::fromExceptionCode(EX_ILLEGAL_STATE);
        }
        studio::LiveEq::Scope scope(live);
        auto result = (action == Action::Local || action == Action::Bluetooth) ? Result::ok() : original->setParameter(p);
        if (result.isOk()) {
            if (p.getTag() == Parameter::common) {
                if (bridge && config != p.get<Parameter::common>()) {
                    // Only reopen negotiates and validates the new queue layout.
                    bridge->pendingReopen = true;
                    replacement.swap(bridge->stereo);
                    if (studio::SpeakerMix::stereoEffect(next.bluetooth)) {
                        bridge->bluetooth.renew(0);
                        next.bluetooth = 0;
                    }
                }
                config = p.get<Parameter::common>();
            }
            if (next.speaker != route.speaker || next.profile != route.profile || action == Action::Local)
                __android_log_print(ANDROID_LOG_INFO, "StudioLFE", "speaker=%d profile=%d fold=%d include=%d",
                                    next.speaker, next.profile, next.enabled(), next.includeLfe);
            if (p.getTag() == Parameter::deviceDescription) {
                device = p;
                const auto& devices = p.get<Parameter::deviceDescription>();
                const bool single = devices.size() == 1;
                __android_log_print(ANDROID_LOG_INFO, "StudioBT", "dev=%zu type=%d conn=%s directRoute=%d",
                    devices.size(), single ? int(devices[0].type) : 0,
                    single ? studio::SpeakerMix::connectionLabel(devices[0].connection) : "", next.a2dp);
            }
            if (p.getTag() == Parameter::deviceDescription || action == Action::Bluetooth) {
                if (next.a2dp != route.a2dp || next.bluetooth != route.bluetooth || action == Action::Bluetooth)
                    __android_log_print(ANDROID_LOG_INFO, "StudioBT", "a2dp=%d source=%d direct=%u dolby=%u upmix=%u mobileIeq=%u",
                        next.a2dp, next.bluetooth, bridge ? bridge->bluetooth.directBlocks : 0,
                        bridge ? bridge->bluetooth.dolbyBlocks : 0, bridge ? bridge->bluetooth.upmixBlocks : 0,
                        bridge ? bridge->bluetooth.mobileIeqBlocks : 0);
                if (bridge) {
                    if (action == Action::Bluetooth) {
                        if (replace) replacement.swap(bridge->stereo);
                        bridge->bluetooth.renew(next.bluetooth);
                    } else {
                        replacement.swap(bridge->stereo);
                        bridge->bluetooth = {};
                        bridge->tail = {};
                    }
                }
            }
            if (bridge && studio::SpeakerMix::postMobile(route.bluetooth) &&
                    !studio::SpeakerMix::postMobile(next.bluetooth)) bridge->mobile.reset();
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
            bool status = studio::StereoUpmix::request(req->bytes.data(), req->bytes.size());
            if (key || status || studio::ChannelMeter::parseRequest(req->bytes.data(), req->bytes.size())) {
                if (!out) return Result::fromExceptionCode(EX_ILLEGAL_ARGUMENT);
                DefaultExtension rep;
                {
                    // Serialize peak consumption with other readers and resets.
                    // The audio processing thread never takes this control lock.
                    std::lock_guard guard(control);
                    int active = bridge ? bridge->activeStereo() : -1;
                    if (status) {
                        studio::StereoUpmix::reply(rep.bytes, active);
                    } else if (key) {
                        bool stereo = studio::SpeakerMix::stereoEffect(route.bluetooth);
                        bool ieq = stereo ? active >= studio::SpeakerMix::kUpmix + 4
                                         : bridge && route.profile >= 4 && route.profile <= 7;
                        auto& owner = active >= 0 ? bridge->stereo->live : live;
                        owner.reply(key, meter, rep.bytes, ieq ? backend().gains : nullptr);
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
        std::unique_ptr<StereoEffect> previous;
        std::lock_guard block(bridge->audio);
        if (id == CommandId::START && bridge->port.stop)
            return Result::fromExceptionCode(EX_ILLEGAL_STATE);
        if (id == CommandId::STOP) {
            if (route.a2dp)
                __android_log_print(ANDROID_LOG_INFO, "StudioBT", "a2dp=%d source=%d direct=%u dolby=%u upmix=%u mobileIeq=%u",
                    route.a2dp, route.bluetooth, bridge->bluetooth.directBlocks,
                    bridge->bluetooth.dolbyBlocks, bridge->bluetooth.upmixBlocks, bridge->bluetooth.mobileIeqBlocks);
            __android_log_print(ANDROID_LOG_INFO, "StudioLFE", "blocks=%u folded=%u",
                                bridge->blocks, bridge->folded);
            bridge->blocks = bridge->folded = 0;
        }
        if (id == CommandId::STOP || id == CommandId::RESET) {
            previous.swap(bridge->stereo);
            bridge->mobile.reset();
            bridge->bluetooth = {};
            bridge->tail = {};
            bridge->mix.bluetooth = route.bluetooth = 0;
            meter.reset();
        }
        return original->command(id);
    }
};
}

// The pinned renderer is a local dependency of this adapter. Observe its
// lifetime calls to bind live meters and the private Mobile IEQ controls.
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
    *out = ndk::SharedRefBase::make<Adapter>(e, *id);
    return EX_NONE;
}
extern "C" binder_exception_t destroyEffect(const Effect& e) {
    // The adapter releases the original when its last client goes away.
    return e ? EX_NONE : EX_ILLEGAL_ARGUMENT;
}
