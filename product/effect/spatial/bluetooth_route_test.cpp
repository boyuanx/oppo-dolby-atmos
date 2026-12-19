#include "bluetooth_route.h"
#include "speaker_lfe.h"
#include <cassert>
#include <cmath>

int main() {
    using Action = studio::SpeakerMix::Action;
    using Path = studio::BluetoothRoute::Path;
    using namespace std::chrono;

    // SpeakerMix parameter validation.
    studio::SpeakerMix mix;
    int32_t p[]{0, 4, 4, 0x53544254, 2};
    assert(mix.parameter(p, sizeof p) == Action::Bluetooth && !mix.bluetooth);
    mix.a2dp = true;
    assert(mix.parameter(p, sizeof p) == Action::Bluetooth && mix.bluetooth == 2);
    p[4] = 12;
    assert(mix.parameter(p, sizeof p) == Action::Bluetooth && mix.bluetooth == 12);
    p[4] = 0;
    assert(mix.parameter(p, sizeof p) == Action::Bluetooth && mix.bluetooth == 0);
    p[4] = 6;
    assert(mix.parameter(p, sizeof p) == Action::Invalid);

    constexpr int n = 512;
    steady_clock::time_point t{};

    // 1. Cold start (no hint) with front-only audio -> Direct, zero Dolby calls.
    {
        studio::BluetoothRoute route;
        float src[n * 12]{}, dst[n * 2]{};
        for (int i = 0; i < n; ++i) {
            src[12 * i] = .25f;
            src[12 * i + 1] = -.25f;
        }
        assert(route.prepare(src, n, t) == Path::Direct);
        std::fill_n(dst, n * 2, .99f);
        route.finish(Path::Direct, src, dst, n);
        assert(dst[0] == .25f && dst[1] == -.25f);
        assert(dst[2 * n - 2] == .25f && dst[2 * n - 1] == -.25f);
        assert(route.directBlocks == 1 && route.dolbyBlocks == 0);

        // renew(0) (EQ power off / pause / session release) preserves Direct.
        route.renew(0, t + milliseconds(10));
        assert(route.prepare(src, n, t + milliseconds(20)) == Path::Direct);
        assert(route.directBlocks == 2 && route.dolbyBlocks == 0);
    }

    // 2. Non-front activity on every lane 2..11 -> immediate Dolby, latched through silence.
    for (int lane = 2; lane < 12; ++lane) {
        studio::BluetoothRoute route;
        float src[n * 12]{}, dst[n * 2]{};
        src[12 * 10 + lane] = .01f;
        assert(route.prepare(src, n, t) == Path::Dolby);
        std::fill_n(dst, n * 2, .42f);
        route.finish(Path::Dolby, src, dst, n);
        assert(dst[0] == .42f && dst[2 * n - 1] == .42f);

        // Subsequent silent/front-only passage stays latched in Dolby.
        std::fill_n(src, n * 12, 0.f);
        src[0] = .3f;
        assert(route.prepare(src, n, t + milliseconds(20)) == Path::Dolby);

        // renew(0) (EQ off / pause) and expired hint keep Dolby latched.
        route.renew(0, t + milliseconds(30));
        assert(route.prepare(src, n, t + seconds(10)) == Path::Dolby);
        assert(route.directBlocks == 0 && route.dolbyBlocks == 3);
    }

    // 3. Confirmed 12 hint on front-only Atmos intro -> BlendToDolby over 512 frames, then Dolby.
    {
        studio::BluetoothRoute route;
        float src[n * 12]{}, dst[n * 2]{};
        for (int i = 0; i < n; ++i) src[12 * i] = .5f;
        std::fill_n(dst, n * 2, .2f);

        route.renew(12, t);
        Path p1 = route.prepare(src, n, t);
        assert(p1 == Path::BlendToDolby);
        route.finish(p1, src, dst, n);
        // Frame 0 weight = 1 - 1/512 -> mostly src (0.5) blended with dst (0.2).
        assert(dst[0] > .49f && dst[0] < .5f);
        // Frame 511 weight = 0 -> pure Dolby dst (0.2).
        assert(dst[2 * (n - 1)] == .2f);
        assert(route.prepare(src, n, t + milliseconds(10)) == Path::Dolby);
    }

    // 4. Mid-ramp non-front activity snaps immediately to Dolby (no dropped surround).
    {
        studio::BluetoothRoute route;
        float src[n * 12]{}, dst[n * 2]{};
        for (int i = 0; i < n / 2; ++i) src[12 * i] = .5f;
        route.renew(12, t);
        Path p1 = route.prepare(src, n / 2, t);
        assert(p1 == Path::BlendToDolby);
        std::fill_n(dst, n * 2, .2f);
        route.finish(p1, src, dst, n / 2);
        assert(dst[0] > .49f && dst[n - 2] > .34f && dst[n - 2] < .36f);

        src[n / 2 * 12 + 4] = .1f;
        Path p2 = route.prepare(src + (n / 2) * 12, n / 2, t + milliseconds(5));
        assert(p2 == Path::Dolby);
        std::fill_n(dst + n, n, .2f);
        route.finish(p2, src + (n / 2) * 12, dst + n, n / 2);
        assert(dst[n] == .2f);
    }

    // 5. Gapless Atmos -> Stereo: trailing non-front within 200ms stays Dolby,
    // then front-only enters FadeToDirect (512 frames) -> Direct.
    {
        studio::BluetoothRoute route;
        float src[n * 12]{}, dst[n * 2]{};
        src[3] = .2f;
        assert(route.prepare(src, n, t) == Path::Dolby);

        route.renew(2, t + milliseconds(10));
        // Trailing Atmos block within 200 ms grace goes to Dolby without invalidating hint=2.
        assert(route.prepare(src, n, t + milliseconds(50)) == Path::Dolby);

        // First front-only block starts FadeToDirect over 512 frames.
        std::fill_n(src, n * 12, 0.f);
        for (int i = 0; i < n; ++i) src[12 * i] = .6f;
        std::fill_n(dst, n * 2, .1f);
        Path fade = route.prepare(src, n, t + milliseconds(60));
        assert(fade == Path::FadeToDirect);
        route.finish(fade, src, dst, n);
        assert(dst[0] > .1f && dst[0] < .102f);
        assert(dst[2 * (n - 1)] == .6f);

        // Next block is pure Direct.
        assert(route.prepare(src, n, t + milliseconds(70)) == Path::Direct);

        // Unexpected non-front after entering Direct invalidates hint=2 and latches Dolby.
        src[5] = .3f;
        assert(route.prepare(src, n, t + milliseconds(80)) == Path::Dolby);
        std::fill_n(src, n * 12, 0.f);
        assert(route.prepare(src, n, t + milliseconds(90)) == Path::Dolby);
    }

    // 6. Trailing non-front past 200ms grace invalidates stereo hint.
    {
        studio::BluetoothRoute route;
        float src[n * 12]{};
        src[2] = .1f;
        assert(route.prepare(src, n, t) == Path::Dolby);
        route.renew(2, t);
        assert(route.prepare(src, n, t + milliseconds(250)) == Path::Dolby);
        std::fill_n(src, n * 12, 0.f);
        assert(route.prepare(src, n, t + milliseconds(260)) == Path::Dolby);
    }

    // 7. Stale hint expiration: hint expires after 8s, dolbyLatched preserved.
    {
        studio::BluetoothRoute route;
        float src[n * 12]{};
        for (int i = 0; i < n / 2; ++i) src[12 * i] = .5f;
        route.renew(2, t);
        assert(route.prepare(src, n, t) == Path::Direct);
        // After 8s, hint expires but stays Direct (dolbyLatched == false).
        assert(route.prepare(src, n, t + seconds(9)) == Path::Direct);

        // STOP / RESET (default state) resets back to ProvisionalDirect.
        src[6] = .4f;
        assert(route.prepare(src, n, t + seconds(9)) == Path::Dolby);
        route = {};
        std::fill_n(src, n * 12, 0.f);
        for (int i = 0; i < n / 2; ++i) src[12 * i] = .5f;
        assert(route.prepare(src, n, t + seconds(10)) == Path::Direct);
    }

    // 8. Non-finite / out-of-range front samples are clamped in Direct.
    {
        studio::BluetoothRoute route;
        float src[12]{NAN, 2.f};
        float dst[2]{.5f, .5f};
        assert(route.prepare(src, 1, t) == Path::Direct);
        route.finish(Path::Direct, src, dst, 1);
        assert(dst[0] == 0.f && dst[1] == 1.f);
    }

    return 0;
}
