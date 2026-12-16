#pragma once
#include <aidl/android/hardware/audio/effect/BpEffect.h>
#include <aidl/android/hardware/audio/effect/DefaultExtension.h>
#include <dlfcn.h>
#include <pthread.h>
#include <functional>

// Room-model startup can exhaust Android's default native thread stack.
class StockThread {
    pthread_t id{};
    bool running = false;
    std::function<void()> work;
  public:
    StockThread() = default;
    StockThread(const StockThread&) = delete;
    StockThread& operator=(const StockThread&) = delete;
    bool start(std::function<void()> fn) {
        pthread_attr_t attr;
        if (running || pthread_attr_init(&attr)) return false;
        work = std::move(fn);
        running = !pthread_attr_setstacksize(&attr, 4 * 1024 * 1024) &&
            !pthread_create(&id, &attr, [](void* ptr) -> void* {
                static_cast<StockThread*>(ptr)->work();
                return nullptr;
            }, this);
        pthread_attr_destroy(&attr);
        return running;
    }
    void join() {
        if (running) pthread_join(id, nullptr);
        running = false;
    }
    ~StockThread() { join(); }
};

// Private lab only. All FMQ work and effect lifecycle stay off the audio callback.
template<class Run>
static int withStock(Run run) {
    using namespace aidl::android::hardware::audio::effect;
    using namespace aidl::android::media::audio::common;
    constexpr int frames = 480;
    using Effect = std::shared_ptr<IEffect>;
    const AudioUuid id{int(0xde4d6aaf), 0x4e9d, 0x473d, 0x8168, {0x4c, 0xe9, 0x2d, 0x50, 0xa6, 0x37}};
    auto lib = dlopen("./libOplusSpatializerAidl.so", RTLD_NOW | RTLD_LOCAL);
    if (!lib) { puts(dlerror()); return 2; }
    auto create = reinterpret_cast<binder_exception_t (*)(const AudioUuid*, Effect*)>(
        dlsym(lib, "createEffect"));
    auto destroy = reinterpret_cast<binder_exception_t (*)(const Effect&)>(
        dlsym(lib, "destroyEffect"));
    Effect local;
    if (!create || !destroy || create(&id, &local) != EX_NONE || !local) return 3;
    // Marshal the AIDL contract even though this test runs in one process.
    auto binder = local->asBinder();
    if (!binder.get()) return 3;
    auto e = ndk::SharedRefBase::make<BpEffect>(binder);
    Parameter::Common common;
    common.session = 1;
    common.ioHandle = 1;
    common.input.frameCount = frames;
    common.input.base.sampleRate = 48000;
    common.input.base.channelMask = AudioChannelLayout::make<AudioChannelLayout::layoutMask>(0x2d63f);
    common.input.base.format.type = AudioFormatType::PCM;
    common.input.base.format.pcm = PcmType::FLOAT_32_BIT;
    common.output = common.input;
    common.output.base.channelMask = AudioChannelLayout::make<AudioChannelLayout::layoutMask>(3);
    IEffect::OpenEffectReturn mq;
    printf("probe=%d\n", getpid());
    State state{};
    int32_t version = 0;
    if (!ok(e->getInterfaceVersion(&version), "version") || version != 3) return 4;
    if (!ok(e->getState(&state), "initial state")) return 4;
    printf("initial=%d\n", int(state));
    if (!ok(e->open(common, std::nullopt, &mq), "open") ||
        !ok(e->getState(&state), "opened state")) return 4;
    printf("opened=%d\n", int(state));
    if (mq.statusMQ.grantors.empty() && !ok(e->reopen(&mq), "reopen")) return 4;
    AudioDeviceDescription hp;
    hp.type = AudioDeviceType::OUT_HEADPHONE;
    hp.connection = "analog";
    auto device = e->setParameter(Parameter::make<Parameter::deviceDescription>(
            std::vector<AudioDeviceDescription>{hp}));
    if (!device.isOk() && device.getExceptionCode() != EX_ILLEGAL_ARGUMENT) return 5;
    printf("headphone_selection=%d\n", device.isOk());
    auto level = e->setParameter(Parameter::make<Parameter::specific>(
            Parameter::Specific::make<Parameter::Specific::spatializer>(
                Spatializer::make<Spatializer::spatializationLevel>(
                    Spatialization::Level::MULTICHANNEL))));
    if (!level.isOk() && level.getExceptionCode() != EX_ILLEGAL_ARGUMENT) return 5;
    printf("multichannel_selection=%d\n", level.isOk());
    // The tested Oplus effect initializes its track count separately from the buffer mask.
    constexpr int32_t words[] = {0, 4, 4, 0x100100ba, 12};
    DefaultExtension ext;
    ext.bytes.resize(sizeof(words));
    memcpy(ext.bytes.data(), words, sizeof(words));
    VendorExtension v;
    if (!device.isOk() || !level.isOk() || v.extension.setParcelable(ext) ||
        !ok(e->setParameter(Parameter::make<Parameter::specific>(
            Parameter::Specific::make<Parameter::Specific::spatializer>(
                Spatializer::make<Spatializer::vendor>(v)))), "track layout")) return 5;
    Stream stream;
    auto describe = [](const char* name, const auto& desc) {
        printf("%s quantum=%d grants=%zu", name, desc.quantum, desc.grantors.size());
        for (auto& grant : desc.grantors) printf(" %lld", (long long)grant.extent);
        puts("");
    };
    describe("input", mq.inputDataMQ);
    describe("output", mq.outputDataMQ);
    describe("status", mq.statusMQ);
    if (!stream.bind(mq, samples, frames*2) || !ok(e->command(CommandId::START), "start")) return 6;
    // The first FMQ transaction initializes the room model. Complete it on
    // the control thread before publishing the stock path to the callback.
    auto silence = std::make_unique<float[]>(samples);
    int result = stream.process(silence.get(), 0) ? run(stream) : 7;
    if (!ok(e->command(CommandId::STOP), "stop") || !ok(e->close(), "close") ||
        destroy(local) != EX_NONE) return 9;
    return result;
}
