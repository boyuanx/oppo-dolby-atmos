#include "stereo_upmix.h"
#include <cassert>

// A renderer that delays its input by 1,216 frames plus skew, then applies gain.
// Runs a whole signal through the mix in the given block sizes.
template<class Dry, class Wet>
static std::vector<float> run(int frames, std::vector<int> sizes, Dry dry, Wet wet) {
    studio::StereoUpmix mix;
    std::vector<float> src, scratch, dst, out;
    for (int t = 0, b = 0; t < frames; ++b) {
        const int n = std::min(sizes[b % sizes.size()], frames - t);
        src.assign(n*12, 0.f);
        scratch.assign(n*2, 0.f);
        dst.assign(n*2, 0.f);
        for (int i = 0; i < n; ++i) src[12*i] = src[12*i+1] = dry(t+i);
        assert(mix.process(src.data(), scratch.data(), dst.data(), n, [&](float*, float* o, int k) {
            for (int i = 0; i < k; ++i) o[2*i] = o[2*i+1] = wet(t+i-1216);
            return true;
        }));
        for (int i = 0; i < n; ++i) {
            assert(dst[2*i] == dst[2*i+1]);
            out.push_back(dst[2*i]);
        }
        t += n;
    }
    return out;
}

// Steady tones must keep their shape, even if the return is slightly late.
static void tones() {
    constexpr int seconds = 3;
    for (double hz : {35., 63., 1000.}) for (float boost : {1.f, 1.26f}) for (int skew : {0, 48}) {
        auto tone = [hz](int t) { return t < 0 ? 0.f : .4f * float(std::sin(2*M_PI*hz*t/48000)); };
        auto out = run(48000*seconds, {480}, tone, [&](int t) { return boost * tone(t - skew); });
        // Fit the fundamental over the last second. Everything else is distortion.
        double re = 0, im = 0, residual = 0, power = 0;
        const int from = 48000*(seconds-1);
        for (int i = 0; i < 48000; ++i) {
            re += out[from+i] * std::cos(2*M_PI*hz*i/48000) / 24000;
            im += out[from+i] * std::sin(2*M_PI*hz*i/48000) / 24000;
        }
        for (int i = 0; i < 48000; ++i) {
            const double fit = re*std::cos(2*M_PI*hz*i/48000) + im*std::sin(2*M_PI*hz*i/48000);
            residual += (out[from+i]-fit) * (out[from+i]-fit);
            power += fit * fit;
        }
        assert(std::sqrt(residual / power) < .003);
        assert(std::abs(std::hypot(re, im) / .4 - 1) < .01);
    }
}

// A loud return over a quiet passage may not exceed the dry peaks around it,
// jump at a block edge, or depend on the block size.
static void onsets() {
    auto dry = [](int t) {
        if (t < 0) return 0.f;
        const float slow = .2f * float(std::sin(2*M_PI*100*t/48000));
        return slow + (t % 24000 < 6000 ? .3f * float(std::sin(2*M_PI*3000*t/48000)) : 0.f);
    };
    auto wet = [&](int t) { return t < 0 ? 0.f : dry(t) * (t % 24000 < 6000 ? 1.9f : 1.f); };
    auto out = run(96000, {480}, dry, wet);
    assert(out == run(96000, {127, 960, 1, 241, 80}, dry, wet));
    double before = 0;
    for (int t = 4000; t < 96000; ++t) {
        float recent = 0;
        // The return is 1,311 frames late. Peaks count from 40 ms before to 10 ms after.
        for (int k = -1920; k <= 480; ++k) recent = std::max(recent, std::abs(dry(t-1311+k)));
        // Beyond that window the bound only decays, at most 1/2400 per frame.
        before = std::max(double(recent), before * (1 - 1./2400));
        assert(std::abs(out[t]) <= before * 1.0001);
        // Both tones at their steepest, plus the fastest gain change.
        assert(std::abs(out[t]-out[t-1]) < .5f*1.05f*2*M_PI*3000/48000 + .5f/96);
    }
}

static void silence() {
    // A ringing return after the music stops fades out without a hard cut.
    // The next passage starts at full level.
    auto dry = [](int t) {
        return t < 0 || (t >= 24000 && t < 72000) ? 0.f : .3f * float(std::sin(2*M_PI*200*t/48000));
    };
    auto wet = [&](int t) {
        return t < 24000 || t >= 72000 ? dry(t) : .3f * float(std::sin(2*M_PI*200*t/48000));
    };
    auto out = run(96000, {480}, dry, wet);
    const float slope = .3f*2*M_PI*200/48000;
    for (int t = 4000; t < 96000; ++t) assert(std::abs(out[t]-out[t-1]) < slope*1.1f + 1e-6f);
    float tail = 0, late = 0, next = 0;
    for (int t = 26000; t < 27000; ++t) tail = std::max(tail, std::abs(out[t]));
    for (int t = 60000; t < 72800; ++t) late = std::max(late, std::abs(out[t]));
    for (int t = 73400; t < 74000; ++t) next = std::max(next, std::abs(out[t]));
    assert(tail > .25f && late < 1e-4f && next > .299f);

    // A return that starts just before its dry reference must not leave the
    // gain pulled down at the start of the passage.
    auto fresh = [](int t) { return t < 24000 ? 0.f : .3f * float(std::sin(2*M_PI*200*(t-24000)/48000)); };
    out = run(48000, {480}, fresh, [&](int t) { return fresh(t + 20); });
    next = 0;
    for (int t = 25400; t < 26000; ++t) next = std::max(next, std::abs(out[t]));
    assert(next > .29f);
}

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
            // 1,216 frames of renderer response plus the gain's lookahead.
            float weight = std::clamp(float(frame - 1311 + 1)/512.f, 0.f, 1.f);
            assert(std::abs(dst[2*i] - (.01f - weight*.015f)) < 1e-7f);
            assert(std::abs(dst[2*i+1] - (-.005f + weight*.015f)) < 1e-7f);
        }
    }
    // Creation is not a failure, but a retry after one still is.
    assert(StereoUpmix::status(0x104, false, false) == 0x104 && StereoUpmix::status(0x104, true, true) == 0x104);
    assert(StereoUpmix::status(-1, true, false) == StereoUpmix::kPending);
    assert(StereoUpmix::status(-1, false, false) == StereoUpmix::kUnavailable);
    assert(StereoUpmix::status(-1, true, true) == StereoUpmix::kUnavailable);

    tones();
    onsets();
    silence();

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
