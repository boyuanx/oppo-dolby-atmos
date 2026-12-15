// Verify both descriptor paths without opening the effect or playing audio.
#include <aidl/android/hardware/audio/effect/IEffect.h>
#include <dlfcn.h>
#include <cstdio>
#include <memory>
#include <cstring>

namespace fx = aidl::android::hardware::audio::effect;
using aidl::android::media::audio::common::AudioUuid;
using Effect = std::shared_ptr<fx::IEffect>;

int main(int argc, char** argv) {
    if (argc != 3) return 2;
    void* lib = dlopen(argv[1], RTLD_LOCAL | RTLD_NOW);
    if (!lib) { fprintf(stderr, "%s\n", dlerror()); return 3; }
    auto create = reinterpret_cast<binder_exception_t(*)(const AudioUuid*, Effect*)>(dlsym(lib, "createEffect"));
    auto destroy = reinterpret_cast<binder_exception_t(*)(const Effect&)>(dlsym(lib, "destroyEffect"));
    auto query = reinterpret_cast<binder_exception_t(*)(const AudioUuid*, fx::Descriptor*)>(dlsym(lib, "queryEffect"));
    if (!create || !destroy || !query) return 4;
    AudioUuid id{static_cast<int32_t>(0xe0e6539b), 0x1781, 0x7261, 0x676f,
                 {0x6d, 0x75, 0x73, 0x69, 0x63, 0x40}};
    fx::Descriptor d, live;
    auto result = query(&id, &d);
    if (result != EX_NONE) { printf("query=%d\n", result); return 5; }
    auto volume = !strcmp(argv[2], "none") ? fx::Flags::Volume::NONE : fx::Flags::Volume::CTRL;
    printf("factory=%s volume=%d\n", d.common.name.c_str(), int(d.common.flags.volume));
    if (d.common.flags.volume != volume || d.common.id.uuid != id) return 6;
    Effect e;
    if (create(&id, &e) != EX_NONE || !e) return 7;
    if (!e->getDescriptor(&live).isOk() || live.common != d.common) return 8;
    printf("instance=%s volume=%d\n", live.common.name.c_str(), int(live.common.flags.volume));
    if (destroy(e) != EX_NONE) return 9;
    e.reset();
    puts("closed");
    return 0;
}
