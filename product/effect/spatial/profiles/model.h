#pragma once
#include "fitted.h"
#include "spectrum.h"

// One fixed layout and profile per stream. Construct off the audio thread.
class ProfileRenderer {
    static constexpr int frames = 480;
    static_assert(sizeof(fitted::kernel2[0]) == (2 * 481 * 2 + 2) * sizeof(float));
    static_assert(sizeof(fitted::kernel12[0]) == (241 * 12 + 12) * sizeof(float));
    Reflections reflections;
    Spectrum spectrum;
    float history[2][2 * 240 * 12]{}, low[12]{}, last[12]{}, coherent[962]{};
    int pos = 0;
    float previous[960]{}, room[960]{}, mono[480]{}, mixed[960]{};
    float coherence = 0;

    // Block statistics in the order used by fit.py.
    struct Stats {
        float level, tilt, center, bass;
    } prior{};
    float stats[6]{}, slow = 0, longTerm = 0, loud = 0, hold = -10;
    float priorFeatures[44]{}, previousGain = 0, gain = 0;
    float pending[960]{}, peaks[32]{};
    bool primed = false;

    float levelControl(Stats in, const float* matrix, float* features, const float* weights) {
        float power = 0, peak = 0;
        for (int i = 0; i < 960; ++i) {
            power += matrix[i] * matrix[i];
            peak = std::max(peak, std::abs(matrix[i]));
        }
        float db = 10 * std::log10(std::max(power / 960, 1e-12f));
        float shape = std::clamp(db - (20 * in.level - 35), -8.f, 8.f) / 5;
        float crest = std::clamp(20 * std::log10(std::max(peak, 1e-7f)) - db - 10, -6.f, 6.f) / 5;
        float raw[] = {in.level, in.tilt, in.center, in.bass, shape, crest};
        for (int i = 0; i < 6; ++i)
            stats[i] += .13f * (raw[i] - stats[i]);
        auto [l, t, c, b, d, q] = stats;
        slow += .012f * (l - slow);
        longTerm += .004f * (l - longTerm);
        float delta = slow - l, ad = std::abs(delta);
        float past = std::max(0.f, longTerm - l);
        float u = l + .25f * d;
        loud += .008f * (std::pow(10.f, 2 * u) - loud);
        hold = std::max(hold - .0025f, u);
        float h = hold - u, r = .5f * std::log10(std::max(loud, 1e-4f)) - u;
        const float terms[] = {h,
                               h * l,
                               h * t,
                               h * c,
                               r,
                               r * t,
                               r * l,
                               r * c,
                               r * d,
                               1,
                               l,
                               t,
                               c,
                               l * l,
                               l * t,
                               l * c,
                               t * c,
                               t * t,
                               c * c,
                               delta,
                               ad,
                               b,
                               d,
                               q,
                               l * d,
                               t * d,
                               b * l,
                               c * d,
                               l * delta,
                               std::max(0.f, l - .5f),
                               std::max(0.f, l),
                               std::max(0.f, l + .5f),
                               past,
                               past * t,
                               past * c,
                               past * d,
                               b * c,
                               b * t,
                               delta * t,
                               ad * t,
                               delta * c,
                               ad * c,
                               delta * d,
                               ad * d};
        static_assert(sizeof(terms) == sizeof(priorFeatures));
        float prediction = 0;
        for (int i = 0; i < 44; ++i) {
            features[i] = terms[i];
            prediction += weights[i] * terms[i];
        }
        return std::pow(10.f, std::clamp(prediction, -3.f, 22.f) / 20);
    }

    // Ten 1 ms peak measurements per block. Both ears use the same reduction.
    void limit(float* block, float* out, float next) {
        for (int i = 0; i < 22; ++i)
            peaks[i] = peaks[i + 10];
        std::fill_n(peaks + 22, 10, 0.f);
        for (int i = 0; i < 480; ++i) {
            float scale = i < 240 ? previousGain + (gain - previousGain) * ((i + 240) / 480.f)
                                  : gain + (next - gain) * ((i - 240) / 480.f);
            for (int ear = 0; ear < 2; ++ear) {
                float v = block[2 * i + ear] *= scale;
                float& p = peaks[22 + i / 48];
                p = std::max(p, std::abs(v));
            }
        }
        for (int m = 0; m < 10; ++m) {
            float reduction = 0;
            for (int j = m + 1; j <= m + 6; ++j) {
                float p = *std::max_element(peaks + j, peaks + j + 15);
                reduction += std::pow(.98f / std::max(.98f, p), .75f);
            }
            for (int i = m * 96; i < (m + 1) * 96; ++i)
                out[i] = trim * std::clamp(pending[i] * (reduction / 6), -1.f, 1.f);
        }
        std::copy_n(block, 960, pending);
        previousGain = gain;
        gain = next;
    }

  public:
    static constexpr float trim = .1f;
    static constexpr int delay = 3 * frames;

    ProfileRenderer() { reflections.prepare(fitted::reflection[0], fitted::reflection[1]); }

    void render(const float* in, float* out, int nc, int profile) {
        constexpr int mirror[] = {1, 0, 2, 3, 5, 4, 7, 6, 9, 8, 11, 10};
        const int idx = std::max(0, profile - 1);
        const int taps = nc == 2 ? 480 : 240;
        const int pre = taps / 2;
        const float* h = nc == 2 ? fitted::kernel2[idx] : fitted::kernel12[idx];
        // Each FIR ends with a low-pass coefficient per input. Stereo also
        // has a second set for shared content. Room sends follow both sets.
        const float* send = h + (taps + 1) * nc * (nc == 2 ? 2 : 1);
        if (nc == 2) {
            float cross = 0, total = 0;
            for (int i = 0; i < 960; i += 2) {
                float l = std::clamp(in[i], -1.f, 1.f), r = std::clamp(in[i + 1], -1.f, 1.f);
                cross += 2 * l * r;
                total += l * l + r * r;
            }
            coherence += .12f * (cross / std::max(total, 1e-18f) - coherence);
            for (int k = 0; k < 962; ++k)
                coherent[k] = h[k] + std::max(0.f, coherence) * h[k + 962];
            h = coherent;
        }
        float energy = 0, diff = 0, focus = 0, bass = 0;
        // Complete the preceding hop with the current FIR lookahead.
        std::copy_n(previous, 2 * (frames - pre), mixed);
        for (int i = 0; i < frames; ++i, in += nc) {
            pos = pos ? pos - 1 : taps - 1;
            mono[i] = 0;
            for (int c = 0; c < nc; ++c) {
                float v = std::clamp(in[c], -1.f, 1.f);
                energy += v * v;
                if (i)
                    diff += (v - last[c]) * (v - last[c]);
                last[c] = v;
                mono[i] += v * send[c];
                low[c] += .022f * (v - low[c]);
                bass += low[c] * low[c];
                for (int ear = 0; ear < 2; ++ear) {
                    float* p = history[ear] + pos * nc + (ear ? mirror[c] : c);
                    p[0] = p[taps * nc] = v;
                }
            }
            focus += nc == 2 ? 2 * last[0] * last[1] : last[2] * last[2];
            float* dest = i < pre ? mixed + 2 * (frames - pre + i) : previous + 2 * (i - pre);
            for (int ear = 0; ear < 2; ++ear) {
                auto* x = history[ear] + pos * nc;
                float a = 0, b = 0, d = 0, e = 0;
                for (int k = 0; k < taps * nc; k += 4) {
                    a += x[k] * h[k];
                    b += x[k + 1] * h[k + 1];
                    d += x[k + 2] * h[k + 2];
                    e += x[k + 3] * h[k + 3];
                }
                dest[ear] = (a + b) + (d + e);
                for (int c = 0; c < nc; ++c)
                    previousLP[2 * i + ear] += low[ear ? mirror[c] : c] * h[taps * nc + c];
            }
        }
        for (int i = 0; i < 960; ++i) {
            mixed[i] += room[i];
            room[i] = previousLP[i];
        }
        reflections.process(mono, previousLP);
        for (int i = 0; i < 960; ++i) {
            room[i] += previousLP[i];
            previousLP[i] = 0;
        }
        energy = std::max(energy, 480 * nc * 1e-15f);
        Stats current{std::clamp(.5f * std::log10(energy / (480 * nc)) + 1.75f, -1.1f, 1.1f),
                      1 - .5f * diff / energy * 480 / 479, focus / energy, std::min(1.f, bass / energy)};
        if (!primed) {
            primed = true;
            std::fill_n(out, 960, 0.f);
        } else {
            float features[44];
            float next =
                levelControl(prior, mixed, features, nc == 2 ? fitted::gain2[idx] : fitted::gain12[idx]);
            if (!gain)
                gain = next;
            spectrum.process(mixed, mixed, priorFeatures,
                             nc == 2 ? fitted::correction2[idx] : fitted::correction12[idx],
                             reflections);
            std::copy_n(features, 44, priorFeatures);
            limit(mixed, out, next);
        }
        prior = current;
    }

  private:
    float previousLP[960]{};
};
