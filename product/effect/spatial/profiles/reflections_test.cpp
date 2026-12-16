#include "reflections.h"
#include <cassert>
#include <chrono>
#include <cstdio>
#include <memory>
#include <random>
#include <vector>

int main() {
    constexpr int length = Reflections::length, hop = 480, frames = 19*hop;
    auto filter = std::make_unique<Reflections>();
    std::vector<float> left(length), right(length), signal(frames+length), out(2*hop);
    std::mt19937 rng(41);
    std::uniform_real_distribution<float> noise(-1, 1);
    for (float& v : left) v = noise(rng)*.01f;
    for (float& v : right) v = noise(rng)*.01f;
    for (int i = 0; i < frames; ++i) signal[i] = noise(rng);
    left[0] = right[length-1] = 1;
    filter->process(signal.data(), out.data());
    for (float v : out) assert(v == 0);

    // Cross the history wrap and compare the entire tail against a direct FIR.
    filter->prepare(left.data(), right.data());
    double error = 0;
    for (int block = 0; block < frames+length; block += hop) {
        filter->process(signal.data()+block, out.data());
        for (int i = 0; i < hop; ++i) {
            int n = block+i;
            double l = 0, r = 0;
            for (int k = std::max(0, n-frames+1); k < length && k <= n; ++k) {
                double v = signal[n-k];
                l += v*left[k];
                r += v*right[k];
            }
            assert(std::isfinite(out[2*i]) && std::isfinite(out[2*i+1]));
            error = std::max({error, std::abs(l-out[2*i]), std::abs(r-out[2*i+1])});
        }
    }
    assert(error < 5e-6);

    // Reset with a pending tail, swap ears and verify sample-zero alignment.
    filter->process(signal.data(), out.data());
    filter->prepare(right.data(), left.data());
    std::vector<float> impulse(hop);
    impulse[0] = 1;
    filter->process(impulse.data(), out.data());
    for (int i = 0; i < hop; ++i) {
        assert(std::abs(out[2*i]-right[i]) < 1e-6f);
        assert(std::abs(out[2*i+1]-left[i]) < 1e-6f);
    }

    constexpr int blocks = 4000;
    auto start = std::chrono::steady_clock::now();
    double checksum = 0;
    for (int i = 0; i < blocks; ++i) {
        filter->process(signal.data()+(i*hop)%frames, out.data());
        checksum += out[i%(2*hop)];
    }
    std::chrono::duration<double, std::micro> elapsed = std::chrono::steady_clock::now()-start;
    printf("peak error %.3g, %.2f us/block, %zu bytes, checksum %.3f\n",
           error, elapsed.count()/blocks, sizeof(Reflections), checksum);
}
