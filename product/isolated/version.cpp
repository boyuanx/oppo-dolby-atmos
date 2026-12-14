// Query both live stores via the Android 17 framework's V2 client.
#include <aidl/android/hardware/media/c2/IComponentStore.h>
#include <android/binder_manager.h>
#include <cstdio>
#include <string>

using Store = aidl::android::hardware::media::c2::IComponentStore;

int main(int argc, char **argv) {
    if ((argc != 2 && argc != 3) || (std::string(argv[1]) != "1" && std::string(argv[1]) != "2")) return 64;
    const char *second = argc == 3 ? argv[2] : "default1";
    if (argc == 3 && std::string(second) != (argv[1][0] == '1' ? "default9" : "software")) return 64;
    for (const std::string instance : {"default", second}) {
        std::string name = std::string(Store::descriptor) + "/" + instance;
        if (!AServiceManager_isDeclared(name.c_str())) return 1;
        auto store = Store::fromBinder(ndk::SpAIBinder(AServiceManager_checkService(name.c_str())));
        int32_t version = 0;
        std::string hash;
        if (!store || !store->getInterfaceVersion(&version).isOk()
                || !store->getInterfaceHash(&hash).isOk()) return 2;
        printf("%s version=%d hash=%s\n", name.c_str(), version, hash.c_str());
        int expected = instance == "default" ? 2 : argv[1][0] - '0';
        if (version != expected || hash != (expected == 1 ?
            "d4c3897135ef9475dee2021ac39a41ae79c7690e" :
            "2f7448ba8211c5cd1de7bd6c17fe7c5fd034ebbe")) return 3;
    }
}
