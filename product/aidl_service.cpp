// Source-build option for an isolated Android 17 vendor product with AIDL Codec2.
#include <android/binder_manager.h>
#include <android/binder_process.h>
#include <codec2/aidl/ComponentStore.h>
#include <codec2/aidl/ParamTypes.h>
#include <minijail.h>
#include <csignal>
#include <string>
#include <unistd.h>
#include "dolby_store.h"

namespace c2aidl = ::aidl::android::hardware::media::c2;

int main() {
    if (!c2aidl::utils::IsSelected()) return 1;
#if defined(ATMOS_GOLDFISH_V1)
    static_assert(c2aidl::IComponentStore::version == 1);
    constexpr auto suffix = "/default1";
#elif defined(ATMOS_GOLDFISH_V2)
    static_assert(c2aidl::IComponentStore::version == 2);
    constexpr auto suffix = "/default1";
#else
    static_assert(c2aidl::IComponentStore::version == 1);
    constexpr auto suffix = "/default9";
#endif
    const std::string name = std::string(c2aidl::IComponentStore::descriptor) + suffix;
    if (!AServiceManager_isDeclared(name.c_str())) return 2;
    constexpr auto policy = "/vendor/etc/seccomp_policy/android.hardware.media.c2-default-seccomp_policy";
    if (access(policy, R_OK)) return 3;
    std::signal(SIGPIPE, SIG_IGN);
    android::SetUpMinijail(policy,
        "/vendor/etc/seccomp_policy/android.hardware.media.c2-extended-seccomp_policy");
    ABinderProcess_setThreadPoolMaxThreadCount(8);
    ABinderProcess_startThreadPool();
    auto impl = checkedDolbyStore();
    if (!impl) return 4;
    auto service = ndk::SharedRefBase::make<c2aidl::utils::ComponentStore>(impl);
    if (!service || service->status() != C2_OK) return 5;
    if (AServiceManager_addService(service->asBinder().get(), name.c_str()) != EX_NONE)
        return 6;
    ABinderProcess_joinThreadPool();
    return 0;
}
