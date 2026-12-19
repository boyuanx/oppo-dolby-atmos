#include "speaker_lfe.h"
#include <cassert>

int main() {
    using Action = studio::SpeakerMix::Action;
    studio::SpeakerMix mix;
    int32_t on[]{0, 4, 4, 0x53544c46, 1};
    int32_t off[]{0, 4, 4, 0x53544c46, 0};
    int32_t invalid[]{0, 4, 4, 0x53544c46, 2};
    assert(mix.parameter(on, sizeof(on) - 1) == Action::Invalid);
    assert(mix.parameter(invalid, sizeof(invalid)) == Action::Invalid);
    assert(!mix.includeLfe);
    assert(!mix.enabled());
    mix.speaker = true;
    assert(!mix.enabled());
    for (int profile : {-1, 0, 1, 2, 3, 4, 5, 6, 7, 8}) {
        int32_t param[]{0, 4, 4, 0x100, profile};
        assert(mix.parameter(param, sizeof(param)) == Action::Forward);
        assert(!mix.enabled());
        assert(mix.parameter(on, sizeof(on)) == Action::Local);
        assert(mix.parameter(invalid, sizeof(invalid)) == Action::Invalid);
        assert(mix.enabled() == (profile >= 0 && profile < 8 && (profile & 1) == 0));
        mix.speaker = false;
        assert(!mix.enabled());
        mix.speaker = true;
        param[4] = 8;
        mix.parameter(param, sizeof(param) - 1);
        assert(mix.profile == profile);
        param[3] = 0x101;
        mix.parameter(param, sizeof(param));
        assert(mix.profile == profile);
        assert(mix.parameter(off, sizeof(off)) == Action::Local);
        assert(!mix.enabled());
    }

    int32_t btInvalid[]{0, 4, 4, 0x53544254, 4};
    assert(mix.parameter(btInvalid, sizeof(btInvalid)) == Action::Invalid);
    for (int value : {0, 2, 12}) {
        int32_t hint[]{0, 4, 4, 0x53544254, value};
        mix.a2dp = false;
        assert(mix.parameter(hint, sizeof(hint)) == Action::Bluetooth);
        assert(mix.bluetooth == 0);
        mix.a2dp = true;
        assert(mix.parameter(hint, sizeof(hint)) == Action::Bluetooth);
        assert(mix.bluetooth == value);
    }

    using S = studio::SpeakerMix;
    mix.setDevice(true, S::kOutSpeaker, "");
    assert(mix.speaker && !mix.a2dp && mix.bluetooth == 0);
    struct DevCase { bool single; int type; const char* conn; bool speaker; bool a2dp; };
    const DevCase cases[] = {
        {true, S::kOutDevice, "bt-a2dp", false, true},
        {true, S::kOutHeadphone, "bt-a2dp", false, true},
        {true, S::kOutSpeaker, "bt-a2dp", false, true},
        {true, S::kOutHeadset, "bt-le", false, true},
        {true, S::kOutSpeaker, "bt-le", false, true},
        {true, S::kOutHeadset, "usb", false, true},
        {true, S::kOutDevice, "usb", false, true},
        {true, S::kOutHeadset, "analog", false, true},
        {true, S::kOutHeadphone, "analog", false, true},
        {true, 130 /*OUT_ACCESSORY*/, "usb", false, false},
        {true, 146 /*OUT_BROADCAST*/, "bt-le", false, false},
        {true, 139 /*OUT_LINE_AUX*/, "analog", false, false},
        {true, 142 /*OUT_SPEAKER_SAFE*/, "", false, false},
        {true, S::kOutSpeaker, "hdmi", false, false},
        {false, S::kOutHeadset, "usb", false, false},
    };
    for (const auto& c : cases) {
        mix.bluetooth = 12;
        mix.setDevice(c.single, c.type, c.conn);
        assert(mix.speaker == c.speaker && mix.a2dp == c.a2dp && mix.bluetooth == 0);
    }
    assert(std::string_view(S::connectionLabel("")) == "");
    assert(std::string_view(S::connectionLabel("usb")) == "usb");
    assert(std::string_view(S::connectionLabel("vendor-secret")) == "other");

    float frames[4][12] = {{0,0,0,1}, {.75f,0,0,1}, {-.75f,0,0,-1}, {.2f,-.2f}};
    float before[4][12];
    std::memcpy(before, frames, sizeof(frames));
    studio::SpeakerMix::fold(frames[0], 4);
    assert(frames[0][0] == .5f && frames[0][1] == .5f);
    assert(frames[1][0] == 1 && frames[1][1] == .5f);
    assert(frames[2][0] == -1 && frames[2][1] == -.5f);
    assert(!std::memcmp(frames[3], before[3], sizeof(frames[3])));
    for (int i = 0; i < 4; ++i)
        assert(!std::memcmp(frames[i]+2, before[i]+2, 10*sizeof(float)));
}
