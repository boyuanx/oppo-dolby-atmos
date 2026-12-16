// Host checks without arguments. With nc and profile, filter whole PCM blocks on stdin.
#include <algorithm>
#include <cassert>
#include <cmath>
#include <cstdio>
#include <cstring>
#include <limits>
#include <memory>
#include <vector>
#include "model.h"

namespace {
constexpr int frames = 480;
constexpr int samples = frames * 2;

void check(int nc, int profile) {
    // Mirror each Android layout pair, keeping center and LFE on their own axes.
    constexpr int mirror[] = {1, 0, 2, 3, 5, 4, 7, 6, 9, 8, 11, 10};
    auto probe = [&](int channel) {
        auto renderer = std::make_unique<ProfileRenderer>();
        float input[frames * 12]{};
        std::vector<float> response(8 * samples, std::numeric_limits<float>::quiet_NaN());
        if (channel >= 0)
            input[channel] = .25f;
        for (int block = 0; block < 8; ++block) {
            if (channel == -3) {
                // Alternate fully shared and anti-phase stereo at a block boundary.
                for (int i = 0; i < frames; ++i) {
                    input[2 * i] = (i % 19 < 9 ? .9f : -.9f);
                    input[2 * i + 1] = block % 2 ? -input[2 * i] : input[2 * i];
                }
            }
            if (channel == -2) {
                for (int i = 0; i < frames * nc; ++i)
                    input[i] = ((i / nc + block) % 13 < 6) ? 8.f : -8.f;
            }
            renderer->render(input, response.data() + block * samples, nc, profile);
            if (channel >= 0)
                input[channel] = 0;
        }
        for (float v : response)
            assert(std::isfinite(v) && std::abs(v) <= .100001f);
        return response;
    };

    for (float v : probe(-1))
        assert(v == 0);
    probe(-2);
    if (nc == 2)
        probe(-3);
    for (int ch = 0; ch < nc; ++ch) {
        auto response = probe(ch);
        assert(std::any_of(response.begin(), response.end(), [](float v) { return v != 0; }));
        assert(response == probe(ch));
        auto reflected = probe(mirror[ch]);
        // Reflections differ between ears. Check the direction of the direct arrival.
        if (mirror[ch] == ch)
            continue;
        int ear = ch % 2;
        auto balance = [&](const auto& x) {
            double e = 0;
            for (int i = ProfileRenderer::delay - 90; i < ProfileRenderer::delay + 100; ++i)
                e += x[i * 2 + ear] * x[i * 2 + ear] - x[i * 2 + 1 - ear] * x[i * 2 + 1 - ear];
            return e;
        };
        assert(balance(response) > 0 && balance(reflected) < 0);
    }
}
} // namespace

int main(int argc, char** argv) {
    if (argc == 1) {
        for (int nc : {2, 12})
            for (int profile = 0; profile < 4; ++profile)
                check(nc, profile);
        return 0;
    }
    if (argc != 3 || (strcmp(argv[1], "2") && strcmp(argv[1], "12")) || strlen(argv[2]) != 1 ||
        argv[2][0] < '0' || argv[2][0] > '3') {
        fprintf(stderr, "usage: %s [2|12 0|1|2|3]\n", argv[0]);
        return 2;
    }
    const int nc = argv[1][0] == '2' ? 2 : 12;
    const int profile = argv[2][0] - '0';
    auto renderer = std::make_unique<ProfileRenderer>();
    float input[frames * 12], output[samples];
    const size_t bytes = frames * nc * sizeof(float);
    for (;;) {
        size_t n = fread(input, 1, bytes, stdin);
        if (!n && feof(stdin) && !ferror(stdin))
            return fflush(stdout) == 0 ? 0 : 1;
        if (n != bytes)
            return 1;
        renderer->render(input, output, nc, profile);
        if (fwrite(output, 1, sizeof(output), stdout) != sizeof(output))
            return 1;
    }
}
