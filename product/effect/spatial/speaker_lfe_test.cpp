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
    for (int profile : {0, 1, 2, 3, 4, -1}) {
        int32_t param[]{0, 4, 4, 0x100, profile};
        assert(mix.parameter(param, sizeof(param)) == Action::Forward);
        assert(!mix.enabled());
        assert(mix.parameter(on, sizeof(on)) == Action::Local);
        assert(mix.parameter(invalid, sizeof(invalid)) == Action::Invalid);
        assert(mix.enabled() == (profile == 0 || profile == 2 || profile == 3));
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
