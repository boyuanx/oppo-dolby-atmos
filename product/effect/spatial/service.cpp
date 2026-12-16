// One AIDL effect per worker. RoomLab uses Binder and the offline harness uses a socketpair.
#include <aidl/android/hardware/audio/effect/IEffect.h>
#include <aidl/android/hardware/audio/effect/DefaultExtension.h>
#include <aidl/local/audio/BnSpatializer.h>
#include <android/log.h>
#include <mutex>
#ifdef ROOMLAB_WORKER
#include <android/binder_manager.h>
#include <android/binder_process.h>
#else
#include <binder_rpc_unstable.hpp>
#endif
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

#if defined(ROOMLAB_NATIVE) || !defined(ROOMLAB_WORKER)
#ifdef ROOMLAB_NATIVE
#include <atomic>
// Reject missing or negative vendor diagnostics before exposing queues.
static std::atomic<int> compatibility{0};
#ifdef ROOMLAB_DMS
static std::atomic<bool> updated{false};
#endif
static void diagnostic(const __android_log_message* log) {
#ifdef ROOMLAB_DMS
    if (log->message && log->tag && !strcmp(log->tag, "AHAL_DlbEffectContext") &&
        strstr(log->message, "back from updateEffectParams")) updated = true;
#endif
    if (log->message && log->tag && !strcmp(log->tag, "DlbGenClass2") &&
        strstr(log->message, "Security Check")) {
        if (strstr(log->message, "Security Check is PASS.")) {
            int unknown = 0;
            compatibility.compare_exchange_strong(unknown, 1);
        } else compatibility = -1;
    }
    __android_log_logd_logger(log);
}
#else
static void diagnostic(const __android_log_message* log) {
    if (log->message && log->tag && !strcmp(log->tag, "DlbGenClass2") &&
        strstr(log->message, "Security Check"))
        printf("vendor: %s\n", log->message);
}

#endif
static Effect loadVendor(Destroy& destroy) {
#ifdef ROOMLAB_NATIVE
    constexpr auto path = "/vendor/lib64/libswspatializeraidl.so";
#else
    constexpr auto path = "./libswspatializeraidl.so";
#endif
    __android_log_set_logger(diagnostic);
    void* lib = dlopen(path, RTLD_NOW | RTLD_LOCAL);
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

#endif

class SpatializerService final : public aidl::local::audio::BnSpatializer {
    Effect effect;
    const bool vendor;
    std::mutex mutex;
    bool opened = false;
    bool running = false;

#ifdef ROOMLAB_WORKER
    struct Lease {
        std::weak_ptr<SpatializerService> service;
    };
    ndk::SpAIBinder owner;
    Lease* active = nullptr;
#ifdef ROOMLAB_RETIRE_TEST
    bool injectFailure = true;
#endif
    ndk::ScopedAIBinder_DeathRecipient death{AIBinder_DeathRecipient_new([](void* cookie) {
        auto lease = static_cast<Lease*>(cookie);
        if (auto service = lease->service.lock()) service->disconnected(lease);
    })};

    void disconnected(Lease* lease) {
        std::lock_guard lock(mutex);
        // A late death notification must never close a replacement stream.
        if (active != lease) return;
        active = nullptr;
        owner = {};
        retire();
        __android_log_print(ANDROID_LOG_INFO, "RoomLabWorker", "owner died closed=%d", !opened);
    }
    void retire() {
        if (running && effect->command(CommandId::STOP).isOk()) running = false;
#ifdef ROOMLAB_RETIRE_TEST
        if (injectFailure) {
            injectFailure = false;
            __android_log_print(ANDROID_LOG_INFO, "RoomLabWorker", "simulated close failure");
            return;
        }
#endif
        if (opened && effect->close().isOk()) opened = running = false;
    }
    void releaseOwner() {
        if (!active) return;
        AIBinder_unlinkToDeath(owner.get(), death.get(), active);
        active = nullptr;
        owner = {};
    }
#endif

    static bool authorized() {
#ifdef ROOMLAB_WORKER
        return AIBinder_getCallingUid() == getuid();
#else
        return true; // Private socketpair only.
#endif
    }
    static Status invalid() { return Status::fromExceptionCode(EX_ILLEGAL_ARGUMENT); }
    static Status wrongState() { return Status::fromExceptionCode(EX_ILLEGAL_STATE); }

  public:
    SpatializerService(Effect e, bool v) : effect(std::move(e)), vendor(v) {
#ifdef ROOMLAB_WORKER
        AIBinder_DeathRecipient_setOnUnlinked(death.get(), [](void* cookie) {
            delete static_cast<Lease*>(cookie);
        });
#endif
    }
    ~SpatializerService() override {
#ifdef ROOMLAB_WORKER
        releaseOwner();
#endif
        if (running) effect->command(CommandId::STOP);
        if (opened) effect->close();
    }

    Status getName(std::string* name) override {
        if (!authorized()) return Status::fromExceptionCode(EX_SECURITY);
        std::lock_guard lock(mutex);
        Descriptor d;
        auto rc = effect->getDescriptor(&d);
        if (rc.isOk()) *name = d.common.name;
        return rc;
    }

    Status open(int rate, int nc, IEffect::OpenEffectReturn* out) override {
        if (!authorized()) return Status::fromExceptionCode(EX_SECURITY);
        std::lock_guard lock(mutex);
#ifdef ROOMLAB_WORKER
        return wrongState();
#else
        return openLocked(rate, nc, out);
#endif
    }

    Status openOwned(int rate, int nc, const ndk::SpAIBinder& token,
                     IEffect::OpenEffectReturn* out) override {
#ifdef ROOMLAB_WORKER
        if (!authorized()) return Status::fromExceptionCode(EX_SECURITY);
        std::lock_guard lock(mutex);
        if (active) return wrongState();
        if (!token.get() || !AIBinder_isRemote(token.get())) return invalid();
        // An orphaned effect can outlive a failed STOP or close. Never hand
        // its queues to another stream. Retry teardown before opening anew.
        if (opened) {
            retire();
            __android_log_print(ANDROID_LOG_INFO, "RoomLabWorker", "retry closed=%d", !opened);
            if (opened) return wrongState();
        }
        auto lease = new Lease{ref<SpatializerService>()};
        if (AIBinder_linkToDeath(token.get(), death.get(), lease) != STATUS_OK) return wrongState();
        active = lease;
        owner = token;
        auto rc = openLocked(rate, nc, out);
        if (!rc.isOk()) releaseOwner();
        return rc;
#else
        return wrongState();
#endif
    }

  private:
    Status openLocked(int rate, int nc, IEffect::OpenEffectReturn* out) {
        if (opened) return wrongState();
#ifdef ROOMLAB_OPEN_STALL
        __android_log_print(ANDROID_LOG_INFO, "RoomLabWorker", "stalling open");
        usleep(2000000);
#endif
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
#ifdef ROOMLAB_NATIVE
#ifdef ROOMLAB_DMS
        ndk::SpAIBinder dms(AServiceManager_checkService("vendor.dolby.dms.IDms/default"));
        bool available = dms.get() && AIBinder_ping(dms.get()) == STATUS_OK;
        __android_log_print(ANDROID_LOG_INFO, "RoomLabWorker", "DMS reachable=%d", available);
        if (!available) return wrongState();
        updated = false;
#endif
        compatibility = 0;
#endif
        auto rc = effect->open(c, std::nullopt, out);
#ifdef ROOMLAB_NATIVE
        __android_log_print(ANDROID_LOG_INFO, "RoomLabWorker", "vendor open=%d compatibility=%d",
                            rc.isOk(), compatibility.load());
        if (rc.isOk() && compatibility != 1) {
#ifdef ROOMLAB_DMS
            // AVD-only connectivity check. Keep all FMQs private and empty.
            AudioDeviceDescription headphone;
            headphone.type = AudioDeviceType::OUT_HEADPHONE;
            headphone.connection = "analog";
            bool selected = effect->setParameter(Parameter::make<Parameter::deviceDescription>(
                std::vector<AudioDeviceDescription>{headphone})).isOk();
            bool enabled = selected && effect->setParameter(Parameter::make<Parameter::specific>(
                Parameter::Specific::make<Parameter::Specific::spatializer>(
                    Spatializer::make<Spatializer::spatializationLevel>(
                        Spatialization::Level::MULTICHANNEL)))).isOk();
            bool started = enabled && effect->command(CommandId::START).isOk();
            for (int i = 0; started && i < 100 && !updated; ++i) usleep(10000);
            if (started) effect->command(CommandId::STOP);
            __android_log_print(ANDROID_LOG_INFO, "RoomLabWorker",
                "empty queues selected=%d enabled=%d started=%d callback=%d compatibility=%d",
                selected, enabled, started, updated.load(), compatibility.load());
#endif
            effect->close();
            *out = {};
            return Status::fromExceptionCode(EX_UNSUPPORTED_OPERATION);
        }
#endif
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
        if (!authorized()) return Status::fromExceptionCode(EX_SECURITY);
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
        if (!authorized()) return Status::fromExceptionCode(EX_SECURITY);
        std::lock_guard lock(mutex);
        if (!opened) return wrongState();
        if (!vendor && running) return wrongState();
        return requestProfile(*effect, profile);
    }

    Status start() override {
        if (!authorized()) return Status::fromExceptionCode(EX_SECURITY);
        std::lock_guard lock(mutex);
        if (!opened || running) return wrongState();
        auto rc = effect->command(CommandId::START);
        if (rc.isOk()) running = true;
        return rc;
    }

    Status stop() override {
        if (!authorized()) return Status::fromExceptionCode(EX_SECURITY);
        std::lock_guard lock(mutex);
        if (!running) return wrongState();
#ifdef ROOMLAB_RETIRE_TEST
        // Simulate losing the first owner while running, without stopping
        // the audio HAL. The next open must recover from a failed close.
        if (injectFailure) {
            releaseOwner();
            retire();
            return wrongState();
        }
#endif
#ifdef ROOMLAB_STOP_STALL
        __android_log_print(ANDROID_LOG_INFO, "RoomLabWorker", "stalling stop");
        usleep(2000000);
        __android_log_print(ANDROID_LOG_INFO, "RoomLabWorker", "stop resumed");
#endif
        auto rc = effect->command(CommandId::STOP);
        if (rc.isOk()) {
            running = false;
        } else if (!vendor && effect->close().isOk()) {
            // A failed reference queue is terminal. Discard its descriptors
            // and allow a fresh open while reporting the original stop error.
            running = opened = false;
#ifdef ROOMLAB_WORKER
            releaseOwner();
#endif
        }
        return rc;
    }

    Status close() override {
        if (!authorized()) return Status::fromExceptionCode(EX_SECURITY);
        std::lock_guard lock(mutex);
#ifdef ROOMLAB_WORKER
        if (!active) return wrongState();
#endif
        if (!opened || running) return wrongState();
        auto rc = effect->close();
        if (rc.isOk()) opened = false;
#ifdef ROOMLAB_WORKER
        // The adapter discards its handle after close, even on failure.
        // Leave failed cleanup pending for the next openOwned call.
        releaseOwner();
#endif
        return rc;
    }
};

#ifdef ROOMLAB_WORKER
int main() {
    ABinderProcess_setThreadPoolMaxThreadCount(2);
    // The management service can post a callback during a synchronous open.
    ABinderProcess_startThreadPool();
#ifdef ROOMLAB_NATIVE
    Destroy destroy = nullptr;
    auto effect = loadVendor(destroy);
    if (!effect) {
        __android_log_print(ANDROID_LOG_ERROR, "RoomLabWorker", "vendor unavailable");
        return 3;
    }
    auto service = ndk::SharedRefBase::make<SpatializerService>(effect, true);
#else
    auto service = ndk::SharedRefBase::make<SpatializerService>(makeReference(), false);
#endif
    auto binder = service->asBinder();
    auto rc = AServiceManager_addService(binder.get(), "local.audio.ISpatializer/roomlab");
    __android_log_print(ANDROID_LOG_INFO, "RoomLabWorker", "registration=%d", int(rc));
    if (rc != STATUS_OK) return 1;
    ABinderProcess_joinThreadPool();
    return 0;
}
#else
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
#endif
