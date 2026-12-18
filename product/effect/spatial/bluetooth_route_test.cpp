#include "bluetooth_route.h"
#include "speaker_lfe.h"
#include <cassert>

int main() {
    studio::SpeakerMix mix;
    int32_t p[]{0, 4, 4, 0x53544254, 2};
    using Action = studio::SpeakerMix::Action;
    assert(mix.parameter(p, sizeof p) == Action::Bluetooth && !mix.bluetooth);
    mix.a2dp = true;
    assert(mix.parameter(p, sizeof p) == Action::Bluetooth && mix.bluetooth == 2);
    p[4] = 6;
    assert(mix.parameter(p, sizeof p) == Action::Invalid);
    using namespace std::chrono;
    steady_clock::time_point t{};
    studio::BluetoothRoute route;
    constexpr int n = 512;
    float src[n*12]{}, dst[n*2]{}, tmp[n*2]{};
    src[(n-1)*12] = .5f;
    route.process(src, dst, tmp, n, t);
    assert(dst[n*2-2] == 0);
    route.renew(2, t);
    route.process(src, dst, tmp, n, t);
    assert(dst[n*2-2] == .5f);
    src[n*12-1] = 1;
    dst[0] = .9f;
    route.process(src, dst, tmp, n, t);
    assert(dst[0] == .9f);
    src[n*12-1] = 0;
    route.renew(2, t);
    route.process(src, dst, tmp, n, t);
    assert(dst[0] == .9f);
    route.renew(12, t);
    route.process(src, dst, tmp, n, t);
    assert(dst[n*2-2] == .24f);
    dst[n*2-2] = .1f;
    route.process(src, dst, tmp, n, t + seconds(9));
    assert(dst[n*2-2] == .1f);
    route.renew(2, t + seconds(10));
    route.renew(0);
    route.process(src, dst, tmp, n);
    assert(dst[n*2-2] == .1f);
}
