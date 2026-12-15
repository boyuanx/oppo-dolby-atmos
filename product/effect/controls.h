#pragma once

#include <cstdint>
#include <cstring>
#include "parametric.h"

namespace atmos {
// Android effect_param_t, one int32 ID, then a fixed-size native-endian value.
inline bool setControl(Parametric& dsp, const void* data, size_t bytes) {
    int32_t v[8 + 31]{};
    if (!data || bytes < 16 || bytes > sizeof(v) || bytes % 4) return false;
    memcpy(v, data, bytes);
    if (v[1] != 4 || v[2] != int(bytes) - 16) return false;
    if (v[3] == 4 && bytes >= 32 && v[5] == int(bytes / 4) - 8)
        return dsp.setProfile(v[4], v[5], v[6], v[7], v + 8);
    if (v[3] == 1 && v[2] == 24 && v[8] <= 0)
        return dsp.setBand(v[4], v[5], v[6], v[7] / 1000., v[8] / 100., v[9]);
    if (v[3] == 2 && v[2] == 12 && (v[6] == 0 || v[6] == 1))
        return dsp.setLevel(v[4], v[5] / 100., v[6]);
    return false;
}
}
