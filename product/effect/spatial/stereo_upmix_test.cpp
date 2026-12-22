#include "stereo_upmix.h"
#include <cassert>

int main() {
    using studio::StereoUpmix;
    std::vector<uint8_t> bytes;
    for (int value : {-1, 0x100, 0x107, 0x108}) {
        StereoUpmix::reply(bytes, value);
        int32_t expected[] = {0, 4, 4, 0x53545550, value};
        assert(bytes.size() == sizeof(expected) && !std::memcmp(bytes.data(), expected, sizeof(expected)));
        assert(StereoUpmix::request(bytes.data(), 16));
        assert(StereoUpmix::request(bytes.data(), bytes.size()));
        assert(!StereoUpmix::request(bytes.data(), 15));
        expected[2] = 28;
        assert(!StereoUpmix::request(expected, sizeof(expected)));
    }

    // A very quiet stereo passage. Simulate a +17.3 dB return with
    // swapped ears so direct and processed samples are distinguishable.
    constexpr int n = 480;
    float src[n*12]{}, scratch[n*2]{}, dst[n*2]{};
    for (int i = 0; i < n; ++i) {
        src[i*12] = .01f;
        src[i*12 + 1] = -.005f;
    }
    StereoUpmix mix;
    auto render = [](float* in, float* out, int frames) {
        for (int i = 0; i < frames; ++i) {
            assert(in[2*i] == .01f && in[2*i+1] == -.005f);
            out[2*i] = in[2*i+1] * 7.33f;
            out[2*i+1] = in[2*i] * 7.33f;
        }
        return true;
    };
    for (int block = 0; block < 6; ++block) {
        assert(mix.process(src, scratch, dst, n, render));
        assert(mix.audible() == (block >= 2));
        for (int i = 0; i < n; ++i) {
            int frame = block*n + i;
            float weight = std::clamp(float(frame - 1216 + 1)/512.f, 0.f, 1.f);
            assert(std::abs(dst[2*i] - (.01f - weight*.015f)) < 1e-7f);
            assert(std::abs(dst[2*i+1] - (-.005f + weight*.015f)) < 1e-7f);
        }
    }
    // High-crest and low-crest returns trigger the peak and RMS guards
    // respectively. Sudden silence only mutes after the reference delay.
    std::fill_n(src, n*12, 0.f);
    assert(mix.process(src, scratch, dst, n, [](float*, float* out, int frames) {
        std::fill_n(out, frames*2, 0.f);
        out[0] = 1.f;
        return true;
    }));
    assert(std::abs(dst[0] - .01f) < 1e-7f);
    auto loud = [](float*, float* out, int frames) {
        std::fill_n(out, frames*2, 1.f);
        return true;
    };
    assert(mix.process(src, scratch, dst, n, loud));
    assert(std::abs(dst[0] - std::sqrt(.0000625f)) < 1e-7f);
    assert(mix.process(src, scratch, dst, 256, loud));
    assert(dst[0] > 0.f);
    assert(mix.process(src, scratch, dst, n, loud));
    for (float sample : dst) assert(sample == 0.f);

    // A dropped queue or corrupt output signals direct fallback.
    assert(!mix.process(src, scratch, dst, n, [](float*, float*, int) { return false; }));
    assert(!mix.process(src, scratch, dst, n, [](float*, float* out, int frames) {
        out[2*frames - 1] = NAN;
        return true;
    }));
    studio::UpmixTail tail;
    std::fill_n(dst, n*2, .25f);
    tail.finish(true, dst, n);
    std::fill_n(dst, n*2, 0.f);
    tail.finish(false, dst, 48);
    tail.finish(false, dst+96, n-48);
    assert(dst[0] < .25f && dst[0] > .24f);
    assert(dst[95] == .125f && dst[96] < .125f && dst[96] > .12f);
    for (int j = 190; j < n*2; ++j) assert(dst[j] == 0.f);
}
