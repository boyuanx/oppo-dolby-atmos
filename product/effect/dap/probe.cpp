// Offline V3 effect test. No mixer service, audio device, or playback stream.
#include <aidl/android/hardware/audio/effect/IEffect.h>
#include <aidl/android/hardware/audio/effect/Descriptor.h>
#include <aidl/android/hardware/audio/effect/DefaultExtension.h>
#include <algorithm>
#include <atomic>
#ifdef DAP_SERVICE_LAB
#include <aidl/android/hardware/audio/effect/IFactory.h>
#include <android/binder_manager.h>
#include <android/binder_process.h>
#endif
#include <android/log.h>
#include <chrono>
#include <cmath>
#include <cstdio>
#include <cstring>
#include <dlfcn.h>
#include <linux/futex.h>
#include <sys/mman.h>
#include <sys/syscall.h>
#include <unistd.h>

using namespace aidl::android::hardware::audio::effect;
using namespace aidl::android::media::audio::common;

using Effect = std::shared_ptr<IEffect>;
constexpr int channels = 12, frames = 480, samples = frames * channels;
#include "../offline_fmq.h"

#include "fixture.h"
#include "profile.h"

static std::atomic<bool> updateReceived{false};

// Capture only this process's diagnostic messages. No access to device log buffers.
static void diagnostic(const __android_log_message* log) {
    if (!log->tag || !log->message) return;
    if (!strcmp(log->tag, "DlbGenClass2") && strstr(log->message, "propIsMatched")) {
        puts("Device identity comparison");
        return;
    }
    const bool updated = !strcmp(log->tag, "AHAL_DlbEffectContext") &&
                         strstr(log->message, "back from updateEffectParams");
    if (log->priority >= ANDROID_LOG_WARN ||
        (!strcmp(log->tag, "DlbSpatializerParamCache") && strstr(log->message, "setProfile(profile=")) ||
        (!strcmp(log->tag, "DlbGenClass2") && strstr(log->message, "Security Check")) ||
        updated || (!strcmp(log->tag, "AHAL_DlbEffectContext") && strstr(log->message, "connectDolbyService")) ||
        (!strcmp(log->tag, "DlbSpatializerParamArray") && strstr(log->message, "Profile ")))
        printf("%s %s\n", log->tag, log->message);
    if (updated) updateReceived.store(true);
}

int main(int argc, char** argv) {
    if ((argc != 3 && (argc != 4 || strcmp(argv[3], "calibrate"))) || strlen(argv[1]) != 1 || *argv[1] < '0' || *argv[1] > '3') return 2;
    int profile = *argv[1] - '0';
    const char* layout = argv[2];
    bool hardware = false;
#ifdef DAP_SERVICE_LAB
    bool remote = !strncmp(layout, "factory-", 8);
    if (remote) layout += 8;
    hardware = !remote && !strcmp(layout, "hardware");
#endif
    if (!hardware && strcmp(layout, "stereo") && strcmp(layout, "multichannel")) return 2;
    int nc = !strcmp(layout, "stereo") ? 2 : 12;
    const char* library = "./libswspatializeraidl.so";
    char output[64] = "mix.raw";
#ifdef DAP_SERVICE_LAB
    library = hardware ? "/vendor/lib64/libhwdapaidl.so" : "/vendor/lib64/libswspatializeraidl.so";
    char result[64];
    snprintf(result, sizeof(result), "result-%d-%s.txt", profile, argv[2]);
    snprintf(output, sizeof(output), "mix-%d-%s.raw", profile, argv[2]);
    if (chdir("/data/vendor/daptest") || !freopen(result, "w", stdout) ||
        dup2(STDOUT_FILENO, STDERR_FILENO) < 0) return 30;
#endif
    setbuf(stdout, nullptr);
#ifdef DAP_SERVICE_LAB
    ABinderProcess_startThreadPool();
    const char* service = "vendor.dolby.dms.IDms/default";
    bool declared = AServiceManager_isDeclared(service);
    AIBinder* binder = AServiceManager_checkService(service);
    int ping = binder ? AIBinder_ping(binder) : -1;
    if (binder) AIBinder_decStrong(binder);
    printf("declared=%d ping=%d\n", declared, ping);
    if (!declared || ping != STATUS_OK) return 31;
#endif
    __android_log_set_logger(diagnostic);
    if (hardware) {
        // The hardware controller aborts during open if the Qualcomm driver is absent.
        if (!dlopen("libqtigefar.so", RTLD_NOW | RTLD_LOCAL)) {
            puts(dlerror());
            return 32;
        }
        puts("GEF loaded");
    }
    const AudioUuid id = hardware
        ? AudioUuid{int(0x9d4921da), 0x8225, 0x4f29, 0xaefa, {0x39, 0x53, 0x7a, 0x04, 0xbc, 0xaa}}
        : AudioUuid{int(0xccd4cf09), 0xa79d, 0x46c2, 0x9aae, {0x06, 0xa1, 0x69, 0x8d, 0x6c, 0x8f}};
    Effect e;
    using Destroy = binder_exception_t (*)(const Effect&);
    Destroy destroy = nullptr;
#ifdef DAP_SERVICE_LAB
    std::shared_ptr<IFactory> factory;
    if (remote) {
        const char* name = "android.hardware.audio.effect.IFactory/default";
        factory = IFactory::fromBinder(ndk::SpAIBinder(AServiceManager_checkService(name)));
        if (!factory || !factory->isRemote()) {
            puts("remote factory unavailable");
            return 40;
        }
        std::vector<Descriptor> matches;
        if (!ok(factory->queryEffects(std::nullopt, id, std::nullopt, &matches), "query") ||
            matches.size() != 1 || matches[0].common.id.uuid != id) return 41;
        printf("factory queried %s\n", matches[0].common.name.c_str());
        if (!ok(factory->createEffect(id, &e), "create") || !e || !e->isRemote()) return 42;
    } else
#endif
    {
        void* lib = dlopen(library, RTLD_NOW | RTLD_LOCAL);
        if (!lib) {
            puts(dlerror());
            return 3;
        }
        using Query = binder_exception_t (*)(const AudioUuid*, Descriptor*);
        using Create = binder_exception_t (*)(const AudioUuid*, Effect*);
        auto query = reinterpret_cast<Query>(dlsym(lib, "queryEffect"));
        auto create = reinterpret_cast<Create>(dlsym(lib, "createEffect"));
        destroy = reinterpret_cast<Destroy>(dlsym(lib, "destroyEffect"));
        Descriptor desc;
        if (!query || !create || !destroy || query(&id, &desc) != EX_NONE) return 4;
        printf("queried %s\n", desc.common.name.c_str());
        if (create(&id, &e) != EX_NONE || !e) return 5;
    }
    puts("created");

    Parameter::Common common;
    common.session = hardware ? 0 : 1;
    common.ioHandle = 1;
    common.input.frameCount = frames;
    common.input.base.sampleRate = 48000;
    common.input.base.channelMask = AudioChannelLayout::make<AudioChannelLayout::layoutMask>(0x2d63f);
    common.input.base.format.type = AudioFormatType::PCM;
    common.input.base.format.pcm = PcmType::FLOAT_32_BIT;
    common.output = common.input;
    common.output.base.channelMask = AudioChannelLayout::make<AudioChannelLayout::layoutMask>(3);
    if (hardware || nc == 2) common.input = common.output;
    IEffect::OpenEffectReturn mq;
    puts("opening");
    if (!ok(e->open(common, std::nullopt, &mq), "open")) return 6;
    puts("open");
    if (hardware) {
        // Exercise only the offload controller. This AVD has no physical DSP or audio output.
        AudioDeviceDescription speaker;
        speaker.type = AudioDeviceType::OUT_SPEAKER;
        puts("setting speaker");
        if (!ok(e->setParameter(Parameter::make<Parameter::deviceDescription>(
                    std::vector<AudioDeviceDescription>{speaker})), "speaker")) return 15;
        puts("starting controller");
        if (!ok(e->command(CommandId::START), "start")) return 7;
        puts("controller started");
        // DMS dispatches asynchronously. Keep the client alive until the callback finishes.
        for (int i = 0; i < 200 && !updateReceived.load(); ++i) usleep(10000);
        bool received = updateReceived.load();
        if (!ok(e->command(CommandId::STOP), "stop") || !ok(e->close(), "close")) return 8;
        if (destroy(e) != EX_NONE) return 10;
        if (!received) {
            puts("DMS update timeout");
            return 33;
        }
        puts("controller closed");
        return 0;
    }
    AudioDeviceDescription hp;
    hp.type = AudioDeviceType::OUT_HEADPHONE;
    hp.connection = "analog";
    puts("setting headphone");
    if (!ok(e->setParameter(
                Parameter::make<Parameter::deviceDescription>(std::vector<AudioDeviceDescription>{hp})),
            "headphone"))
        return 15;
    if (!ok(e->setParameter(Parameter::make<Parameter::specific>(
                Parameter::Specific::make<Parameter::Specific::spatializer>(
                    Spatializer::make<Spatializer::spatializationLevel>(
                        Spatialization::Level::MULTICHANNEL)))),
            "level"))
        return 16;
    puts("selecting profile");
    // Request a different profile before the target, regardless of the initial cache.
    if (!ok(requestProfile(*e, profile == 0 ? 1 : 0), "initial profile") ||
        !ok(requestProfile(*e, profile), "set profile")) return 20;
    printf("profile=%d pid=%d\n", profile, getpid());
    if (!ok(e->command(CommandId::START), "start")) return 7;
    puts("started");
    {
        Parameter param;
        auto id = Parameter::Id::make<Parameter::Id::spatializerTag>(
            Spatializer::Id::make<Spatializer::Id::commonTag>(Spatializer::spatializationLevel));
        if (!ok(e->getParameter(id, &param), "readback")) return 17;
        printf("readback %s\n", param.toString().c_str());
    }
    Stream stream;
    if (!stream.bind(mq, frames * nc, frames * 2)) return 9;
    FILE* raw = fopen(output, "wb");
    if (!raw) return 13;
    bool passed = argc == 4 ? measureFile(stream, nc, raw, nc == 2 ? "stereo.in" : "multichannel.in")
                            : measure(stream, nc, raw);
    if (fclose(raw) || !passed) return 14;
    if (!ok(e->command(CommandId::STOP), "stop") || !ok(e->close(), "close")) return 8;
#ifdef DAP_SERVICE_LAB
    if (factory) {
        if (!ok(factory->destroyEffect(e), "destroy")) return 10;
    } else
#endif
    if (destroy(e) != EX_NONE) return 10;
    puts("complete");
    return 0;
}
