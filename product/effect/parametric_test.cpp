// Offline, deterministic PCM. Build with clang++ -std=c++17 -O2.
#include "controls.h"

#include <chrono>
#include <cstdio>
#include <cstdlib>
#include <vector>

namespace {
constexpr int rate = 48000, channels = 12, bands = 31;
constexpr double hz[bands] = {20, 25, 31.5, 40, 50, 63, 80, 100, 125, 160, 200,
    250, 315, 400, 500, 630, 800, 1000, 1250, 1600, 2000, 2500, 3150, 4000,
    5000, 6300, 8000, 10000, 12500, 16000, 20000};
constexpr double q = 4.318;
using atmos::Parametric;

void check(bool success, const char* name) {
    if (!success) {
        std::fprintf(stderr, "FAIL %s\n", name);
        std::exit(1);
    }
}

// Goertzel response of one channel to an impulse, including fractional Hz.
double response(const std::vector<float>& pcm, int ch, double frequency) {
    const double w = 6.283185307179586 * frequency / rate;
    const double coeff = 2 * std::cos(w);
    double y1 = 0, y2 = 0;
    for (size_t i = ch; i < pcm.size(); i += channels) {
        const double y = pcm[i] + coeff * y1 - y2;
        y2 = y1;
        y1 = y;
    }
    return 20 * std::log10(std::hypot(y1 - std::cos(w) * y2, std::sin(w) * y2) / 0.125);
}

void impulse(Parametric& eq, std::vector<float>& pcm, int solo = -1) {
    std::fill(pcm.begin(), pcm.end(), 0);
    for (int i = 0; i < channels; ++i)
        if (solo == -1 || i == solo) pcm[i] = 0.125f;
    eq.reset();
    eq.process(pcm.data(), pcm.data(), pcm.size() / channels);
}

void matrix() {
    Parametric eq;
    std::vector<float> pcm(rate * channels);
    double error = 0, neighbor = 0;
    for (int b = 0; b < bands; ++b) {
        check(eq.configure(rate, channels), "configure");
        for (int c = 0; c < channels; ++c)
            check(eq.setBand(c, b, hz[b], q, -1 - c), "cut");
        impulse(eq, pcm);
        for (int c = 0; c < channels; ++c) {
            const double actual = response(pcm, c, hz[b]);
            check(std::isfinite(actual), "center finite");
            error = std::max(error, std::abs(actual + 1 + c));
            for (int adjacent : {b - 1, b + 1}) {
                if (adjacent < 0 || adjacent >= bands) continue;
                const double a = response(pcm, c, hz[adjacent]);
                check(std::isfinite(a) && a <= 0.001 && a > actual * 0.35, "adjacent separation");
                neighbor = std::max(neighbor, -a);
            }
        }
    }
    std::printf("centers=%d max_error_db=%.6f max_adjacent_cut_db=%.4f Q=%.3f\n",
                channels * bands, error, neighbor, q);
    check(error < 0.002, "center accuracy");
}

void controls() {
    Parametric eq;
    check(!eq.configure(0, 12) && !eq.configure(rate, 13) && eq.configure(rate, 12), "layout");
    check(!eq.setBand(12, 0, 100, 1, 0) && !eq.setBand(0, 31, 100, 1, 0) &&
          !eq.setBand(0, 0, NAN, 1, 0) && !eq.setBand(0, 0, 24000, 1, 0) &&
          !eq.setBand(0, 0, 100, 0, 0) && !eq.setBand(0, 0, 100, 1, INFINITY) &&
          !eq.setBand(0, 0, 1000, 20, -15, 1) && !eq.setBand(0, 0, 1000, .708, 15, 2) &&
          !eq.setBand(0, 0, 100, 1, 1, 3) && !eq.setLevel(0, 1, false), "bad parameters");
    std::vector<float> pcm(rate * channels);
    check(eq.setBand(0, 0, 432, 1, 6) && eq.setBand(1, 0, 432, 10, 6) &&
          eq.setBand(2, 0, 1000, std::sqrt(0.5), 6, 1) &&
          eq.setBand(3, 0, 1000, std::sqrt(0.5), 6, 2), "shapes");
    impulse(eq, pcm);
    check(std::abs(response(pcm, 0, 432) - 6) < 0.001 &&
          std::abs(response(pcm, 1, 432) - 6) < 0.001 &&
          response(pcm, 0, 500) - response(pcm, 1, 500) > 4, "adjustable Q");
    check(response(pcm, 2, 50) > 5.99 && std::abs(response(pcm, 2, 10000)) < 0.01 &&
          response(pcm, 3, 10000) > 5.99 && std::abs(response(pcm, 3, 50)) < 0.01, "shelves");
    for (int c = 0; c < channels; ++c) {
        impulse(eq, pcm, c);
        for (size_t i = 0; i < pcm.size(); ++i)
            if (int(i % channels) != c) check(pcm[i] == 0, "crosstalk");
    }

    check(eq.configure(rate, channels), "flat");
    std::vector<float> input(480 * channels, 0.125f);
    for (int c = 0; c < channels; ++c) {
        eq.process(input.data(), pcm.data(), 480);
        check(eq.setLevel(c, -6, true), "mute");
        eq.process(input.data(), pcm.data(), 480);
        for (size_t i = 0; i < input.size(); ++i)
            check(pcm[i] == (int(i % channels) == c ? 0 : 0.125f), "instant mute");
        check(eq.setLevel(c, -6, false), "unmute");
        eq.process(input.data(), pcm.data(), 480);
        for (int i = 1; i < 480; ++i)
            check(pcm[i * channels + c] > pcm[(i - 1) * channels + c], "ramp");
        check(std::abs(pcm[479 * channels + c] - 0.125 * std::pow(10.0, -0.3)) < 1e-7, "trim");
        check(eq.setLevel(c, 0, false), "restore");
    }
    for (int i = 0; i < 100; ++i) {
        check(eq.setBand(0, 0, i % 2 ? 100 : 5000, 1, i % 2 ? 6 : -6), "retune");
        eq.process(input.data(), pcm.data(), 97);
        for (int f = 0; f < 97; ++f)
            check(std::abs(pcm[f * channels] - 0.125) < 0.09, "transition bound");
    }
    check(eq.setBand(0, 0, 1000, 1, 0), "disable");
    eq.process(input.data(), pcm.data(), 480);
    eq.process(input.data(), pcm.data(), 480);
    check(pcm[479 * channels] == 0.125, "retune settles");
    std::puts("PASS peak Q shelves isolation mute trim retune validation");
}

void profiles() {
    Parametric eq;
    check(eq.configure(rate, channels), "profiles");
    int32_t command[13]{0,4,36,4,0,5,0,0,0,0,3000,0,0};
    check(atmos::setControl(eq, command, sizeof(command)), "atomic command");
    check(!atmos::setControl(eq, command, sizeof(command)-1) &&
          !atmos::setControl(eq, command, sizeof(command)-4), "truncated command");
    command[5] = 31;
    check(!atmos::setControl(eq, command, sizeof(command)), "count mismatch");
    int32_t levels[bands]{};
    levels[2] = 1501;
    check(!eq.setProfile(0, 31, 0, 0, levels) && !eq.setProfile(0, 5, 1, 0, levels) &&
          !eq.setProfile(0, 5, 0, 2, levels) && !eq.setProfile(0, 6, 0, 0, levels) &&
          !eq.setProfile(12, 5, 0, 0, levels) && !eq.setLevel(0, 0, false) &&
          !eq.setBand(0, 1, 310, 1, -1), "profile guards");
    std::vector<float> pcm(rate*channels);
    impulse(eq, pcm);
    check(std::abs(response(pcm, 0, 910)+1) < .001 &&
          std::abs(response(pcm, 1, 910)) < .001, "30 dB boost headroom");
    for (int n : {5,10,31}) {
        const int limit = n == 31 ? 1500 : 3000;
        std::fill_n(levels, n, limit);
        check(eq.setProfile(0,n,0,0,levels), "stacked boosts");
        impulse(eq,pcm);
        double maxDb = -1000;
        for (double f = 10; f < 24000; f *= 1.015)
            maxDb = std::max(maxDb, response(pcm,0,f));
        check(maxDb <= -.99 && maxDb > -8, "stacked response");
        std::printf("PASS bands=%d all +%d dB max_db=%.4f\n", n, limit/100, maxDb);
    }
    std::vector<float> source(97*channels);
    double peak = 0;
    for (int i = 0; i < 300; ++i) {
        int n = i % 3 == 0 ? 5 : i % 3 == 1 ? 10 : 31;
        for (int j = 0; j < n; ++j) levels[j] = (n == 31 ? 1500 : 3000) * ((i+j)%4 ? 1 : -1);
        bool mute = i%13 == 0;
        check(eq.setProfile(0,n,0,mute,levels), "rapid profile");
        for (int j = 0; j < 97; ++j)
            std::fill_n(source.data()+j*channels,channels,.25f*std::sin((97*i+j)*.13));
        eq.process(source.data(),pcm.data(),97);
        for (int j = 0; j < 97; ++j) {
            const float y = pcm[j*channels];
            check(std::isfinite(y) && (!mute || y == 0), "silence during fade");
            check(pcm[j*channels+1] == source[j*channels+1], "profile isolation");
            peak = std::max(peak, std::abs(double(y)));
        }
    }
    check(peak < .30, "transition peak");
    std::printf("PASS profile guards, mute, rapid mode changes peak=%.5f\n",peak);
}

void dense() {
    Parametric eq;
    check(eq.configure(rate, channels), "dense");
    for (int c = 0; c < channels; ++c)
        for (int b = 0; b < bands; ++b)
            check(eq.setBand(c, b, hz[b], q, (b + c) % 2 ? -3 : 3), "dense band");
    std::vector<float> pcm(rate * channels);
    impulse(eq, pcm);
    for (int c = 0; c < channels; ++c)
        for (int b = 0; b < bands; ++b) {
            const double gain = response(pcm, c, hz[b]);
            check(((b + c) % 2 ? -gain : gain) > 1, "all 372 active");
        }

    using Clock = std::chrono::steady_clock;
    std::vector<float> input(480 * channels);
    for (size_t i = 0; i < input.size(); ++i) input[i] = float(0.125 * std::sin(0.71 * i));
    double worst = 0, total = 0;
    for (int block = 0; block < 200; ++block) {
        const auto start = Clock::now();
        eq.process(input.data(), pcm.data(), 480);
        const double ms = std::chrono::duration<double, std::milli>(Clock::now() - start).count();
        worst = std::max(worst, ms);
        total += ms;
        for (size_t i = 0; i < input.size(); ++i)
            check(std::abs(pcm[i]) < 1, "dense finite without clipping");
    }
    std::printf("PASS dense=372 480_frames_mean_ms=%.4f max_ms=%.4f budget_ms=10\n", total / 200, worst);
}
} // namespace

int main() {
    profiles();
    matrix();
    controls();
    dense();
}
