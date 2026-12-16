#pragma once
#include <aidl/android/hardware/audio/effect/IEffect.h>

struct EndpointCallback {
    void* context;
    bool (*render)(void*, const float*, float*, int);
};

std::shared_ptr<aidl::android::hardware::audio::effect::IEffect>
makeEndpoint(EndpointCallback callback);
