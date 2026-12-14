#pragma once
#include <C2Component.h>
#include <memory>

namespace android {
// Private C++ export in the pinned OS3 store. Requires the platform libc++ ABI.
std::shared_ptr<C2ComponentStore> GetCodec2DolbyComponentStore();
}

inline std::shared_ptr<C2ComponentStore> checkedDolbyStore() {
    auto store = android::GetCodec2DolbyComponentStore();
    if (store) {
        for (const auto& item : store->listComponents()) {
            if (item && item->name == "c2.dolby.eac3.decoder" &&
                    item->mediaType == "audio/eac3-joc") return store;
        }
    }
    return nullptr;
}
