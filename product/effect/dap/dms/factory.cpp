// Disposable AVD only. Pair the AIDL effect factory with the reference AIDL core.
#include <android/binder_process.h>
#include <android/log.h>
#include <dlfcn.h>
#ifdef ROOMLAB_HEADPHONES
#include <aidl/android/hardware/audio/core/IModule.h>
#include <android/binder_manager.h>
#endif

static bool launch(const char* name, const char* method) {
    void* library = dlopen(name, RTLD_NOW | RTLD_LOCAL);
    auto start = library ? reinterpret_cast<void (*)()>(dlsym(library, method)) : nullptr;
    if (!start) {
        __android_log_print(ANDROID_LOG_ERROR, "DapFactory", "%s", dlerror());
        return false;
    }
    start();
    return true;
}

int main() {
    ABinderProcess_setThreadPoolMaxThreadCount(8);
    ABinderProcess_startThreadPool();
    if (!launch("libaudiocorehal.default.so", "registerServices") ||
        !launch("libaudioeffecthal.qti.so", "registerService")) return 1;
#ifdef ROOMLAB_HEADPHONES
    using namespace aidl::android::hardware::audio::core;
    auto module = IModule::fromBinder(ndk::SpAIBinder(
        AServiceManager_checkService("android.hardware.audio.core.IModule/default")));
    ModuleDebug debug{};
    debug.simulateDeviceConnections = true;
    if (!module || !module->setModuleDebug(debug).isOk()) {
        __android_log_print(ANDROID_LOG_ERROR, "DapFactory", "Headphone simulation unavailable");
    }
#endif
#ifdef ROOMLAB_PACED
    extern void startRoomPace();
    startRoomPace();
#endif
    ABinderProcess_joinThreadPool();
    return 0;
}
