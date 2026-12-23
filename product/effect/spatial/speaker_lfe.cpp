// AIDL V3 spatializer input adapter for the pinned Xiaomi speaker endpoints.
#include "effect_port.h"
#include "speaker_lfe.h"
#include "bluetooth_route.h"
#include "live_eq.h"
#include "renderer_fallback.h"
#include "renderer_worker.h"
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

// Studio adapter ABI version and capability bits, read from PT_NOTE by SpatialProfile.
// Bits 0–5: speaker switches, multichannel routing, meters, live EQ, stereo profiles, post-Mobile.
asm(".pushsection .note.studio.adapter,\"a\",@note\n"
    ".balign 4\n"
    ".long 7, 8, 0x53545544\n"
    ".asciz \"Studio\"\n"
    ".balign 4\n"
    ".long 1, 0x3f\n"
    ".popsection\n");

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
// Control calls into the renderer library run one at a time, whichever thread
// or instance makes them. Audio processing and getState stay outside.
// Lock order: Adapter::control, vendorControl, Bridge::audio.
studio::VendorLock vendorControl;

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
    bool drain() { return studio::drainQueues<IEffect::Status>(status, input, output); }
};

// One private 2-in/2-out Xiaomi instance per confirmed stereo selection.
// Setup and teardown run on the adapter's RendererWorker thread. LiveEq binds
// the instance through that thread's scope. Each library call takes the vendor
// lock on its own, so the framework never waits for more than one of them.
struct StereoRequest {
    AudioUuid id;
    Parameter::Common config;
    Parameter device;
    int hint;
};
struct StereoEffect {
    Effect effect;
    studio::LiveEq live;
    studio::StereoUpmix mix;
    std::unique_ptr<Queues> queues;
    bool opened = false, running = false;
    enum State { Ready, Warming, Processing, Retired, Failed };
    std::atomic<State> state{Ready};

    template<class Cancelled>
    bool start(const StereoRequest& request, Cancelled cancelled) {
        const int hint = request.hint;
        studio::LiveEq::Scope scope(live);
        auto set = [&](const Parameter& p) {
            return !cancelled() && vendorControl.yielding([&] { return effect->setParameter(p); }).isOk();
        };
        if (cancelled() || vendorControl.yielding([&] { return backend().create(&request.id, &effect); }) != EX_NONE ||
            !effect || cancelled()) return false;
        auto config = request.config;
        config.input = config.output;
        IEffect::OpenEffectReturn mq;
        if (!vendorControl.yielding([&] { return effect->open(config, std::nullopt, &mq); }).isOk()) return false;
        opened = true;
        queues = std::make_unique<Queues>(mq);
        if (!queues->bind() || !set(request.device)) return false;
        auto level = Spatializer::make<Spatializer::spatializationLevel>(Spatialization::Level::MULTICHANNEL);
        if (!set(Parameter::make<Parameter::specific>(
                Parameter::Specific::make<Parameter::Specific::spatializer>(level)))) return false;
        int32_t words[] = {0, 4, 4, 0x100, studio::SpeakerMix::stereoProfile(hint)};
        DefaultExtension ext;
        ext.bytes.resize(sizeof(words));
        std::memcpy(ext.bytes.data(), words, sizeof(words));
        VendorExtension v;
        if (v.extension.setParcelable(ext) != STATUS_OK ||
            !set(Parameter::make<Parameter::specific>(
                Parameter::Specific::make<Parameter::Specific::spatializer>(
                    Spatializer::make<Spatializer::vendor>(v)))) || cancelled()) return false;
        running = vendorControl.yielding([&] { return effect->command(CommandId::START); }).isOk();
        // Profile 4 supplies IEQ without Leveler or Surround boost. Mobile
        // must never feed its processed stereo through a second virtualizer.
        return running && (!studio::SpeakerMix::mobileIeq(hint) ||
                vendorControl.yielding([&] { return live.mobileIeq(backend().mode, backend().decoder); }));
    }
    ~StereoEffect() {
        studio::LiveEq::Scope scope(live);
        if (running) vendorControl.yielding([&] { return effect->command(CommandId::STOP); });
        if (opened) vendorControl.yielding([&] { return effect->close(); });
        if (effect) vendorControl.yielding([&] { return backend().destroy(effect); });
    }
    bool process(const float* src, float* scratch, float* dst, int frames) {
        if (state >= Retired) return false;
        if (!mix.process(src, scratch, dst, frames, [this](float* in, float* out, int n) {
                return queues->process(in, 2*n, out, n, 20000000);
            })) {
            state = Failed; // Never consume a late or malformed reply.
            return false;
        }
        state = mix.audible() ? Processing : Warming;
        return true;
    }
};

struct Bridge {
    Queues original;
    studio::RendererFallback renderer;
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
    bool retired = false, pendingReopen = false, halted = false;
    std::atomic<bool> rejected{false}; // Surround PCM overruled the stereo request.

    Bridge(const IEffect::OpenEffectReturn& mq, int n, studio::ChannelMeter* m,
           const std::shared_ptr<PortStatus>& status, std::atomic<bool>* stopped)
        : original(mq), port(n, status, stopped), scratch(n*12), meter(m) {}
    bool bind(IEffect::OpenEffectReturn& mq) {
        // A reply that missed its deadline outlives the previous bridge.
        if (!original.bind() || !original.drain() || !port.bind(mq)) return false;
        port.start({this, [](void* ctx, const float* src, float* dst, int n) {
            return static_cast<Bridge*>(ctx)->process(src, dst, n);
        }});
        return true;
    }
    void render(const float* input, const float* src, float* dst, int n) {
        const bool failed = renderer.failed();
        renderer.process(input, src, dst, n, [this](const float* in, float* out, int frames) {
            return original.process(in, frames*12, out, frames);
        });
        if (!failed && renderer.failed())
            __android_log_print(ANDROID_LOG_WARN, "StudioLFE", "renderer stopped answering, folding to stereo");
    }
    bool process(const float* src, float* dst, int n) {
        std::lock_guard guard(audio);
        if (retired) return false;
        ++blocks;
        if (meter) meter->push(src, n);
        if (mix.a2dp) {
            auto path = bluetooth.prepare(src, n);
            using Path = studio::BluetoothRoute::Path;
            // A renewal does not clear the verdict. Front-only PCM has to.
            if (!bluetooth.hinted()) rejected = true;
            else if (path != Path::Dolby && path != Path::BlendToDolby) rejected = false;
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
                if (stereo && (stereo->state == StereoEffect::Warming || stereo->state == StereoEffect::Processing))
                    stereo->state = StereoEffect::Retired;
            }
            if (path != Path::Direct) {
                const float* dolbyInput = src;
                if (path == Path::FadeToDirect) {
                    std::fill_n(scratch.data(), n*12, 0.f);
                    dolbyInput = scratch.data();
                }
                render(dolbyInput, src, dst, n);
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
        render(src, src, dst, n);
        return true;
    }
    // Read under the control lock. Only the worker changes the atomic state.
    int activeStereo() const {
        if (port.failed || !stereo || stereo->state != StereoEffect::Processing || !bluetooth.fresh())
            return -1;
        return mix.bluetooth;
    }
    // Whether the requested stereo renderer can still become audible.
    bool pendingStereo(bool building) const {
        if (rejected || !studio::SpeakerMix::stereoEffect(mix.bluetooth) || !bluetooth.fresh()) return false;
        return building || pendingReopen || (stereo && stereo->state < StereoEffect::Retired);
    }
    ~Bridge() { port.join(); }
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
    // Set once this adapter can no longer answer the framework's status queue.
    // Outlives every port, so getState can read it without a lock.
    std::atomic<bool> stopped{false};
    // Present from open to close if the framework writes to our queues.
    std::shared_ptr<PortStatus> status;
    std::unique_ptr<Bridge> bridge;
    Parameter::Common config;
    studio::SpeakerMix route;
    bool building = false, stereoFailed = false;
    studio::RendererWorker<StereoEffect, StereoRequest> builder{this, installed};

    static bool supported(const Parameter::Common& c) {
        const auto& b = c.input.base;
        auto expected = c.input;
        expected.base.channelMask = AudioChannelLayout::make<AudioChannelLayout::layoutMask>(3);
        return c.input.frameCount > 0 && c.input.frameCount <= 4096 &&
            c.output == expected && b.sampleRate == 48000 && b.format.type == AudioFormatType::PCM &&
            b.format.pcm == PcmType::FLOAT_32_BIT &&
            b.channelMask == AudioChannelLayout::make<AudioChannelLayout::layoutMask>(0x2d63f);
    }

    bool negotiate(OpenEffectReturn* out) {
        if (!supported(config)) return false;
        auto shared = status ? status : std::make_shared<PortStatus>();
        auto candidate = std::make_unique<Bridge>(*out, config.input.frameCount, &meter, shared, &stopped);
        candidate->mix = route;
        stopped = false;
        OpenEffectReturn mq;
        if (!candidate->bind(mq)) return false;
        status = std::move(shared);
        bridge = std::move(candidate);
        *out = std::move(mq);
        return true;
    }

    static bool sameRenderer(int a, int b) {
        return a == b || (studio::SpeakerMix::postMobile(a) && studio::SpeakerMix::postMobile(b));
    }

    // Requires the control lock. Never waits for the worker.
    void cancelBuild() {
        builder.cancel();
        building = false;
    }

    // RendererWorker callback, on its own thread. Swap between audio blocks.
    static void installed(void* ctx, unsigned id, std::unique_ptr<StereoEffect>& built) {
        auto& self = *static_cast<Adapter*>(ctx);
        std::lock_guard guard(self.control);
        if (!self.builder.current(id)) return;
        self.building = false;
        if (!built) {
            self.stereoFailed = true;
            __android_log_print(ANDROID_LOG_WARN, "StudioBT", "stereo renderer unavailable");
            return;
        }
        if (!self.bridge) return;
        std::lock_guard block(self.bridge->audio);
        built.swap(self.bridge->stereo);
    }

    // Keep servicing the original queues if the backend rejects the transition.
    Result transition(OpenEffectReturn* out) {
        std::lock_guard guard(control);
        cancelBuild();
        std::lock_guard vendor(vendorControl);
        std::unique_lock<std::mutex> block;
        if (bridge) block = std::unique_lock(bridge->audio);
        studio::LiveEq::Scope scope(live);
        // Reopen may keep the data queues. Leave no request in them for a
        // renderer that wakes late.
        if (bridge && out) bridge->original.drain();
        auto result = out ? original->reopen(out) : original->close();
        if (!result.isOk()) return result;
        if (bridge) {
            bridge->retired = true;
            builder.retire(std::move(bridge->stereo));
            block.unlock();
            bridge.reset();
        }
        meter.reset();
        if (out) {
            route.bluetooth = 0;
            // After open the framework only replaces its data queues. Stay with
            // whichever side owns the status queue it is waiting on.
            if (status && !negotiate(out)) {
                stopped = true;
                return Result::fromExceptionCode(EX_ILLEGAL_STATE);
            }
        } else {
            live.clear();
            route = {};
            status.reset();
            stopped = false;
        }
        return result;
    }
public:
    Adapter(const Effect& e, const AudioUuid& id) : IEffectDelegator(e), original(e), uuid(id) {}
    ~Adapter() override {
        {
            std::lock_guard guard(control);
            cancelBuild();
            if (bridge) {
                std::lock_guard block(bridge->audio);
                builder.retire(std::move(bridge->stereo));
            }
        }
        builder.finish();
        bridge.reset();
        std::lock_guard vendor(vendorControl);
        backend().destroy(original);
    }
    Result open(const Parameter::Common& c, const std::optional<Parameter::Specific>& specific,
                OpenEffectReturn* out) override {
        std::lock_guard guard(control);
        if (status) return Result::fromExceptionCode(EX_ILLEGAL_STATE);
        std::lock_guard vendor(vendorControl);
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
    // AOSP asks before every block, then waits for the reply without a timeout.
    // The original still reports PROCESSING after our port has failed.
    Result getState(State* out) override {
        if (stopped) return Result::fromExceptionCode(EX_ILLEGAL_STATE);
        return original->getState(out);
    }
    Result setParameter(const Parameter& p) override {
        std::lock_guard guard(control);
        auto next = route;
        auto action = update(next, p);
        if (action == Action::Invalid) return Result::fromExceptionCode(EX_ILLEGAL_ARGUMENT);
        const bool local = action == Action::Local || action == Action::Bluetooth;
        const bool reconfigured = p.getTag() == Parameter::common && config != p.get<Parameter::common>();
        // The framework stays on our status queue until close, so there is no
        // way back to the original queues for a layout the bridge cannot carry.
        if (status && reconfigured && !supported(p.get<Parameter::common>()))
            return Result::fromExceptionCode(EX_ILLEGAL_ARGUMENT);
        if (p.getTag() == Parameter::deviceDescription || reconfigured) cancelBuild();
        // The framework's audio thread waits for this call. Leave creating and
        // destroying stereo renderers to the worker. Direct stereo plays meanwhile.
        bool replace = false, build = false;
        if (bridge && action == Action::Bluetooth) {
            const bool stereo = studio::SpeakerMix::stereoEffect(next.bluetooth);
            const bool same = sameRenderer(next.bluetooth, route.bluetooth);
            replace = !stereo || !same || !bridge->stereo ||
                    bridge->stereo->state >= StereoEffect::Retired || !bridge->bluetooth.fresh();
            // A retry keeps reporting the failure until it becomes audible.
            if (!stereo || !same || bridge->activeStereo() >= 0) stereoFailed = false;
            else if (bridge->stereo && bridge->stereo->state == StereoEffect::Failed) stereoFailed = true;
            // Lease renewals arrive while the first request is still in progress.
            build = replace && stereo && !(same && building) && !bridge->pendingReopen;
        }
        std::unique_lock vendor(vendorControl, std::defer_lock);
        if (!local) vendor.lock();
        std::unique_ptr<StereoEffect> previous;
        std::unique_lock<std::mutex> block;
        if (bridge) block = std::unique_lock(bridge->audio);
        if (bridge && action == Action::Bluetooth && studio::SpeakerMix::postMobile(next.bluetooth)) {
            if (!bridge->mobile.adjust((next.bluetooth >> 2) & 3, next.bluetooth & 3))
                return Result::fromExceptionCode(EX_ILLEGAL_STATE);
        }
        studio::LiveEq::Scope scope(live);
        auto result = local ? Result::ok() : original->setParameter(p);
        if (result.isOk()) {
            if (p.getTag() == Parameter::common) {
                if (bridge && reconfigured) {
                    // The original has dropped its data queues and signals its own
                    // event word, which the framework never sees. Ask for the reopen
                    // on the word it holds. That happens before the next block.
                    bridge->pendingReopen = true;
                    status->event->wake(Port::update);
                    previous.swap(bridge->stereo);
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
                        if (!sameRenderer(next.bluetooth, route.bluetooth) || !bridge->bluetooth.fresh())
                            bridge->rejected = false;
                        if (replace) previous.swap(bridge->stereo);
                        bridge->bluetooth.renew(next.bluetooth);
                    } else {
                        previous.swap(bridge->stereo);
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
        if (block) block.unlock();
        builder.retire(std::move(previous));
        if (build) {
            builder.request({uuid, config, device, next.bluetooth});
            building = true;
        } else if (!studio::SpeakerMix::stereoEffect(route.bluetooth)) cancelBuild();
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
                        if (active >= 0) stereoFailed = false;
                        studio::StereoUpmix::reply(rep.bytes, studio::StereoUpmix::status(
                                active, bridge && bridge->pendingStereo(building), stereoFailed));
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
        const bool halt = id == CommandId::STOP || id == CommandId::RESET;
        if (halt) cancelBuild();
        if (id == CommandId::START && stopped) return Result::fromExceptionCode(EX_ILLEGAL_STATE);
        std::lock_guard vendor(vendorControl);
        studio::LiveEq::Scope scope(live);
        if (!bridge) return original->command(id);
        std::lock_guard block(bridge->audio);
        // Give a stopped renderer another chance on clean queues, instead of
        // folding until the output is closed.
        const bool recover = id == CommandId::START && bridge->halted && bridge->renderer.failed();
        if (recover) bridge->original.drain();
        if (id == CommandId::STOP) {
            if (route.a2dp)
                __android_log_print(ANDROID_LOG_INFO, "StudioBT", "a2dp=%d source=%d direct=%u dolby=%u upmix=%u mobileIeq=%u",
                    route.a2dp, route.bluetooth, bridge->bluetooth.directBlocks,
                    bridge->bluetooth.dolbyBlocks, bridge->bluetooth.upmixBlocks, bridge->bluetooth.mobileIeqBlocks);
            __android_log_print(ANDROID_LOG_INFO, "StudioLFE", "blocks=%u folded=%u",
                                bridge->blocks, bridge->folded);
            bridge->blocks = bridge->folded = 0;
        }
        if (halt) {
            builder.retire(std::move(bridge->stereo));
            bridge->mobile.reset();
            bridge->bluetooth = {};
            bridge->tail = {};
            bridge->mix.bluetooth = route.bluetooth = 0;
            meter.reset();
        }
        auto result = original->command(id);
        if (result.isOk()) {
            bridge->halted = halt;
            if (recover && bridge->original.drain()) bridge->renderer.recover();
        }
        return result;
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
    std::lock_guard vendor(vendorControl);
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
