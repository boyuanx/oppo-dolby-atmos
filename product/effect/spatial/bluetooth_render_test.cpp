#include "bluetooth_render.h"
#include <cassert>
#include <limits>

int main() {
    constexpr int n = 96;
    studio::BluetoothRender render;
    float src[n*12]{}, out[12][n*2]{};
    for (int ch = 0; ch < 12; ++ch) {
        render.reset();
        src[ch] = 1;
        render.process(src, out[ch], n, false);
        src[ch] = 0;
        auto* y = out[ch];
        if (ch == 2 || ch == 3) {
            assert(y[0] > 0 && y[0] == y[1]);
        } else {
            const int near = ch & 1, far = 1-near;
            assert(y[near] > 0 && y[far] == 0);
            float nearPower = 0, farPower = 0;
            for (int i = 0; i < n; ++i) {
                nearPower += y[2*i+near] * y[2*i+near];
                farPower += y[2*i+far] * y[2*i+far];
                if (near) assert(y[2*i+1] == out[ch-1][2*i] && y[2*i] == out[ch-1][2*i+1]);
            }
            assert(nearPower > farPower && farPower > 0);
        }
        for (int i = 36*2; i < n*2; ++i) assert(y[i] == 0);
    }
    assert(out[0][2] == 0 && out[4][2] > 0);
    assert(out[0][6] == 0 && out[8][6] > 0);
    assert(out[10][2] > 0 && out[10][6] > 0);

    float split[2*n]{};
    src[6] = 1;
    render.process(src, split, 8, false);
    render.process(src+8*12, split+16, n-8, false);
    assert(std::equal(split, split+2*n, out[6]));

    render.process(src, split, 1, false);
    src[0] = .7f;
    src[1] = -.3f;
    render.process(src, split, 1, true);
    assert(split[0] == .7f && split[1] == -.3f);
    render.process(src+12, split, n-1, false);
    for (int i = 0; i < 2*(n-1); ++i) assert(split[i] == 0);

    std::fill_n(src, 12*n, std::numeric_limits<float>::max());
    src[0] = std::numeric_limits<float>::quiet_NaN();
    src[1] = -std::numeric_limits<float>::infinity();
    for (bool direct : {false, true}) {
        render.process(src, split, n, direct);
        for (float s : split) assert(std::isfinite(s) && std::abs(s) <= 1);
        if (direct) assert(split[0] == 0 && split[1] == 0);
    }
}
