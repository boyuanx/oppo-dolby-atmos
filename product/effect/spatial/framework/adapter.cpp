// Disposable AVD only. Fixed-position headphone path, no tracking sensor.
#include <aidl/android/hardware/audio/effect/BnEffect.h>
#include <aidl/android/hardware/audio/effect/BpEffect.h>
#include <aidl/android/hardware/audio/effect/DefaultExtension.h>
#include <android/log.h>
#include <dlfcn.h>
#include <cstring>

using namespace aidl::android::hardware::audio::effect;
using namespace aidl::android::media::audio::common;
using Effect = std::shared_ptr<IEffect>;
using Result = ndk::ScopedAStatus;
#include "relay.h"
#ifdef ROOMLAB_SESSION
extern "C" binder_exception_t querySessionEffect(const AudioUuid*, Descriptor*);
extern "C" binder_exception_t createSessionEffect(const AudioUuid*, Effect*);
#endif

namespace {
const AudioUuid stock{int(0xde4d6aaf), 0x4e9d, 0x473d, 0x8168, {0x4c, 0xe9, 0x2d, 0x50, 0xa6, 0x37}};
const AudioUuid route{0x779c2e03,0xbefa,0x4cd6,0xaa01,{0x41,0xef,0xab,0x51,0xc9,0x31}};

struct Library {
    void* handle = dlopen("libOplusSpatializerAidl.so", RTLD_NOW | RTLD_LOCAL);
    template<class T> T load(const char* name) {
        return handle ? reinterpret_cast<T>(dlsym(handle, name)) : nullptr;
    }
    binder_exception_t (*create)(const AudioUuid*, Effect*) =
        load<decltype(create)>("createEffect");
    binder_exception_t (*destroy)(const Effect&) = load<decltype(destroy)>("destroyEffect");
    binder_exception_t (*query)(const AudioUuid*, Descriptor*) =
        load<decltype(query)>("queryEffect");
};

Library& library() {
    static Library instance;
    return instance;
}

bool describe(Descriptor* d) {
    if (!library().query || library().query(&stock, d) != EX_NONE) return false;
    d->common.id.uuid = route;
    d->common.name = "RoomLab headphone endpoint";
    d->common.implementor = "Atmos EQ Lab";
#ifdef ROOMLAB_MEASURE
    d->common.flags.sourceMetadataIndication = true;
#endif
    auto off = Spatializer::make<Spatializer::headTrackingMode>(HeadTracking::Mode::DISABLED);
    auto mode = Spatializer::make<Spatializer::spatializationMode>(Spatialization::Mode::BINAURAL);
    auto none = Spatializer::make<Spatializer::spatializationLevel>(Spatialization::Level::NONE);
    auto multi = Spatializer::make<Spatializer::spatializationLevel>(Spatialization::Level::MULTICHANNEL);
    d->capability.range = Range::make<Range::spatializer>(
        std::vector<Range::SpatializerRange>{{none,multi},{mode,mode},{off,off}});
    return true;
}

// Hold the original implementation for destruction. Marshal all control
// calls through Binder, since the stock effect uses a different C++ ABI.
class Adapter final : public BnEffect {
    Effect local;
    std::shared_ptr<BpEffect> original;
    bool twelve = false;
    bool stockOnly = false;
    std::mutex lock;
    std::atomic<bool> stopped{false};
    std::unique_ptr<Relay> relay;
    static Result unsupported() { return Result::fromExceptionCode(EX_UNSUPPORTED_OPERATION); }
  public:
    explicit Adapter(Effect instance) : local(std::move(instance)),
        original(ndk::SharedRefBase::make<BpEffect>(local->asBinder())) {}
    ~Adapter() override {
        relay.reset();
        original.reset();
        library().destroy(local);
    }
    Result getDescriptor(Descriptor* out) override {
        return describe(out) ? Result::ok() : unsupported();
    }
    Result open(const Parameter::Common& c, const std::optional<Parameter::Specific>& specific,
                OpenEffectReturn* out) override {
        __android_log_print(ANDROID_LOG_INFO, "RoomLabFx", "open session=%d frames=%lld rate=%d",
                            c.session, (long long)c.input.frameCount, c.input.base.sampleRate);
        if (specific) return unsupported();
        std::lock_guard guard(lock);
        if (relay || stockOnly) return Result::fromExceptionCode(EX_ILLEGAL_STATE);
        twelve = c.input.base.channelMask ==
                AudioChannelLayout::make<AudioChannelLayout::layoutMask>(0x2d63f);
        auto inner = c;
#ifdef ROOMLAB_SMALL_BLOCKS
        inner.input.frameCount = inner.output.frameCount = 960;
#endif
        auto result = original->open(inner, std::nullopt, out);
        auto expected = c.input;
        expected.base.channelMask = AudioChannelLayout::make<AudioChannelLayout::layoutMask>(3);
#if defined(ROOMLAB_SESSION) && defined(ROOMLAB_STOCK_LEVEL)
        // Other player layouts stay on the original effect and its queues.
        if (result.isOk() && !twelve) {
            stockOnly = true;
            __android_log_print(ANDROID_LOG_INFO, "RoomLabFx", "stock queues for other layout");
            return result;
        }
#endif
        if (result.isOk() && twelve && c.output == expected && (c.input.frameCount == 4096 || c.input.frameCount == 960) &&
            c.input.base.sampleRate == 48000 && c.input.base.format.type == AudioFormatType::PCM &&
            c.input.base.format.pcm == PcmType::FLOAT_32_BIT) {
#if defined(ROOMLAB_SESSION) && defined(ROOMLAB_STOCK_LEVEL) && !defined(ROOMLAB_PIPELINE)
            // The direct relay's stock timeout exceeds this period. Leave the
            // original queues untouched before any relay binds their pointers.
            if (c.input.frameCount == 960) {
                stockOnly = true;
                __android_log_print(ANDROID_LOG_INFO, "RoomLabFx", "stock queues frames=960");
                return result;
            }
#endif
#if defined(ROOMLAB_VERIFIED) && defined(ROOMLAB_SESSION) && defined(ROOMLAB_STOCK_LEVEL)
            if (vendorRejected) {
                stockOnly = true;
                __android_log_print(ANDROID_LOG_INFO, "RoomLabFx", "stock queues after vendor rejection");
                return result;
            }
#endif
            if (!out->statusMQ.grantors.empty()) {
                auto next = std::make_unique<Relay>(*out, &stopped);
                OpenEffectReturn queues;
                if (next->bind(c, queues)) {
                    *out = std::move(queues);
                    relay = std::move(next);
                    __android_log_print(ANDROID_LOG_INFO, "RoomLabFx", "relay ready");
                }
            }
        }
#ifdef ROOMLAB_MODEL
        // The original queues have no lab attenuation. Never substitute them
        // for the trimmed relay if a format or queue negotiation fails.
        if (result.isOk() && !relay) {
            *out = {};
            original->close();
            return unsupported();
        }
#endif
        return result;
    }
    Result reopen(OpenEffectReturn* out) override {
        std::lock_guard guard(lock);
        if (stockOnly) return original->reopen(out);
#ifdef ROOMLAB_MODEL
        // This benchmark supports only fixed frame counts.
        // A route change must open a fresh instance.
        return unsupported();
#else
        // The framework keeps the relay's status queue, so the original can no longer serve it.
        if (relay) stopped = true;
        relay.reset();
        return original->reopen(out);
#endif
    }
    Result close() override {
        std::lock_guard guard(lock);
        relay.reset();
        auto result = original->close();
        if (result.isOk()) stockOnly = stopped = false;
        return result;
    }
    Result command(CommandId cmd) override {
        __android_log_print(ANDROID_LOG_INFO, "RoomLabFx", "command=%d", int(cmd));
        std::lock_guard guard(lock);
        if (relay) return relay->command(*original, cmd);
        return original->command(cmd);
    }
    Result getState(State* out) override {
        // The original still reports PROCESSING after the relay has failed.
        if (stopped) return Result::fromExceptionCode(EX_ILLEGAL_STATE);
        return original->getState(out);
    }
    Result setParameter(const Parameter& p) override {
        std::lock_guard guard(lock);
#ifdef ROOMLAB_SESSION
        if (relay && p.getTag() == Parameter::deviceDescription) {
            const auto& devices = p.get<Parameter::deviceDescription>();
#ifdef ROOMLAB_A2DP
            // Synthetic single-output test only. A generic A2DP device description
            // cannot distinguish the user's headphones from a Bluetooth speaker.
            bool eligible = devices.size() == 1 && devices[0].type == AudioDeviceType::OUT_DEVICE &&
                            devices[0].connection == "bt-a2dp";
#else
            bool eligible = devices.size() == 1 && devices[0].type == AudioDeviceType::OUT_HEADPHONE &&
                            devices[0].connection == "analog";
#endif
            auto result = relay->selectDevice(*original, p, eligible);
            __android_log_print(ANDROID_LOG_INFO, "RoomLabFx",
                "devices=%zu eligible=%d stockAccepted=%d", devices.size(), eligible, result.isOk());
            return result;
        }
#endif
#ifdef ROOMLAB_MEASURE
        if (p.getTag() == Parameter::sourceMetadata) {
            const auto& tracks = p.get<Parameter::sourceMetadata>().tracks;
            int music = 0;
            for (const auto& track : tracks)
                if (track.usage == AudioUsage::MEDIA && track.contentType == AudioContentType::MUSIC &&
                    track.channelMask == AudioChannelLayout::make<AudioChannelLayout::layoutMask>(0x2d63f))
                    ++music;
            __android_log_print(ANDROID_LOG_INFO, "RoomLabFx",
                "metadata tracks=%zu music714=%d", tracks.size(), music);
#ifdef ROOMLAB_ROUTE_GUARD
            if (relay && (tracks.size() != 1 || music != 1)) relay->routeChanged();
#endif
            return Result::ok();
        }
#endif
#ifdef ROOMLAB_MODEL
        if ((relay || stockOnly) && p.getTag() == Parameter::common) return unsupported();
#endif
#ifdef ROOMLAB_MODEL
        if (stockOnly && !twelve) return original->setParameter(p);
#else
        if (!twelve) return original->setParameter(p);
#endif
        if (p.getTag() == Parameter::specific) {
            const auto& s = p.get<Parameter::specific>();
            if (s.getTag() != Parameter::Specific::spatializer) return unsupported();
            const auto& v = s.get<Parameter::Specific::spatializer>();
            if (v.getTag() != Spatializer::spatializationLevel) return unsupported();
            __android_log_print(ANDROID_LOG_INFO, "RoomLabFx", "level=%d",
                                int(v.get<Spatializer::spatializationLevel>()));
#ifdef ROOMLAB_SESSION
            if (relay && v.get<Spatializer::spatializationLevel>() != Spatialization::Level::MULTICHANNEL)
                relay->routeChanged();
#endif
            // RoomLab has one synthetic 7.1.4 source. A phone cannot infer the
            // active track count from the mixer layout alone.
            if (twelve && v.get<Spatializer::spatializationLevel>() == Spatialization::Level::MULTICHANNEL) {
#ifdef ROOMLAB_ROUTE_GUARD
                // A level update during playback may mean the shared mix
                // changed. It cannot establish the identity of any player.
#ifdef ROOMLAB_MISSING_LEVEL
                __android_log_print(ANDROID_LOG_INFO, "RoomLabFx", "simulated missing level notification");
#else
                if (relay) relay->routeChanged();
#endif
#endif
                auto result = original->setParameter(p);
                if (!result.isOk()) return result;
                constexpr int32_t words[] = {0, 4, 4, 0x100100ba, 12};
                DefaultExtension ext;
                ext.bytes.resize(sizeof(words));
                memcpy(ext.bytes.data(), words, sizeof(words));
                VendorExtension vendor;
                if (vendor.extension.setParcelable(ext)) return unsupported();
                return original->setParameter(Parameter::make<Parameter::specific>(
                    Parameter::Specific::make<Parameter::Specific::spatializer>(
                        Spatializer::make<Spatializer::vendor>(vendor))));
            }
        }
        return original->setParameter(p);
    }
    Result getParameter(const Parameter::Id& id, Parameter* out) override {
        if (id.getTag() == Parameter::Id::spatializerTag) {
            const auto& tag = id.get<Parameter::Id::spatializerTag>();
            if (tag.getTag() != Spatializer::Id::commonTag) return unsupported();
            auto key = tag.get<Spatializer::Id::commonTag>();
            if (key != Spatializer::spatializationLevel && key != Spatializer::supportedChannelLayout)
                return unsupported();
        }
        return original->getParameter(id, out);
    }
};
}

extern "C" binder_exception_t queryEffect(const AudioUuid* id, Descriptor* out) {
#ifdef ROOMLAB_SESSION
    if (id && *id != route) return querySessionEffect(id, out);
#endif
    return id && *id == route && out && describe(out) ? EX_NONE : EX_ILLEGAL_ARGUMENT;
}
extern "C" binder_exception_t createEffect(const AudioUuid* id, Effect* out) {
#ifdef ROOMLAB_SESSION
    if (id && *id != route) return createSessionEffect(id, out);
#endif
    if (!id || !out || *id != route || !library().create || !library().destroy) return EX_ILLEGAL_ARGUMENT;
    Effect instance;
    if (library().create(&stock, &instance) != EX_NONE || !instance) return EX_ILLEGAL_STATE;
    *out = ndk::SharedRefBase::make<Adapter>(std::move(instance));
    return EX_NONE;
}
extern "C" binder_exception_t destroyEffect(const Effect& effect) {
    return effect && effect->close().isOk() ? EX_NONE : EX_ILLEGAL_STATE;
}
