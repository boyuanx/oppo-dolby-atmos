#pragma once
#include <algorithm>
#include <cstdint>
#include <cstring>
#include <string_view>

namespace studio {
struct SpeakerMix {
    bool speaker = false, a2dp = false;
    int bluetooth = 0;
    int profile = -1;

    bool includeLfe = false;

    static constexpr int kUpmix = 0x100, kMobileIeq = 0x108;
    // bt12 carries the two Mobile sliders in the low nibble. Legacy
    // 0x108 already received Mobile in the session insert.
    static bool postMobile(int hint) { return hint >= 0x110 && hint <= 0x11f; }
    static bool mobileIeq(int hint) { return hint == kMobileIeq || postMobile(hint); }
    static bool stereoEffect(int hint) { return (hint >= kUpmix && hint < kMobileIeq) || mobileIeq(hint); }
    static int stereoProfile(int hint) { return mobileIeq(hint) ? 4 : hint - kUpmix; }

    static constexpr int kOutDevice = 133, kOutHeadphone = 136, kOutHeadset = 137, kOutSpeaker = 140;

    static const char* connectionLabel(std::string_view conn) {
        if (conn.empty()) return "";
        if (conn == "bt-a2dp") return "bt-a2dp";
        if (conn == "bt-le") return "bt-le";
        if (conn == "usb") return "usb";
        if (conn == "analog") return "analog";
        return "other";
    }

    void setDevice(bool single, int type, std::string_view conn) {
        speaker = single && type == kOutSpeaker && conn.empty();
        a2dp = single && (
            (conn == "bt-a2dp" && (type == kOutDevice || type == kOutHeadphone || type == kOutSpeaker))
            || (conn == "bt-le" && (type == kOutHeadset || type == kOutSpeaker))
            || (conn == "usb" && (type == kOutHeadset || type == kOutDevice))
            || (conn == "analog" && (type == kOutHeadset || type == kOutHeadphone)));
        bluetooth = 0;
    }

    enum class Action { Forward, Local, Bluetooth, Invalid };
    Action parameter(const void* data, size_t size) {
        int32_t p[5]{};
        if (size < 4 * sizeof(int32_t)) return Action::Forward;
        std::memcpy(p, data, std::min(size, sizeof(p)));
        const bool scalar = size == sizeof(p) && p[1] == 4 && p[2] == 4;
        if (p[3] == 0x53544254) {
            if (!scalar || (p[4] != 0 && p[4] != 2 && p[4] != 12 && !stereoEffect(p[4])))
                return Action::Invalid;
            bluetooth = a2dp ? p[4] : 0;
            return Action::Bluetooth;
        }
        if (p[3] == 0x53544c46) { // Studio-only Include LFE switch.
            if (!scalar || (p[4] != 0 && p[4] != 1)) return Action::Invalid;
            includeLfe = p[4] == 1;
            return Action::Local;
        }
        if (scalar && p[3] == 0x100) profile = p[4];
        return Action::Forward;
    }

    bool enabled() const {
        // Surround-boost speaker profiles already render LFE via Dolby's speaker virtualizer.
        return includeLfe && speaker && profile >= 0 && profile < 8 && (profile & 1) == 0;
    }

    // 48 kHz float 7.1.4 only. The input LFE is already band-limited.
    // Split it equally, using only the available headroom on each front.
    static void fold(float* samples, int frames) {
        for (int i = 0; i < frames; ++i, samples += 12) {
            float bass = samples[3] * 0.5f;
            if (bass == 0) continue;
            for (int c : {0, 1}) {
                float front = samples[c];
                samples[c] = std::clamp(front + bass, std::min(-1.f, front), std::max(1.f, front));
            }
        }
    }
};
}
