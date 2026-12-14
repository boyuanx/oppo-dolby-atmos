// Only the audio-facing C2 interfaces are used. Opaque native handles only.
#include <cstdint>
#include <memory>
#include <functional>
#define ANDROID_C2BUFFER_H_
typedef struct native_handle C2Handle;
#include <C2ComponentFactory.h>
#include <C2Config.h>
#include <cstdio>
#include <cstring>
#include <dlfcn.h>
#include <link.h>
#include "decode.h"

int run_store(const char *option, FILE *in, FILE *out) {
    setbuf(stdout, nullptr);
    const bool mi = !strcmp(option, "--store4");
    const bool dolby = !strcmp(option, "--store3");
    const char *library = mi ? "libcodec2_store_mi.so" :
                          dolby ? "libcodec2_store_dolby.so" : option;
    void *lib = dlopen(library, RTLD_NOW | RTLD_NODELETE);
    if (!lib) { puts(dlerror()); return 1; }
    std::shared_ptr<C2ComponentStore> store;
    std::shared_ptr<C2ComponentFactory> factory;
    const char *decoder = "c2.dolby.eac3.decoder";
    if (mi || dolby) {
        // Private exports from the two specific NEZHA builds in the lab.
        using Getter = std::shared_ptr<C2ComponentStore> (*)();
        auto getStore = reinterpret_cast<Getter>(dlsym(lib, mi ?
            "_ZN7android25GetCodec2MiComponentStoreEv" :
            "_ZN7android28GetCodec2DolbyComponentStoreEv"));
        if (!getStore) { puts(dlerror()); return 2; }
        store = getStore();
        if (!store) return 3;
        printf("store=%s\n", store->getName().c_str());
        bool found = false;
        for (const auto &entry : store->listComponents()) {
            printf("component=%s type=%s rank=%u\n", entry->name.c_str(),
                   entry->mediaType.c_str(), entry->rank);
            if (entry->name == decoder) found = true;
        }
        if (!found) { puts("DD+ missing from list"); return 8; }
    } else {
        auto create = (C2ComponentFactory::CreateCodec2FactoryFunc)dlsym(lib, "CreateCodec2Factory");
        auto destroy = (C2ComponentFactory::DestroyCodec2FactoryFunc)dlsym(lib, "DestroyCodec2Factory");
        if (!create || !destroy) return 2;
        auto *instance = create();
        if (!instance) return 3;
        factory.reset(instance, destroy);
        puts("factory ready");
    }
    dl_iterate_phdr([](dl_phdr_info *info, size_t, void *) {
        const char *path = info->dlpi_name;
        if (path && (strstr(path, "/data/local/tmp/") || strstr(path, "libcodec2")
                     || strstr(path, "libstagefright_foundation"))) {
            printf("loaded=%s\n", path);
        }
        return 0;
    }, nullptr);
    std::shared_ptr<C2ComponentInterface> intf;
    auto status = store ? store->createInterface(decoder, &intf) : factory->createInterface(0, &intf);
    printf("createInterface=%d\n", status);
    if (status != C2_OK || !intf) return 4;
    printf("name=%s\n", intf->getName().c_str());
    std::vector<std::unique_ptr<C2Param>> heap;
    status = intf->query_vb({}, {C2PortMediaTypeSetting::input::PARAM_TYPE,
                                 C2PortMediaTypeSetting::output::PARAM_TYPE},
                            C2_MAY_BLOCK, &heap);
    printf("media types query=%d\n", status);
    for (auto &p : heap) {
        if (auto *input = C2PortMediaTypeSetting::input::From(p.get()))
            printf("input=%s\n", input->m.value);
        if (auto *output = C2PortMediaTypeSetting::output::From(p.get()))
            printf("output=%s\n", output->m.value);
    }
    C2StreamSampleRateInfo::output rate(0u, 48000u);
    C2StreamChannelCountInfo::output channels(0u, 2u);
    std::vector<std::unique_ptr<C2SettingResult>> failures;
    status = intf->config_vb({&rate, &channels}, C2_MAY_BLOCK, &failures);
    printf("output config=%d failures=%zu\n", status, failures.size());
    C2StreamSampleRateInfo::output actualRate(0u, 0u);
    C2StreamChannelCountInfo::output actualChannels(0u, 0u);
    status = intf->query_vb({&actualRate, &actualChannels}, {}, C2_MAY_BLOCK, &heap);
    printf("output query=%d rate=%u channels=%u\n", status, actualRate.value, actualChannels.value);
    intf.reset();
    std::shared_ptr<C2Component> component;
    status = store ? store->createComponent(decoder, &component) : factory->createComponent(1, &component);
    printf("createComponent=%d\n", status);
    if (status != C2_OK || !component) return 5;
    int result = 0;
    if (in && out) {
        result = decode(component, in, out);
        printf("decode=%d\n", result);
    }
    status = component->release();
    printf("release=%d\n", status);
    return status == C2_OK ? result : 6;
}

#ifndef STORE_WORKER
int main(int argc, char **argv) {
    if (argc == 2) return run_store(argv[1], nullptr, nullptr);
    if (argc != 4) return 64;
    using File = std::unique_ptr<FILE, decltype(&fclose)>;
    File in(fopen(argv[2], "rb"), fclose);
    if (!in) return 7;
    File out(fopen(argv[3], "wb"), fclose);
    if (!out) return 7;
    return run_store(argv[1], in.get(), out.get());
}
#endif
