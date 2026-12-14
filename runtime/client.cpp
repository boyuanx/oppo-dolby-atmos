// Read-only client for the Android 17 lab's own libcodec2_client.so.
// The declarations below mirror its static entry points. No service registration.
#include <cstdint>
#include <functional>
#include <memory>
#define ANDROID_C2BUFFER_H_
typedef struct native_handle C2Handle;
#include <C2Component.h>
#include <cstdio>
extern "C" void ABinderProcess_startThreadPool();
#include <condition_variable>
#include <mutex>
#include <chrono>
#include <cstring>
#include <string>
#include <vector>

namespace android {
struct Codec2Client {
    struct Interface;
    struct Listener;
    struct Component {
        c2_status_t start();
        c2_status_t queue(std::list<std::unique_ptr<C2Work>>*);
        c2_status_t stop();
        c2_status_t release();
    };
    const std::string& getServiceName() const;
    static c2_status_t CreateComponentByName(const char*, const std::shared_ptr<Listener>&,
        std::shared_ptr<Component>*, std::shared_ptr<Codec2Client>*, size_t);
    static const std::vector<std::string>& GetServiceNames();
    static const std::vector<C2Component::Traits>& ListComponents();
    static std::shared_ptr<Interface> CreateInterfaceByName(
            const char*, std::shared_ptr<Codec2Client>*, size_t);
};
}

#include "remote.h"

int main(int argc, char **argv) {
    const bool listOnly = argc == 2 && !strcmp(argv[1], "--list");
    if (!listOnly && argc != 1 && argc != 5) return 64;
    ABinderProcess_startThreadPool();
    using Client = android::Codec2Client;
    setbuf(stdout, nullptr);
    for (const auto& service : Client::GetServiceNames())
        printf("store=%s\n", service.c_str());
    const auto& list = Client::ListComponents();
    printf("traits=%zu\n", list.size());
    for (const auto& trait : list) {
        if (listOnly) {
            printf("component=%s mime=%s owner=%s", trait.name.c_str(),
                   trait.mediaType.c_str(), trait.owner.c_str());
            for (const auto& alias : trait.aliases) printf(" alias=%s", alias.c_str());
            puts("");
            continue;
        }
        if (trait.mediaType == "audio/eac3-joc" || trait.name == "c2.android.aac.decoder"
                || trait.name == "c2.dolby.eac3.decoder")
            printf("component=%s mime=%s owner=%s\n", trait.name.c_str(),
                   trait.mediaType.c_str(), trait.owner.c_str());
    }
    if (listOnly) return list.empty() ? 1 : 0;
    auto aac = Client::CreateInterfaceByName("c2.android.aac.decoder", nullptr, 1);
    auto joc = Client::CreateInterfaceByName("c2.dolby.eac3.decoder", nullptr, 1);
    printf("AAC interface=%s Dolby interface=%s\n", aac ? "yes" : "no", joc ? "yes" : "no");
    if (!aac) return 1;
    if (argc == 1) return 0;
    if (strcmp(argv[3],"default1") && strcmp(argv[3],"default9") &&
        strcmp(argv[3],"vendor0_software") && strcmp(argv[3],"software")) return 64;
    if (!remote("c2.android.aac.decoder", argv[1], nullptr, nullptr)) return 2;
    return remote("c2.dolby.eac3.decoder", argv[2], argv[3], argv[4]) ? 0 : 3;
}
