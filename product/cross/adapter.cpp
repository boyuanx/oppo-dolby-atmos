// Exercise V1 NDK parcels in one process or over a private two-process Binder RPC session.
#include <codec2/aidl/ComponentStore.h>
#include <aidl/android/hardware/media/c2/BpComponentStore.h>
#include <aidl/android/hardware/media/c2/BpConfigurable.h>
#include <cstdio>
#include "../dolby_store.h"
namespace hal = aidl::android::hardware::media::c2;
#include "audio.h"

static std::shared_ptr<hal::utils::ComponentStore> makeAdapter() {
    auto store = checkedDolbyStore();
    if (!store) return nullptr;
    printf("store=%s\n", store->getName().c_str());
    auto adapter = ndk::SharedRefBase::make<hal::utils::ComponentStore>(store);
    if (!adapter) return nullptr;
    printf("adapter_status=%d\n", adapter->status());
    return adapter->status() == C2_OK ? adapter : nullptr;
}

static int exercise(const ndk::SpAIBinder& binder, bool remote) {
    if (!binder.get()) return 4;
    std::shared_ptr<hal::IComponentStore> client = remote
            ? hal::IComponentStore::fromBinder(binder)
            : ndk::SharedRefBase::make<hal::BpComponentStore>(binder);
    if (!client) return 14;
    int32_t version = 0;
    std::string hash;
    if (!client->getInterfaceVersion(&version).isOk() ||
        !client->getInterfaceHash(&hash).isOk()) return 5;
    printf("binder_remote=%d version=%d hash=%s\n", AIBinder_isRemote(binder.get()), version, hash.c_str());
    if (version != 1 || hash != hal::IComponentStore::hash) return 6;

    std::vector<hal::IComponentStore::ComponentTraits> list;
    if (!client->listComponents(&list).isOk()) return 7;
    const std::string name = "c2.dolby.eac3.decoder";
    bool found = false;
    for (const auto& t : list) {
        printf("component=%s media=%s rank=%d\n", t.name.c_str(), t.mediaType.c_str(), t.rank);
        found |= t.name == name && t.mediaType == "audio/eac3-joc";
    }
    if (!found) return 8;
    std::shared_ptr<hal::IComponentInterface> intf;
    if (!client->createInterface(name, &intf).isOk() || !intf) return 9;
    std::shared_ptr<hal::IConfigurable> config;
    if (!intf->getConfigurable(&config).isOk() || !config) return 10;
    auto proxy = ndk::SharedRefBase::make<hal::BpConfigurable>(config->asBinder());
    std::string actual;
    if (!proxy->getName(&actual).isOk()) return 11;
    printf("configurable=%s\n", actual.c_str());
    if (actual != name) return 12;
    std::shared_ptr<hal::IComponentInterface> bad;
    auto missing = client->createInterface("c2.atmoslab.absent.decoder", &bad);
    printf("negative_status=%d empty=%d\n", missing.getServiceSpecificError(), !bad);
    if (missing.isOk() || bad) return 13;
    return remote ? lifecycle(client, name) : 0;
}

#include "transport.h"
int main(int argc, char** argv) {
    setbuf(stdout, nullptr);
    if (argc == 2 && std::string(argv[1]) == "--pair") return runPair();
    if (argc != 1) return 64;
    auto adapter = makeAdapter();
    return adapter ? exercise(adapter->asBinder(), false) : 3;
}
