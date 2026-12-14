// Private-process comparison only. Does not register a service or change a running store.
#include <cstdint>
#include <functional>
#include <memory>
#include <tuple>
#include <set>
#include <fstream>
#include <link.h>
#include <dlfcn.h>
#ifdef LAB_SWCODEC_AIDL
#include <codec2/aidl/ComponentStore.h>
#include <aidl/android/hardware/media/c2/BpComponentStore.h>
#else
#define ANDROID_C2BUFFER_H_
typedef struct native_handle C2Handle;
#endif
#include <C2Config.h>
#include <C2ComponentFactory.h>
#include "decode.h"
#ifdef LAB_SWCODEC_POLICY
#include <minijail.h>
#include <csignal>
#include <unistd.h>
#endif

// Mirrors Android 17 C2PlatformSupport.h without unrelated platform headers.
using Entry = std::tuple<C2String, C2ComponentFactory::CreateCodec2FactoryFunc,
                         C2ComponentFactory::DestroyCodec2FactoryFunc>;
namespace android {
std::shared_ptr<C2ComponentStore> GetCodec2PlatformComponentStore();
std::shared_ptr<C2ComponentStore> GetTestComponentStore(std::vector<Entry>);
}

static constexpr auto name = "c2.dolby.eac3.decoder";
static bool inspect(const char *label, const std::shared_ptr<C2ComponentStore>& store,
                    bool expectDolby) {
    if (!store) return false;
    auto traits = store->listComponents();
    bool aac = false, joc = false;
    for (auto& t : traits) {
        if (!t) return false;
        aac |= t->name == "c2.android.aac.decoder";
        joc |= t->name == name && t->mediaType == "audio/eac3-joc";
    }
    std::shared_ptr<C2ComponentInterface> intf;
    auto status = store->createInterface(name, &intf);
    printf("%s count=%zu aac=%d joc=%d dolby_status=%d interface=%d\n",
           label, traits.size(), aac, joc, status, !!intf);
    return aac && joc == expectDolby && !!intf == expectDolby &&
           status == (expectDolby ? C2_OK : C2_NOT_FOUND);
}

static auto inventory(const std::shared_ptr<C2ComponentStore>& store) {
    std::multiset<std::pair<C2String, C2String>> entries;
    for (const auto& t : store->listComponents()) entries.emplace(t->name, t->mediaType);
    return entries;
}

int main(int argc, char **argv) {
    const bool loadFirst = argc == 2 && !strcmp(argv[1], "--load-first");
    if (!loadFirst && argc != 1 && argc != 3 && argc != 4) return 64;
    setbuf(stdout, nullptr);
#ifdef LAB_SWCODEC_POLICY
    constexpr auto policy = "/apex/com.android.media.swcodec/etc/seccomp_policy/mediaswcodec.policy";
    if (access(policy, R_OK)) return 13;
    auto filters = [] {
        std::ifstream status("/proc/self/status");
        std::string line;
        while (std::getline(status, line)) {
            int count;
            if (sscanf(line.c_str(), "Seccomp_filters: %d", &count) == 1) return count;
        }
        return -1;
    };
    const int before = filters();
    std::signal(SIGPIPE, SIG_IGN);
    android::SetUpMinijail(policy, "/vendor/etc/seccomp_policy/mediaswcodec.policy");
    const int after = filters();
    printf("mediaswcodec policy filters before=%d after=%d\n", before, after);
    if (before < 0 || after <= before) return 14;
#endif
    Dl_info info{};
    if (!dladdr(reinterpret_cast<void*>(android::GetCodec2PlatformComponentStore), &info)) return 9;
    printf("implementation=%s\n", info.dli_fname);
    if (loadFirst) {
        void *decoder = dlopen("libcodec2_soft_ddpdec.so", RTLD_NOW | RTLD_LOCAL);
        if (!decoder) { puts(dlerror()); return 2; }
        void *factory = dlsym(decoder, "CreateCodec2Factory");
        if (!factory || !dladdr(factory, &info)) return 3;
        printf("factory-before-store=%s\n", info.dli_fname);
    }
    auto platform = android::GetCodec2PlatformComponentStore();
    if (!inspect("platform", platform, false)) return 1;
    if (loadFirst) {
        for (const auto& [component, mime] : inventory(platform))
            printf("component=%s mime=%s\n", component.c_str(), mime.c_str());
        return 0;
    }
    if (argc == 1) return 0;
    std::vector<Entry> factories;
    bool full = argc == 4;
#ifdef LAB_COMPILED_FACTORIES
    if (argc != 3) return 64;
    constexpr const char* compiled[] = {
#include "compiled_factories.inc"
    };
    static_assert(sizeof(compiled) / sizeof(*compiled) == 37);
    std::vector<C2String> libs(std::begin(compiled), std::end(compiled));
    full = true;
    printf("compiled-factories=%zu\n", libs.size());
#else
    std::vector<C2String> libs;
    if (argc == 4) {
        std::ifstream list(argv[3]);
        C2String lib;
        while (std::getline(list, lib)) {
            if (lib.find("libcodec2_soft_") != 0 || lib.find('/') != C2String::npos) return 10;
            libs.push_back(lib);
        }
        if (!list.eof() || libs.empty()) return 11;
    } else {
        libs.push_back("libcodec2_soft_aacdec.so");
    }
    libs.push_back("libcodec2_soft_ddpdec.so");
#endif
    for (const auto& lib : libs) {
        void *handle = dlopen(lib.c_str(), RTLD_NOW | RTLD_LOCAL);
        if (!handle) { puts(dlerror()); return 2; }
        auto make = reinterpret_cast<C2ComponentFactory::CreateCodec2FactoryFunc>(
                dlsym(handle, "CreateCodec2Factory"));
        auto destroy = reinterpret_cast<C2ComponentFactory::DestroyCodec2FactoryFunc>(
                dlsym(handle, "DestroyCodec2Factory"));
        if (!make || !destroy) return 3;
        factories.emplace_back(lib, make, destroy);
    }
    auto test = android::GetTestComponentStore(std::move(factories));
    if (!inspect("explicit-test", test, true)) return 4;
    dl_iterate_phdr([](dl_phdr_info *entry, size_t, void *) {
        const char *path = entry->dlpi_name;
        if (path && (strstr(path, "libdmshal.so") ||
                     strstr(path, "libcodec2_soft_common.so") ||
                     strstr(path, "libcodec2_soft_ddpdec.so") ||
                     strstr(path, "libcodec2_soft_aacdec.so") ||
                     strstr(path, "libcodec2_store_dolby.so")))
            printf("loaded=%s\n", path);
        return 0;
    }, nullptr);
    if (full) {
        auto expected = inventory(platform);
        expected.emplace(name, "audio/eac3-joc");
        if (inventory(test) != expected) return 12;
        puts("name-and-mime inventory = platform plus JOC");
    }
    if (!inspect("platform-again", android::GetCodec2PlatformComponentStore(), false)) return 5;
#ifdef LAB_SWCODEC_AIDL
    // A private, local parcel round trip. No registration with servicemanager.
    namespace hal = aidl::android::hardware::media::c2;
    auto service = ndk::SharedRefBase::make<hal::utils::ComponentStore>(test);
    if (service->status() != C2_OK) return 15;
    auto proxy = ndk::SharedRefBase::make<hal::BpComponentStore>(service->asBinder());
    int32_t version = 0;
    std::vector<hal::IComponentStore::ComponentTraits> traits;
    if (!proxy->getInterfaceVersion(&version).isOk() || version != 2 ||
        !proxy->listComponents(&traits).isOk()) return 16;
    std::multiset<std::pair<C2String, C2String>> advertised;
    for (const auto& trait : traits) advertised.emplace(trait.name, trait.mediaType);
    if (advertised != inventory(test)) return 17;
    for (const auto* codec : {"c2.android.aac.decoder", name}) {
        std::shared_ptr<hal::IComponentInterface> intf;
        if (!proxy->createInterface(codec, &intf).isOk() || !intf) return 18;
        printf("local-aidl=%d traits=%zu interface=%s\n", version, traits.size(), codec);
    }
#endif
    std::shared_ptr<C2Component> component;
    if (test->createComponent(name, &component) || !component) return 6;
    std::unique_ptr<FILE,decltype(&fclose)> in(fopen(argv[1],"rb"),fclose);
    std::unique_ptr<FILE,decltype(&fclose)> out(fopen(argv[2],"wb"),fclose);
    if (!in || !out) return 7;
    int result = decode(component, in.get(), out.get());
    auto release = component->release();
    return result || release ? 8 : 0;
}
