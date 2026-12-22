// Build against the same widened TxDolby C object as the AIDL insert.
#include "tx_stereo.h"

#include <cstdio>
#include <cstdlib>
#include <limits>
#include <vector>

namespace {
using atmos::TxStereo;
using Pcm = std::vector<float>;

void check(bool ok, const char* reason) {
    if (!ok) {
        std::fprintf(stderr, "FAIL %s\n", reason);
        std::exit(1);
    }
}

void render(TxStereo& tx, Pcm& pcm, size_t chunk) {
    for (size_t i = 0; i < pcm.size()/2; i += chunk)
        tx.process(pcm.data() + i*2, std::min(chunk, pcm.size()/2-i));
}

double rms(const Pcm& pcm, int lane) {
    double power = 0;
    for (size_t i = pcm.size()/2+lane; i < pcm.size(); i += 2)
        power += pcm[i]*pcm[i];
    return std::sqrt(power * 4 / pcm.size());
}

// Project the final second onto both phases to ignore processing delay.
double amplitude(const Pcm& pcm, int hz) {
    double x = 0, y = 0;
    for (int i = 0; i < 48000; ++i) {
        double phase = i * 6.283185307179586 * hz / 48000;
        float s = pcm[pcm.size() - 96000 + 2*i];
        x += s * std::cos(phase);
        y += s * std::sin(phase);
    }
    return std::hypot(x, y) / 24000;
}

Pcm tone(int frames, float level, double hz) {
    Pcm pcm(frames*2);
    for (int i = 0; i < frames; ++i)
        pcm[2*i] = level * std::sin(i*6.283185307179586*hz/48000);
    return pcm;
}

void bounds(const Pcm& pcm, float max) {
    for (float s : pcm)
        check(std::isfinite(s) && std::abs(s) <= max, "sample out of range");
}
}

int main() {
    auto source = tone(96000, .05f, 997);
    for (size_t n = 1; n < source.size(); n += 2)
        source[n] = .03f * std::sin(n*3.141592653589793*80/48000);
    Pcm tails[16];
    TxStereo a, b;
    auto dry = source;
    check(!a.adjust(-1, 0) && !a.adjust(4, 0) && !a.adjust(0, -1) && !a.adjust(0, 4),
          "invalid controls");
    render(a, dry, 127);
    check(source == dry, "bypass");

    // A midrange tone alone misses bass-driven gain reduction.
    for (float level : {.04f, .32f, .8f}) {
        auto mix = tone(96000, .6f * level, 70);
        auto mid = tone(96000, .4f * level, 997);
        for (size_t i = 0; i < mix.size(); i += 2) {
            mix[i] += mid[i];
            mix[i+1] = mix[i];
        }
        double previous = 0;
        for (int bass = 1; bass <= 3; ++bass) {
            TxStereo tx;
            check(tx.adjust(0, bass), "bass only");
            auto wet = mix;
            render(tx, wet, 127);
            bounds(wet, 1.f);
            double lowDb = 20 * std::log10(amplitude(wet, 70) / (.6 * level));
            double midDb = 20 * std::log10(amplitude(wet, 997) / (.4 * level));
            std::printf("Bass %d level %.2f low %+.2f mid %+.2f dB\n", bass, level, lowDb, midDb);
            check(lowDb > previous, "progressive bass boost");
            if (level == .32f) {
                constexpr double expected[] = {0, 4.78, 6.58, 8.15};
                check(std::abs(lowDb - expected[bass]) < .1, "native bass gain");
            }
            check(std::abs(midDb) < (level > .5f ? 1.5 : .1), "bass ducks midrange");
            previous = lowDb;
        }
    }

    // Measure both channels together so surround can redistribute energy.
    Pcm mix(96000 * 2);
    for (int k = 0; k < 24; ++k) {
        const double step = 6.283185307179586 * 50 * std::pow(1.26, k) / 48000;
        for (int i = 0; i < 96000; ++i)
            for (int c = 0; c < 2; ++c)
                mix[2*i+c] += .036 * std::sin(i * step + k*k*1.1 + c*k*.41);
    }
    auto level = [](const Pcm& pcm) { return std::hypot(rms(pcm, 0), rms(pcm, 1)); };
    for (int room = 1; room <= 3; ++room) {
        TxStereo tx;
        check(tx.adjust(room, 0), "surround only");
        auto wet = mix;
        render(tx, wet, 127);
        double db = 20 * std::log10(level(wet) / level(mix));
        std::printf("Surround %d stereo mix vs bypass: %.2f dB\n", room, db);
        check(std::abs(db) < 1., "surround stereo mix level");
    }

    for (int p = 0; p < 16; ++p) {
        const int room = p / 4, intensity = p % 4;
        check(a.adjust(room, intensity) && b.adjust(room, intensity), "room and bass");
        check(!b.adjust(-1, 0), "invalid settings rejected");
        a.reset();
        b.reset();
        auto reference = source, chunked = source;
        render(a, reference, source.size()/2);
        render(b, chunked, 127);
        check(chunked == reference, "chunk boundaries");
        bounds(reference, intensity ? .4005f : .05f + 1.f/16384); // One attenuated PCM quantization step.
        if (!p) check(reference == source, "both zero is exact dry");
        // Regression for overwritten state near frame 2,600. Inspect the
        // final half-second only, after many complete delay-ring cycles.
        tails[p].assign(reference.end()-48000, reference.end());
        check(rms(tails[p], 0) > .001, "sustained signal");
        for (int j = 0; j < p; ++j)
            check(tails[j] != tails[p], "indistinguishable room/bass settings");
        auto bass = tone(48000, .01f, 60);
        a.reset();
        render(a, bass, 31);
        bounds(bass, intensity ? .0805f : .01004f);
        auto loud = tone(48000, .90f, 997);
        render(a, loud, 481);
        bounds(loud, intensity ? 1.f : .90004f);
        if (!room) check(std::abs(rms(loud, 0) - .90 / std::sqrt(2.)) < .01,
                         "bass only preserves midrange level");
        check(rms(loud, 0) > .03, "limiter release");

        // Recover after loud material without retaining its peak as the
        // ceiling for a sustained quiet bass passage.
        auto quiet = tone(96000, .01f, 60);
        render(a, quiet, 481);
        bounds(quiet, intensity ? 1.f : .90004f);
        for (int ms : {100, 300, 1000}) {
            Pcm window(quiet.begin()+96*ms, quiet.begin()+96*(ms+100));
            bounds(window, intensity ? .0805f : .0101f);
        }
        Pcm silence(7778);
        a.reset();
        render(a, silence, 1);
        bounds(silence, .0001f);
        std::printf("PASS TxDolby room=%d bass=%d sustained=%.6f recovered=%.6f\n",
                    room, intensity, rms(tails[p], 0), rms(loud, 0));
    }
    Pcm malformed{NAN, INFINITY, -INFINITY, std::numeric_limits<float>::max()};
    render(a, malformed, 1);
    bounds(malformed, 1);
    auto edits = source;
    for (int j = 0; j < 500; ++j) {
        check(a.adjust(j%4, j/4%4), "rapid edit");
        a.process(edits.data()+j*194, 97);
    }
    bounds(edits, 1);
    check(a.adjust(0, 0), "disable");
    render(a, edits, 64);
    dry = source;
    render(a, dry, 1);
    check(dry == source, "bypass after edits");
    std::puts("PASS TxDolby bypass, reset, 16 room/bass pairs, chunking, peak bounds, rapid edits");
}
