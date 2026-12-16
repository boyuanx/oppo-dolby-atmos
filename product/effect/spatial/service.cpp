// One private AIDL effect per worker. The parent supplies both FDs at exec.
#include <aidl/android/hardware/audio/effect/IEffect.h>
#include <aidl/android/hardware/audio/effect/DefaultExtension.h>
#include <aidl/local/audio/BnSpatializer.h>
#include <android/log.h>
#include <mutex>
#include <binder_rpc_unstable.hpp>
#include <cerrno>
#include <cstdio>
#include <cstring>
#include <dlfcn.h>
#include <unistd.h>

using namespace aidl::android::hardware::audio::effect;
using aidl::android::media::audio::common::AudioUuid;
using Effect = std::shared_ptr<IEffect>;
using Destroy = binder_exception_t (*)(const Effect&);
Effect makeReference();

using namespace aidl::android::media::audio::common;
using Status = ndk::ScopedAStatus;
#include "../dap/profile.h"

class SpatializerService final : public aidl::local::audio::BnSpatializer {
    Effect effect;
    const bool vendor;
    std::mutex mutex;
    bool opened = false;
    bool running = false;

    static Status invalid() { return Status::fromExceptionCode(EX_ILLEGAL_ARGUMENT); }
    static Status wrongState() { return Status::fromExceptionCode(EX_ILLEGAL_STATE); }

  public:
    SpatializerService(Effect e, bool v) : effect(std::move(e)), vendor(v) {}
    ~SpatializerService() override {
        if (running) effect->command(CommandId::STOP);
        if (opened) effect->close();
    }

    Status getName(std::string* name) override {
        std::lock_guard lock(mutex);
        Descriptor d;
        auto rc = effect->getDescriptor(&d);
        if (rc.isOk()) *name = d.common.name;
        return rc;
    }

    Status open(int rate, int nc, IEffect::OpenEffectReturn* out) override {
        std::lock_guard lock(mutex);
        if (opened) return wrongState();
        if (rate != 48000 || (nc != 2 && nc != 12)) return invalid();
        Parameter::Common c;
        c.session = c.ioHandle = 1;
        c.input.frameCount = 480;
        c.input.base.sampleRate = 48000;
        c.input.base.channelMask = AudioChannelLayout::make<AudioChannelLayout::layoutMask>(nc == 2 ? 3 : 0x2d63f);
        c.input.base.format.type = AudioFormatType::PCM;
        c.input.base.format.pcm = PcmType::FLOAT_32_BIT;
        c.output = c.input;
        c.output.base.channelMask = AudioChannelLayout::make<AudioChannelLayout::layoutMask>(3);
        auto rc = effect->open(c, std::nullopt, out);
        if (!rc.isOk()) return rc;
        AudioDeviceDescription hp;
        hp.type = AudioDeviceType::OUT_HEADPHONE;
        hp.connection = "analog";
        rc = effect->setParameter(Parameter::make<Parameter::deviceDescription>(
            std::vector<AudioDeviceDescription>{hp}));
        if (rc.isOk()) opened = true;
        else effect->close();
        return rc;
    }

    Status setEnabled(bool enabled) override {
        std::lock_guard lock(mutex);
        if (!opened) return wrongState();
        auto value = enabled ? Spatialization::Level::MULTICHANNEL : Spatialization::Level::NONE;
        auto request = Parameter::make<Parameter::specific>(
            Parameter::Specific::make<Parameter::Specific::spatializer>(
                Spatializer::make<Spatializer::spatializationLevel>(value)));
        auto rc = effect->setParameter(request);
        if (!rc.isOk()) return rc;
        auto id = Parameter::Id::make<Parameter::Id::spatializerTag>(
            Spatializer::Id::make<Spatializer::Id::commonTag>(Spatializer::spatializationLevel));
        Parameter actual;
        rc = effect->getParameter(id, &actual);
        if (rc.isOk() && request != actual) return wrongState();
        return rc;
    }

    Status setProfile(int profile) override {
        std::lock_guard lock(mutex);
        if (!opened) return wrongState();
        if (!vendor && running) return wrongState();
        return requestProfile(*effect, profile);
    }

    Status start() override {
        std::lock_guard lock(mutex);
        if (!opened || running) return wrongState();
        auto rc = effect->command(CommandId::START);
        if (rc.isOk()) running = true;
        return rc;
    }

    Status stop() override {
        std::lock_guard lock(mutex);
        if (!running) return wrongState();
        auto rc = effect->command(CommandId::STOP);
        if (rc.isOk()) {
            running = false;
        } else if (!vendor && effect->close().isOk()) {
            // A failed reference queue is terminal. Discard its descriptors
            // and allow a fresh open while reporting the original stop error.
            running = opened = false;
        }
        return rc;
    }

    Status close() override {
        std::lock_guard lock(mutex);
        if (!opened || running) return wrongState();
        auto rc = effect->close();
        if (rc.isOk()) opened = false;
        return rc;
    }
};

static void diagnostic(const __android_log_message* log) {
    if (log->message && log->tag && !strcmp(log->tag, "DlbGenClass2") &&
        strstr(log->message, "Security Check"))
        printf("vendor: %s\n", log->message);
}

static Effect loadVendor(Destroy& destroy) {
    // Local lab copy only. The build links the process-local identity shim and
    // the library still runs its own compatibility checks.
    __android_log_set_logger(diagnostic);
    void* lib = dlopen("./libswspatializeraidl.so", RTLD_NOW | RTLD_LOCAL);
    if (!lib) {
        fprintf(stderr, "%s\n", dlerror());
        return {};
    }
    using Create = binder_exception_t (*)(const AudioUuid*, Effect*);
    auto create = reinterpret_cast<Create>(dlsym(lib, "createEffect"));
    destroy = reinterpret_cast<Destroy>(dlsym(lib, "destroyEffect"));
    const AudioUuid id{int(0xccd4cf09), 0xa79d, 0x46c2, 0x9aae, {6, 0xa1, 0x69, 0x8d, 0x6c, 0x8f}};
    Effect effect;
    if (!create || !destroy || create(&id, &effect) != EX_NONE) return {};
    return effect;
}

int main(int argc, char** argv) {
    if (argc != 2 || (strcmp(argv[1], "reference") && strcmp(argv[1], "vendor"))) return 2;
    setbuf(stdout, nullptr);
    Destroy destroy = nullptr;
    auto effect = !strcmp(argv[1], "reference") ? makeReference() : loadVendor(destroy);
    if (!effect) return 3;
    auto service = ndk::SharedRefBase::make<SpatializerService>(effect, destroy != nullptr);
    auto root = service->asBinder();
    auto server = ARpcServer_newUnixDomainBootstrap(root.get(), 3);
    if (!server) return 4;
    constexpr auto mode = ARpcSession_FileDescriptorTransportMode::Unix;
    ARpcServer_setSupportedFileDescriptorTransportModes(server, &mode, 1);
    ARpcServer_setMaxThreads(server, 2);
    ARpcServer_start(server);
    printf("service_pid=%d backend=%s\n", getpid(), argv[1]);
    char stop;
    while (read(4, &stop, 1) < 0 && errno == EINTR) {}
    ARpcServer_free(server);
    root = {};
    service.reset();
    return destroy && destroy(effect) != EX_NONE ? 5 : 0;
}
