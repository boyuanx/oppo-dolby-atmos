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

    // Pause and skip can clear the lease several times while audio drains.
    route = {};
    for (int i = 0; i < n; ++i) src[i*12] = .5f;
    route.renew(2, t);
    route.process(src, dst, tmp, n, t);
    route.renew(0, t);
    route.renew(0, t + milliseconds(60));
    std::fill_n(dst, 2*n, .9f);
    route.process(src, dst, tmp, n, t + milliseconds(70));
    assert(dst[0] == .5f && dst[2*n-2] == .5f);
    std::fill_n(dst, 2*n, .9f);
    route.process(src, dst, tmp, n/2, t + milliseconds(81));
    assert(dst[0] > .5f && dst[0] < .501f && dst[n-2] == .7f);
    route.renew(2, t + milliseconds(82));
    route.process(src, dst+n, tmp, n/2, t + milliseconds(82));
    assert(dst[n] < .7f && dst[n] > .699f && dst[2*n-2] == .5f);

    // Authorized layout changes ramp in both directions.
    route.renew(12, t + milliseconds(90));
    route.process(src, dst, tmp, n, t + milliseconds(90));
    assert(dst[0] > .499f && dst[0] < .5f && dst[2*n-2] == .24f);
    route.renew(2, t + milliseconds(100));
    route.process(src, dst, tmp, n, t + milliseconds(100));
    assert(dst[0] > .24f && dst[0] < .241f && dst[2*n-2] == .5f);

    route.renew(0, t + milliseconds(110));
    // A burst of queued frames must also bound the hold without clock progress.
    for (int i = 0; i < 9; ++i) {
        std::fill_n(dst, 2*n, .9f);
        route.process(src, dst, tmp, n, t + milliseconds(110));
        if (i < 7) assert(dst[2*n-2] == .5f);
        if (i == 7) assert(dst[2*n-2] == .7f);
    }
    assert(dst[2*n-2] == .9f);

    route.renew(2, t + seconds(1));
    route.process(src, dst, tmp, n, t + seconds(1));
    route.renew(0, t + seconds(1));
    src[3] = .2f;
    std::fill_n(dst, 2*n, .9f);
    route.process(src, dst, tmp, n, t + seconds(1));
    assert(dst[0] == .9f && dst[2*n-2] == .9f);
}
