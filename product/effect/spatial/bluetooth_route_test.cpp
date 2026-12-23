#include "bluetooth_route.h"
#include "speaker_lfe.h"
#include <cassert>
#include <cmath>
#include <vector>

// Feed the renderer its 1,216-frame response time. The direct path must stay at
// full level, whatever the renderer returns meanwhile.
static void prime(studio::BluetoothRoute& route, const float* frame,
                  std::chrono::steady_clock::time_point now) {
    using Path = studio::BluetoothRoute::Path;
    for (int left = 1216; left;) {
        const int n = std::min(left, 480);
        std::vector<float> src(n * 12), dst(n * 2, -.9f);
        for (int i = 0; i < n; ++i) std::copy_n(frame, 12, &src[12 * i]);
        assert(route.prepare(src.data(), n, now) == Path::BlendToDolby);
        route.finish(Path::BlendToDolby, src.data(), dst.data(), n);
        for (int i = 0; i < n; ++i) assert(dst[2 * i] == frame[0] && dst[2 * i + 1] == frame[1]);
        left -= n;
    }
}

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
    for (int hint : {0xff, 0x109, 0x10f, 0x120, -1}) {
        p[4] = hint;
        assert(mix.parameter(p, sizeof p) == Action::Invalid);
    }
    for (int hint = 0x110; hint <= 0x11f; ++hint) {
        p[4] = hint;
        assert(mix.parameter(p, sizeof p) == Action::Bluetooth && mix.bluetooth == hint);
        assert(mix.postMobile(hint) && mix.mobileIeq(hint) && mix.stereoProfile(hint) == 4);
        studio::BluetoothRoute route;
        float pcm[12]{};
        route.renew(hint, {});
        assert(route.prepare(pcm, 1, {}) == Path::StereoEffect);
        pcm[8] = .01f;
        assert(route.prepare(pcm, 1, {}) == Path::BlendToDolby);
        pcm[8] = 0;
        assert(route.prepare(pcm, 1, {}) != Path::StereoEffect);
    }
    for (int hint = 0x100; hint <= 0x108; ++hint) {
        p[4] = hint;
        assert(mix.parameter(p, sizeof p) == Action::Bluetooth && mix.bluetooth == hint);
        assert(mix.profile == -1);
        assert(mix.stereoProfile(hint) == (hint == 0x108 ? 4 : hint - 0x100));
        assert(mix.parameter(p, sizeof(p)-1) == Action::Invalid);
    }
    mix.setDevice(true, mix.kOutSpeaker, "");
    assert(mix.parameter(p, sizeof p) == Action::Bluetooth && mix.bluetooth == 0);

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

    // 2. Non-front activity on every lane 2..11 -> direct for the response time, smooth
    //    BlendToDolby (512 frames), then Dolby latched through silence.
    for (int lane = 2; lane < 12; ++lane) {
        studio::BluetoothRoute route;
        float src[n * 12]{}, dst[n * 2]{};
        src[12 * 10 + lane] = .01f;
        prime(route, src + 12 * 10, t);
        Path p0 = route.prepare(src, n, t);
        assert(p0 == Path::BlendToDolby);
        std::fill_n(dst, n * 2, .42f);
        route.finish(p0, src, dst, n);
        assert(dst[2 * (n - 1)] == .42f);

        // Next block with non-front is pure Dolby.
        assert(route.prepare(src, n, t + milliseconds(10)) == Path::Dolby);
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
        assert(route.directBlocks == 0 && route.dolbyBlocks == 7);
    }

    // 3. Confirmed 12 hint on front-only Atmos intro -> direct for the response time, BlendToDolby over 512 frames, then Dolby.
    {
        studio::BluetoothRoute route;
        float src[n * 12]{}, dst[n * 2]{};
        for (int i = 0; i < n; ++i) src[12 * i] = .5f;
        std::fill_n(dst, n * 2, .2f);

        route.renew(12, t);
        prime(route, src, t);
        Path p1 = route.prepare(src, n, t);
        assert(p1 == Path::BlendToDolby);
        route.finish(p1, src, dst, n);
        // Frame 0 weight = 1 - 1/512 -> mostly src (0.5) blended with dst (0.2).
        assert(dst[0] > .49f && dst[0] < .5f);
        // Frame 511 weight = 0 -> pure Dolby dst (0.2).
        assert(dst[2 * (n - 1)] == .2f);
        assert(route.prepare(src, n, t + milliseconds(10)) == Path::Dolby);
    }

    // 4. Mid-ramp non-front activity continues smooth BlendToDolby (no discontinuity).
    {
        studio::BluetoothRoute route;
        float src[n * 12]{}, dst[n * 2]{};
        for (int i = 0; i < n; ++i) src[12 * i] = .5f;
        route.renew(12, t);
        prime(route, src, t);
        Path p1 = route.prepare(src, n / 2, t);
        assert(p1 == Path::BlendToDolby);
        std::fill_n(dst, n * 2, .2f);
        route.finish(p1, src, dst, n / 2);
        assert(dst[0] > .49f && dst[n - 2] > .34f && dst[n - 2] < .36f);

        src[n / 2 * 12 + 4] = .1f;
        Path p2 = route.prepare(src + (n / 2) * 12, n / 2, t + milliseconds(5));
        assert(p2 == Path::BlendToDolby);
        std::fill_n(dst + n, n, .2f);
        route.finish(p2, src + (n / 2) * 12, dst + n, n / 2);
        assert(dst[n] > .34f && dst[n] < .36f);
        assert(dst[2 * n - 2] == .2f);
        assert(route.prepare(src + (n / 2) * 12, n / 2, t + milliseconds(10)) == Path::Dolby);
    }

    // 5. Gapless Atmos -> Stereo: trailing non-front within 200ms stays Dolby,
    // then front-only enters FadeToDirect (512-frame crossfade + 4800-frame zero drain) -> Direct.
    {
        studio::BluetoothRoute route;
        float src[n * 12]{}, dst[n * 2]{};
        src[3] = .2f;
        prime(route, src, t);
        assert(route.prepare(src, n, t) == Path::BlendToDolby);
        route.finish(Path::BlendToDolby, src, dst, n);
        assert(route.prepare(src, n, t + milliseconds(5)) == Path::Dolby);

        route.renew(2, t + milliseconds(10));
        // Trailing Atmos block within 200 ms grace goes to Dolby without invalidating hint=2.
        assert(route.prepare(src, n, t + milliseconds(50)) == Path::Dolby);

        // First front-only block starts FadeToDirect crossfade over 512 frames.
        std::fill_n(src, n * 12, 0.f);
        for (int i = 0; i < n; ++i) src[12 * i] = .6f;
        std::fill_n(dst, n * 2, .1f);
        Path fade = route.prepare(src, n, t + milliseconds(60));
        assert(fade == Path::FadeToDirect);
        route.finish(fade, src, dst, n);
        assert(dst[0] > .1f && dst[0] < .102f);
        assert(dst[2 * (n - 1)] == .6f);

        // Remaining drain blocks stay in FadeToDirect (feeding zeros to Dolby) while outputting pure dry src.
        int drained = n;
        for (; drained < 4800; drained += n) {
            std::fill_n(dst, n * 2, -.9f);
            Path d = route.prepare(src, n, t + milliseconds(70));
            assert(d == Path::FadeToDirect);
            route.finish(d, src, dst, n);
            assert(dst[0] == .6f && dst[2 * (n - 1)] == .6f);
        }

        // Once 4800 frames have drained, switch to pure Direct (zero Dolby calls).
        assert(route.prepare(src, n, t + milliseconds(170)) == Path::Direct);

        // Unexpected non-front after entering Direct invalidates hint=2, waits for the response again,
        // crossfades via BlendToDolby, and latches Dolby.
        src[5] = .3f;
        prime(route, src, t + milliseconds(175));
        Path back = route.prepare(src, n, t + milliseconds(180));
        assert(back == Path::BlendToDolby);
        route.finish(back, src, dst, n);
        std::fill_n(src, n * 12, 0.f);
        assert(route.prepare(src, n, t + milliseconds(190)) == Path::Dolby);
    }

    // 6. Trailing non-front past 200ms grace invalidates stereo hint.
    {
        studio::BluetoothRoute route;
        float src[n * 12]{}, dst[n * 2]{};
        src[2] = .1f;
        prime(route, src, t);
        assert(route.prepare(src, n, t) == Path::BlendToDolby);
        route.finish(Path::BlendToDolby, src, dst, n);
        route.renew(2, t);
        assert(route.prepare(src, n, t + milliseconds(250)) == Path::Dolby);
        std::fill_n(src, n * 12, 0.f);
        assert(route.prepare(src, n, t + milliseconds(260)) == Path::Dolby);
    }

    // 7. Stale hint expiration: hint expires after 8s, dolbyLatched preserved.
    {
        studio::BluetoothRoute route;
        float src[n * 12]{}, dst[n * 2]{};
        for (int i = 0; i < n / 2; ++i) src[12 * i] = .5f;
        route.renew(2, t);
        assert(route.prepare(src, n, t) == Path::Direct);
        // After 8s, hint expires but stays Direct (dolbyLatched == false).
        assert(route.prepare(src, n, t + seconds(9)) == Path::Direct);

        // STOP / RESET (default state) resets back to ProvisionalDirect.
        src[6] = .4f;
        assert(route.prepare(src, n, t + seconds(9)) == Path::BlendToDolby);
        route.finish(Path::BlendToDolby, src, dst, n);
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

    // Upmix needs a fresh, explicit selection. Every legacy hint replaces it.
    {
        studio::BluetoothRoute route;
        float src[n * 12]{};
        route.renew(0x100, t);
        assert(route.prepare(src, n, t) == Path::StereoEffect);
        route.renew(0x108, t + seconds(7));
        assert(route.prepare(src, n, t + seconds(8)) == Path::StereoEffect);
        assert(route.prepare(src, n, t + seconds(15)) == Path::Direct);
        for (int clear : {0, 2, 12}) {
            route.renew(0x104, t);
            assert(route.prepare(src, n, t) == Path::StereoEffect);
            route.renew(clear, t);
            assert(route.prepare(src, n, t) == (clear == 12 ? Path::BlendToDolby : Path::Direct));
        }
    }
    // Non-front audio overrides the upmix hint. A fresh request has to wait
    // for the original 7.1.4 renderer's complete zero drain before switching.
    for (int ch = 2; ch < 12; ++ch) {
        studio::BluetoothRoute route;
        float src[n * 12]{}, dst[n * 2]{};
        route.renew(0x108, t);
        assert(route.prepare(src, n, t) == Path::StereoEffect);
        src[12*n - 12 + ch] = .001f;
        prime(route, src + 12*n - 12, t);
        assert(route.prepare(src, n, t) == Path::BlendToDolby);
        route.finish(Path::BlendToDolby, src, dst, n);
        src[12*n - 12 + ch] = 0.f;
        assert(route.prepare(src, n, t) == Path::Dolby);
        route.renew(0x106, t);
        for (int i = 0; i < 4800; i += n) {
            assert(route.prepare(src, n, t) == Path::FadeToDirect);
            route.finish(Path::FadeToDirect, src, dst, n);
        }
        assert(route.prepare(src, n, t) == Path::StereoEffect);
    }
    // Surround PCM overrules a stereo hint until the next renewal is accepted.
    {
        studio::BluetoothRoute route;
        float src[n * 12]{};
        route.renew(0x104, t);
        assert(route.hinted());
        route.prepare(src, n, t);
        assert(route.hinted());
        src[5] = .1f;
        route.prepare(src, n, t);
        assert(!route.hinted() && route.fresh(t));
    }

    // Dolby returning in the middle of a fade to direct. The renderer has been
    // fed zeros, so the direct path has to come back up until they have passed.
    {
        studio::BluetoothRoute route;
        float src[n * 12]{}, dst[n * 2];
        for (int i = 0; i < n; ++i) src[12 * i] = .5f;
        route.renew(12, t);
        prime(route, src, t);
        assert(route.prepare(src, n, t) == Path::BlendToDolby);
        std::fill_n(dst, n * 2, .5f);
        route.finish(Path::BlendToDolby, src, dst, n);
        assert(route.prepare(src, n, t) == Path::Dolby);
        route.renew(2, t);
        assert(route.prepare(src, 100, t) == Path::FadeToDirect);
        std::fill_n(dst, n * 2, .5f);
        route.finish(Path::FadeToDirect, src, dst, 100);
        route.renew(12, t);
        // 1,116 frames of music are still in flight, then 100 of silence.
        float last = .5f;
        for (int frame = 0; frame < 1216 + 512; ++frame) {
            assert(route.prepare(src, 1, t) == Path::BlendToDolby);
            dst[0] = dst[1] = frame >= 1116 && frame < 1216 ? 0.f : .5f;
            route.finish(Path::BlendToDolby, src, dst, 1);
            assert(std::abs(dst[0] - .5f) < 1e-6f && std::abs(dst[0] - last) < 1e-6f);
            last = dst[0];
        }
        assert(route.prepare(src, 1, t) == Path::Dolby);
    }
    return 0;
}
