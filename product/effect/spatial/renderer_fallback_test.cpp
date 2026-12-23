#include "renderer_fallback.h"
#include <cassert>
#include <limits>
#include <vector>

int main() {
    constexpr int n = 480;
    studio::RendererFallback fallback;
    std::vector<float> src(n*12), dst(n*2);
    int calls = 0;
    bool healthy = true;
    auto render = [&](const float*, float* out, int frames) {
        ++calls;
        if (healthy) std::fill_n(out, 2*frames, .5f);
        return healthy;
    };
    auto step = [&] { fallback.process(src.data(), src.data(), dst.data(), n, render); };

    step();
    assert(calls == 1 && !fallback.failed() && dst[0] == .5f && dst[2*n-1] == .5f);

    // The first failure latches. The renderer is never called again, and the
    // output leaves its last sample over 96 frames.
    healthy = false;
    for (int i = 0; i < n; ++i) src[12*i] = src[12*i+1] = -.25f;
    step();
    assert(calls == 2 && fallback.failed());
    assert(dst[0] < .5f && dst[0] > .49f);
    for (int i = 1; i < n; ++i) assert(std::abs(dst[2*i] - dst[2*i-2]) < .75f/96 + 1e-6f);
    for (int i = 95; i < n; ++i) assert(dst[2*i] == -.25f && dst[2*i+1] == -.25f);
    healthy = true;
    step();
    assert(calls == 2 && dst[0] == -.25f);

    // Each channel reaches its own side, center both. LFE is left to SpeakerMix.
    const float expected[12][2] = {{1,0}, {0,1}, {.7071f,.7071f}, {0,0}, {.7071f,0}, {0,.7071f},
            {.7071f,0}, {0,.7071f}, {.5f,0}, {0,.5f}, {.5f,0}, {0,.5f}};
    for (int ch = 0; ch < 12; ++ch) {
        std::fill(src.begin(), src.end(), 0.f);
        src[ch] = 1;
        step();
        assert(dst[0] == expected[ch][0] && dst[1] == expected[ch][1]);
        assert(dst[2] == 0 && dst[3] == 0);
    }

    // A full-scale sum lowers both ears together and never clips.
    for (int i = 0; i < n; ++i) for (int ch = 0; ch < 12; ++ch) src[12*i+ch] = ch % 2 ? .5f : 1.f;
    step();
    for (int i = 0; i < n; ++i) {
        assert(dst[2*i] <= 1.f && dst[2*i] > .99f);
        assert(std::abs(dst[2*i+1] / dst[2*i] - dst[1] / dst[0]) < 1e-6f);
    }
    std::fill(src.begin(), src.end(), std::numeric_limits<float>::max());
    src[0] = std::numeric_limits<float>::quiet_NaN();
    src[3] = std::numeric_limits<float>::infinity();
    step();
    for (float v : dst) assert(std::isfinite(v) && std::abs(v) <= 1.f);

    // Once the owner has cleaned the queues, the renderer takes over again.
    fallback.recover();
    step();
    assert(calls == 3 && !fallback.failed() && dst[0] == .5f);

    // A corrupt return is a failure too.
    std::fill(src.begin(), src.end(), .125f);
    fallback.process(src.data(), src.data(), dst.data(), n, [](const float*, float* out, int frames) {
        std::fill_n(out, 2*frames, .5f);
        out[2*frames-1] = NAN;
        return true;
    });
    assert(fallback.failed());
    for (float v : dst) assert(std::isfinite(v));

    // A route to direct feeds the renderer silence while it fades out. The fold
    // has no response to play out, so it has to keep following the real input.
    for (bool fails : {false, true}) {
        fallback.recover();
        std::vector<float> silence(n*12), real(n*12, 0.f);
        for (int i = 0; i < n; ++i) real[12*i] = real[12*i+1] = .5f;
        auto drain = [&](const float* in, float* out, int frames) {
            assert(in == silence.data());
            std::fill_n(out, 2*frames, .5f); // Still ringing out.
            return !fails;
        };
        fallback.process(real.data(), real.data(), dst.data(), n, [](const float*, float* out, int frames) {
            std::fill_n(out, 2*frames, .5f);
            return true;
        });
        for (int block = 0; block < 3; ++block) {
            fallback.process(silence.data(), real.data(), dst.data(), n, drain);
            for (float v : dst) assert(std::abs(v - .5f) < 1e-6f);
        }
        assert(fallback.failed() == fails);
    }
}
