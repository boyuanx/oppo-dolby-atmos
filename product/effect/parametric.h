#pragma once

#include <algorithm>
#include <cmath>
#include <cstddef>
#include <cstdint>

// One instance per session. Serialize controls and process() on the owning
// thread. No heap allocation, locks, or trigonometry in the audio path.
namespace atmos {
class Parametric {
    static constexpr int kChannels = 12, kBands = 31;
    struct Coeff {
        double b0 = 1, b1 = 0, b2 = 0, a1 = 0, a2 = 0;

        bool operator==(const Coeff& x) const {
            return b0 == x.b0 && b1 == x.b1 && b2 == x.b2 && a1 == x.a1 && a2 == x.a2;
        }
    };

    struct Section {
        Coeff c;
        double z1 = 0, z2 = 0;

        double tick(double x) {
            const double y = c.b0 * x + z1;
            z1 = c.b1 * x - c.a1 * y + z2;
            z2 = c.b2 * x - c.a2 * y;
            return y;
        }
    };

    struct Bank {
        Section filters[kBands];
        int active[kBands]{}, count = 0;

        double gain = 1;

        void load(const Coeff* target, double trim, const Bank* previous) {
            gain = trim;
            count = 0;
            for (int i = 0; i < kBands; ++i) {
                if (!(target[i] == Coeff{})) active[count++] = i;
                // Downstream histories also depend on all preceding coefficients.
                if (previous && !(previous->filters[i].c == target[i])) previous = nullptr;
                filters[i] = previous ? previous->filters[i] : Section{target[i]};
            }
        }

        double tick(double x) {
            for (int i = 0; i < count; ++i) x = filters[active[i]].tick(x);
            return x * gain;
        }
    };

    struct Channel {
        Bank bank[2];
        Coeff target[kBands];
        int current = 0, fade = 0;
        double goal = 1;
        bool dirty = false, started = false, profile = false;

        void reset() {
            bank[current].load(target, goal, nullptr);
            fade = 0;
            dirty = started = false;
        }

        double tick(double x, int length) {
            // Coalesce edits during a fade. Never interpolate recursive poles.
            if (dirty && !fade) {
                if (!started) reset();
                else {
                    bank[1 - current].load(target, goal, &bank[current]);
                    fade = length;
                    dirty = false;
                }
            }
            started = true;
            double y = bank[current].tick(x);
            if (fade) {
                const double next = bank[1 - current].tick(x);
                y = next + (y - next) * (--fade / double(length));
                if (!fade) current = 1 - current;
            }
            // Each bank has its own trim, including during the crossfade.
            return std::clamp(y, -1.0, 1.0);
        }
    };

    Channel channel[kChannels];
    int rate = 0, count = 0;
public:
    bool configure(int sampleRate, int channels) {
        if (sampleRate < 8000 || sampleRate > 192000 || channels < 1 || channels > kChannels)
            return false;
        rate = sampleRate;
        count = channels;
        for (auto& ch : channel) ch = Channel{};
        return true;
    }

private:
    bool coefficients(Coeff& c, double hz, double q, double db, int type) const {
        if (db != 0) {
            const double w = 6.283185307179586 * hz / rate;
            const double a = std::pow(10.0, db / 40);
            const double cosw = std::cos(w), alpha = std::sin(w) / (2 * q);
            if (type == 0) {
                const double d = 1 + alpha / a;
                c = {(1 + alpha * a) / d, -2 * cosw / d, (1 - alpha * a) / d,
                     -2 * cosw / d, (1 - alpha / a) / d};
            } else {
                const double sign = type == 1 ? 1 : -1;
                const double p = a + 1, m = a - 1, beta = 2 * std::sqrt(a) * alpha;
                const double num = p - sign * m * cosw, den = p + sign * m * cosw;
                const double d = den + beta;
                c = {a * (num + beta) / d, 2 * a * (sign * m - p * cosw) / d,
                     a * (num - beta) / d, -2 * (sign * m + p * cosw) / d,
                     (den - beta) / d};
            }
            if (!(std::abs(c.a2) < 1 && std::abs(c.a1) < 1 + c.a2)) return false;
        }
        return true;
    }

    // The RBJ peak response falls monotonically on each side of its center.
    // Bound every interval by summing each positive section at the endpoint
    // nearest its center. The first and last centers also bound the tails.
    static int headroom(const int* hz, const int32_t* mb, int bands, double q) {
        if (*std::max_element(mb, mb + bands) <= 0) return 0;
        constexpr double step = 6.283185307179586 / 48000;
        double peak = 0;
        for (int i = 1; i < bands; ++i) {
            const double width = (hz[i] - hz[i-1]) / 8.;
            for (int j = 0; j < 8; ++j) {
                double sum = 0;
                for (int k = 0; k < bands; ++k) {
                    if (mb[k] <= 0) continue;
                    const double w = step * (hz[i-1] + width * (k < i ? j : j+1));
                    const double w0 = step * hz[k];
                    const double x = std::cos(w) - std::cos(w0);
                    const double y = std::sin(w) * std::sin(w0) / (2*q);
                    const double a2 = std::pow(10., mb[k]/2000.);
                    sum += 1000 * std::log10((x*x + y*y*a2)/(x*x + y*y/a2));
                }
                peak = std::max(peak, sum);
            }
        }
        return int(std::ceil(peak - 1e-6)) + 100;
    }

    static void trim(Channel& state, double db, bool mute) {
        const double target = mute ? 0 : std::pow(10.0, db / 20);
        if (mute) state.bank[0].gain = state.bank[1].gain = 0;
        if (target != state.goal) {
            state.goal = target;
            state.dirty = true;
        }
    }

public:
    // Install one complete validated channel; never publish a partially updated
    // filter bank or let an individual control remove its required attenuation.
    bool setProfile(int ch, int bands, int trimMb, int mute, const int32_t* mb) {
        static constexpr int basic[] = {60,230,910,3600,14000};
        static constexpr int advanced[] = {31,63,125,250,500,1000,2000,4000,8000,16000};
        static constexpr int pro[] = {20,25,31,40,50,63,80,100,125,160,200,250,315,400,500,
            630,800,1000,1250,1600,2000,2500,3150,4000,5000,6300,8000,10000,12500,16000,20000};
        if (rate != 48000 || ch < 0 || ch >= count || !mb ||
            (bands != 5 && bands != 10 && bands != 31) || trimMb < -18000 || trimMb > 0 ||
            (mute != 0 && mute != 1)) return false;
        const int* hz = bands == 5 ? basic : bands == 10 ? advanced : pro;
        const double q = bands == 5 ? .8 : bands == 10 ? 1.414 : 4.318;
        const int limit = bands == 31 ? 1500 : 3000;
        Coeff next[kBands]{};
        for (int i = 0; i < bands; ++i) {
            if (mb[i] < -limit || mb[i] > limit ||
                !coefficients(next[i], hz[i], q, mb[i]/100., 0)) return false;
        }
        const int safe = std::min(trimMb, -headroom(hz, mb, bands, q));
        auto& state = channel[ch];
        state.profile = true;
        if (!std::equal(next, next+kBands, state.target)) {
            std::copy(next, next+kBands, state.target);
            state.dirty = true;
        }
        trim(state, safe/100., mute);
        return true;
    }

    // Legacy lab controls. Limit shelf Q to prevent a cut from producing a boost.
    bool setBand(int ch, int band, double hz, double q, double db, int type = 0) {
        Coeff c;
        if (ch < 0 || ch >= count || channel[ch].profile || band < 0 || band >= kBands ||
            type < 0 || type > 2 ||
            !(hz >= 10 && hz < rate * 0.5 && q >= 0.1 && q <= (type ? std::sqrt(0.5) : 20)
              && db >= -15 && db <= 15) || !coefficients(c, hz, q, db, type)) return false;
        auto& state = channel[ch];
        if (!(state.target[band] == c)) {
            state.target[band] = c;
            state.dirty = true;
        }
        return true;
    }

    bool setLevel(int ch, double db, bool mute) {
        if (ch < 0 || ch >= count || channel[ch].profile || !(db >= -60 && db <= 0)) return false;
        trim(channel[ch], db, mute);
        return true;
    }

    // Clear histories without losing EQ, trim, or mute.
    void reset() {
        for (int i = 0; i < count; ++i) channel[i].reset();
    }

    // Interleaved float PCM. Input and output may be identical.
    void process(const float* input, float* output, std::size_t frames) {
        for (std::size_t i = 0; i < frames; ++i) {
            for (int ch = 0; ch < count; ++ch) {
                const double x = *input++;
                *output++ = float(channel[ch].tick(std::isfinite(x) ? x : 0, rate / 100));
            }
        }
    }
};
} // namespace atmos
