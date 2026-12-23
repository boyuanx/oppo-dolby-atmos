// Offline AIDL test of the combined adapter. No playback or system registration.
#include <aidl/android/hardware/audio/effect/IEffect.h>
#include <aidl/android/hardware/audio/effect/DefaultExtension.h>
#include <algorithm>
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
constexpr int frames = 480, samples = frames * 12;
#include "../offline_fmq.h"

static VendorExtension extension(int key, int value, int size = 4) {
    DefaultExtension data;
    int words[] = {0, 4, size, key, value};
    data.bytes.resize(16 + size);
    memcpy(data.bytes.data(), words, sizeof(words));
    VendorExtension ext;
    if (ext.extension.setParcelable(data) != STATUS_OK) exit(10);
    return ext;
}

static void set(IEffect& e, int key, int value) {
    auto p = Spatializer::make<Spatializer::vendor>(extension(key, value));
    if (!ok(e.setParameter(Parameter::make<Parameter::specific>(
            Parameter::Specific::make<Parameter::Specific::spatializer>(p))), "set")) exit(11);
}

static int readValue(IEffect& e, int key, int size = 4, int offset = 0) {
    auto tag = Spatializer::Id::make<Spatializer::Id::vendorExtensionTag>(extension(key, 0, size));
    Parameter result;
    if (!ok(e.getParameter(Parameter::Id::make<Parameter::Id::spatializerTag>(tag), &result), "get")) exit(12);
    std::optional<DefaultExtension> data;
    const auto& ext = result.get<Parameter::specific>().get<Parameter::Specific::vendorEffect>();
    if (ext.extension.getParcelable(&data) || !data || data->bytes.size() != size_t(16 + size)) exit(13);
    int value;
    memcpy(&value, data->bytes.data() + 16 + offset, 4);
    return value;
}

static double exercise(IEffect& e, Stream& stream, int hint) {
    set(e, 0x53544254, hint);
    // The adapter creates a stereo renderer in the background and plays direct meanwhile.
    for (int n = 0; hint >= 0x100 && readValue(e, 0x53545550) != hint; ++n) {
        float pcm[samples]{};
        if (n == 500 || !stream.process(pcm, n)) exit(19);
        usleep(10000);
    }
    double power = 0, difference = 0;
    float peak = 0, right = 0;
    // Compare the same left-only input with and without headphone virtualization.
    bool leftOnly = hint == 0x104 || hint == 0x108;
    for (int n = 0; n < 100; ++n) {
        float pcm[samples]{}, dry[frames * 2];
        for (int i = 0; i < frames; ++i) {
            double t = (n * frames + i) / 48000.;
            for (int c = 0; c < 2; ++c)
                pcm[12*i+c] = dry[2*i+c] = .005 * (sin(754*t) + sin((c ? 14451 : 10053)*t));
            if (leftOnly) pcm[12*i+1] = dry[2*i+1] = 0;
            if (hint == 12) pcm[12*i+8] = .005 * sin(4100*t);
        }
        if (!stream.process(pcm, n)) exit(14);
        if (n < 30) continue;
        for (int i = 0; i < frames*2; ++i) {
            if (!std::isfinite(pcm[i])) exit(15);
            peak = std::max(peak, std::abs(pcm[i]));
            if (i % 2) right = std::max(right, std::abs(pcm[i]));
            power += double(pcm[i]) * pcm[i];
            difference += std::abs(pcm[i] - dry[i]);
        }
    }
    int active = readValue(e, 0x53545550);
    int live = readValue(e, 0x53544c47, 72, 28);
    printf("hint=%d active=%d live=%d peak=%.6f right=%.3g power=%.6f delta=%.6f\n",
            hint, active, live, peak, right, power, difference);
    if ((hint == 0x108 && right > 1e-7f) || (hint == 0x104 && right < 1e-5f)) exit(17);
    bool stereoEffect = hint >= 0x100;
    if (active != (stereoEffect ? hint : -1) || power <= 0 || (hint == 2) != (difference == 0)
            || (stereoEffect && (peak > (hint >= 0x110 ? .081f : .01001f)
                                 || live != (hint >= 0x104)))) exit(16);
    return power;
}

int main() {
    setbuf(stdout, nullptr);
    // Route only the lab process to the generated eight-profile XML.
    void* xml = dlopen("libxml2.so", RTLD_NOW);
    using Loader = void*(*)(const char*, const char*, void*);
    auto get = reinterpret_cast<Loader(*)()>(dlsym(xml, "xmlGetExternalEntityLoader"));
    auto install = reinterpret_cast<void(*)(Loader)>(dlsym(xml, "xmlSetExternalEntityLoader"));
    if (!xml || !get || !install) return 1;
    static Loader normal = get();
    install([](const char* url, const char* id, void* ctx) {
        return normal(url && strstr(url, "/dolby/dax-default-spatializer.xml")
                ? "dax-default-spatializer.xml" : url, id, ctx);
    });
    void* lib = dlopen("./libstudiolfe.so", RTLD_NOW);
    if (!lib) { puts(dlerror()); return 2; }
    auto create = reinterpret_cast<binder_exception_t(*)(const AudioUuid*, Effect*)>(dlsym(lib, "createEffect"));
    auto destroy = reinterpret_cast<binder_exception_t(*)(const Effect&)>(dlsym(lib, "destroyEffect"));
    AudioUuid id{int(0xccd4cf09), 0xa79d, 0x46c2, 0x9aae, {0x06, 0xa1, 0x69, 0x8d, 0x6c, 0x8f}};
    Effect effect;
    if (!create || !destroy || create(&id, &effect) != EX_NONE || !effect) return 3;
    Parameter::Common c;
    c.session = c.ioHandle = 1;
    c.input.frameCount = frames;
    c.input.base.sampleRate = 48000;
    c.input.base.format.type = AudioFormatType::PCM;
    c.input.base.format.pcm = PcmType::FLOAT_32_BIT;
    c.input.base.channelMask = AudioChannelLayout::make<AudioChannelLayout::layoutMask>(0x2d63f);
    c.output = c.input;
    c.output.base.channelMask = AudioChannelLayout::make<AudioChannelLayout::layoutMask>(3);
    IEffect::OpenEffectReturn mq;
    Stream stream;
    if (!ok(effect->open(c, std::nullopt, &mq), "open") || !stream.bind(mq, samples, frames*2)) return 4;
    AudioDeviceDescription hp;
    hp.type = AudioDeviceType::OUT_HEADPHONE;
    hp.connection = "analog";
    auto level = Spatializer::make<Spatializer::spatializationLevel>(Spatialization::Level::MULTICHANNEL);
    if (!ok(effect->setParameter(Parameter::make<Parameter::deviceDescription>(
            std::vector<AudioDeviceDescription>{hp})), "headphone") ||
        !ok(effect->setParameter(Parameter::make<Parameter::specific>(
            Parameter::Specific::make<Parameter::Specific::spatializer>(level))), "level")) return 5;
    set(*effect, 0x100, 1);
    if (!ok(effect->command(CommandId::START), "start")) return 6;
    exercise(*effect, stream, 2);
    for (int i = 0; i < 8; ++i) exercise(*effect, stream, 0x100 + i);
    exercise(*effect, stream, 0x108);
    double previous = 0;
    for (int hint = 0x110; hint <= 0x11f; ++hint) {
        double power = exercise(*effect, stream, hint);
        // Bass alone must lift this fixture beyond IEQ's input-power limit.
        if (hint <= 0x113 && power <= previous) return 18;
        previous = power;
    }
    exercise(*effect, stream, 12);
    exercise(*effect, stream, 0x104);
    exercise(*effect, stream, 2);
    if (!ok(effect->command(CommandId::STOP), "stop") || !ok(effect->close(), "close")) return 7;
    return destroy(effect) == EX_NONE ? 0 : 8;
}
