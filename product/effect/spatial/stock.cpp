// Isolated stock spatializer timing probe. No audio endpoint or system factory.
#include <aidl/android/hardware/audio/effect/IEffect.h>
#include <algorithm>
#include <chrono>
#include <cmath>
#include <cstdio>
#include <cstring>
#include <dlfcn.h>
#include <linux/futex.h>
#include <sys/mman.h>
#include <sys/syscall.h>
#include <unistd.h>

using namespace aidl::android::hardware::audio::effect;
using namespace aidl::android::media::audio::common;
constexpr int frames = 480, samples = frames * 12;
#include "../offline_fmq.h"

#include "stimulus.h"
#include "stock_effect.h"

int main(int argc, char** argv) {
    if (argc > 2 || (argc == 2 && strcmp(argv[1], "--fixture"))) return 1;
    setbuf(stdout, nullptr);
    return withStock([&](Stream& stream) {
        bool passed = true;
        if (argc == 2) {
            FILE* file = fopen("stock.f32", "wb");
            if (!file) return 11;
            for (int t = 0; t < 144000 + stockDelay; t += frames) {
                float block[samples];
                for (int i = 0; i < samples; ++i) block[i] = syntheticSample(t+i/12, i%12);
                if (!stream.process(block, t/frames)) return 7;
                for (int i = 0; i < frames*2; ++i)
                    if (!std::isfinite(block[i]) || std::abs(block[i]) > .1f) return 8;
                if (fwrite(block, sizeof(float), frames*2, file) != frames*2) return 11;
            }
            if (fclose(file)) return 11;
        } else {
            int heard = 0;
            for (int c = 0; c < 12; ++c) {
                float peak = 0;
                int pos = -1;
                for (int n = 0; n < 50; ++n) {
                    float block[samples]{};
                    if (n == 10) block[c] = .01f;
                    if (!stream.process(block, c*50+n)) return 7;
                    for (int i = 0; i < frames*2; ++i) {
                        float v = std::abs(block[i]);
                        if (!std::isfinite(v) || v > 1.f) return 8;
                        if (n >= 10 && v > peak) {
                            peak = v;
                            pos = (n-10)*frames + i/2;
                        }
                    }
                }
                printf("channel=%d peak=%.8f peak_frame=%d\n", c, peak, pos);
                if (peak > .00001f && pos > 0) ++heard;
            }
            passed = heard == 12;
        }
        return passed ? 0 : 10;
    });
}
