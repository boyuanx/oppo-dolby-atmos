// Android 17 ARM64. SDK lab by default, ColorOS 17 target for Find X9 Ultra.
#include <android/binder_manager.h>
#include <android/binder_process.h>
#include <android/log.h>
#include <codec2/aidl/ComponentStore.h>
#include <codec2/aidl/ParamTypes.h>
#include <C2ComponentFactory.h>
#include <minijail.h>
#include <csignal>
#include <cstring>
#include <string_view>
#include <dlfcn.h>
#include <sys/system_properties.h>
#include <unistd.h>
#include <tuple>
#include <set>
#include "reflected_store.h"
#include "../dolby_store.h"

using Factory = std::tuple<C2String, C2ComponentFactory::CreateCodec2FactoryFunc,
                           C2ComponentFactory::DestroyCodec2FactoryFunc>;
namespace android {
std::shared_ptr<C2ComponentStore> GetTestComponentStore(std::vector<Factory>);
std::shared_ptr<C2ComponentStore> GetCodec2PlatformComponentStore();
}
namespace hal = aidl::android::hardware::media::c2;
static_assert(hal::IComponentStore::version == 2);
constexpr auto tag = "SwCodecLab";
constexpr const char *libraries[] = {
#include "compiled_factories.inc"
};
static_assert(std::size(libraries) == 37);

static std::shared_ptr<C2ComponentStore> expanded() {
    auto platform = android::GetCodec2PlatformComponentStore();
    auto dolby = android::GetCodec2DolbyComponentStore();
    if (!platform || !dolby || !platform->getParamReflector() || !dolby->getParamReflector())
        return {};
    auto descriptors = std::make_shared<SoftwareDescriptors>(platform, dolby);
    std::vector<Factory> factories;
    for (const auto *name : libraries) {
        void *lib = dlopen(name, RTLD_NOW | RTLD_LOCAL | RTLD_NODELETE);
        if (!lib) {
            __android_log_print(ANDROID_LOG_ERROR, tag, "%s: %s", name, dlerror());
            return {};
        }
        auto make = reinterpret_cast<C2ComponentFactory::CreateCodec2FactoryFunc>(
                dlsym(lib, "CreateCodec2Factory"));
        auto destroy = reinterpret_cast<C2ComponentFactory::DestroyCodec2FactoryFunc>(
                dlsym(lib, "DestroyCodec2Factory"));
        if (!make || !destroy) return {};
        factories.emplace_back(name, make, destroy);
    }
    auto store = android::GetTestComponentStore(std::move(factories));
    if (!store) return {};
    // Some devices ship the xHE-AAC library but don't expose its encoder.
    // Preserve the active name/MIME pairs, not a fixed SDK trait count.
    using Inventory = std::multiset<std::pair<C2String, C2String>>;
    Inventory expected, actual;
    for (const auto& t : platform->listComponents()) {
        if (!t || t->name == "c2.dolby.eac3.decoder") return {};
        expected.emplace(t->name, t->mediaType);
    }
    if (expected.count({"c2.android.aac.decoder", "audio/mp4a-latm"}) != 1) return {};
    expected.emplace("c2.dolby.eac3.decoder", "audio/eac3-joc");
    for (const auto& t : store->listComponents()) {
        if (!t) return {};
        actual.emplace(t->name, t->mediaType);
    }
    __android_log_print(ANDROID_LOG_INFO, tag, "platform=%zu expanded=%zu exact=%d",
                        expected.size() - 1, actual.size(), expected == actual);
    if (actual != expected) return {};
    return std::make_shared<ReflectedStore>(store, descriptors);
}

int main(int, char **argv) {
    char build[PROP_VALUE_MAX] = {};
#ifdef ATMOS_FIND_X9_ULTRA_17
    __system_property_get("ro.build.display.id", build);
    const std::string_view display(build);
    if (!display.starts_with("CPH2841_17.") && !display.starts_with("PMA110_17.")) return 1;
#else
    __system_property_get("ro.build.fingerprint", build);
    if (!strstr(build, "sdk_phone64_arm64/emu64a:17/") ||
        !strstr(build, "/16571990:userdebug/test-keys")) return 1;
#endif
    constexpr auto base = "/apex/com.android.media.swcodec/etc/seccomp_policy/mediaswcodec.policy";
    if (access(base, R_OK)) return 2;
    std::signal(SIGPIPE, SIG_IGN);
    android::SetUpMinijail(base, "/vendor/etc/seccomp_policy/mediaswcodec.policy");
    if (strlen(argv[0]) >= strlen("media.swcodec")) strcpy(argv[0], "media.swcodec");
    ABinderProcess_setThreadPoolMaxThreadCount(64);
    ABinderProcess_startThreadPool();
    const auto name = std::string(hal::IComponentStore::descriptor) + "/software";
    if (!hal::utils::IsSelected() || !AServiceManager_isDeclared(name.c_str())) return 3;
    auto store = expanded();
    const bool added = !!store;
    if (!store) store = android::GetCodec2PlatformComponentStore();
    if (!store) return 4;
    auto service = ndk::SharedRefBase::make<hal::utils::ComponentStore>(store);
    if (!service || service->status() != C2_OK) return 5;
    auto result = AServiceManager_addService(service->asBinder().get(), name.c_str());
    __android_log_print(ANDROID_LOG_INFO, tag, "software v2 expanded=%d registration=%d", added, result);
    if (result != EX_NONE) return 6;
    ABinderProcess_joinThreadPool();
    return 0;
}
