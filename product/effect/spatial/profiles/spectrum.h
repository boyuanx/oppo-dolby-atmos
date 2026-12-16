#pragma once
#include "reflections.h"

// One hop of lookahead. The caller supplies the previous block's features.
class Spectrum {
    using Bin = Reflections::Bin;
    static constexpr int edges[] = {0,2,4,7,12,19,32,54,91,154,260,385,513};
    static constexpr int bands = 12, hop = 480, size = 1024;
    float previous[2*hop]{}, tail[2*hop]{}, window[2*hop];
    Bin bins[2][size];
    double tilt[2*bands]{};


    static constexpr float center(int k) {
        return .5f*(edges[k]+edges[k+1]-1);
    }
    static double power(Bin x) {
        return double(x.re)*x.re + double(x.im)*x.im;
    }

  public:
    Spectrum() {
        // Fold the orthonormal mid/side factor into both windows.
        for (int i = 0; i < 2*hop; ++i)
            window[i] = float(std::sin(3.141592653589793*(i+.5)/(2*hop))/std::sqrt(2.));
    }

    void process(const float* input, float* output, const float* features,
                 const float* coef, Reflections& fft) {
        for (int i = 0; i < 2*hop; ++i) {
            const float* x = i < hop ? previous+2*i : input+2*(i-hop);
            bins[0][i] = {(x[0]+x[1])*window[i], 0};
            bins[1][i] = {(x[0]-x[1])*window[i], 0};
        }
        std::copy_n(input, 2*hop, previous);
        double energy[2*bands]{}, total = 0;
        for (int c = 0; c < 2; ++c) {
            std::fill_n(bins[c]+2*hop, size-2*hop, Bin{});
            fft.fft(bins[c], false);
            for (int k = 0; k < bands; ++k) {
                double& e = energy[c*bands+k];
                for (int i = edges[k]; i < edges[k+1]; ++i) e += power(bins[c][i]);
                total += e;
            }
        }
        for (int i = 0; i < 2*bands; ++i) {
            double fraction = energy[i]/std::max(total, 1e-15);
            tilt[i] = .9*tilt[i] + .1*std::log10(std::max(fraction, 1e-6));
        }

        // Coefficients are [44 features + 24 tilt values][mid/side][band][real/imag].
        double prediction[2*bands][2]{};
        for (int j = 0; j < 44+2*bands; ++j) {
            double feature = j < 44 ? features[j] : tilt[j-44];
            for (auto& p : prediction) {
                p[0] += feature * *coef++;
                p[1] += feature * *coef++;
            }
        }
        double corrected = 0;
        for (int c = 0; c < 2; ++c) {
            int k = 0;
            for (int i = 0; i <= size/2; ++i) {
                while (k < bands-2 && i > center(k+1)) ++k;
                double t = std::clamp((i-center(k))/double(center(k+1)-center(k)), 0., 1.);
                auto p = prediction+c*bands+k;
                double re = (1-t)*p[0][0] + t*p[1][0];
                double im = (1-t)*p[0][1] + t*p[1][1];
                Bin gain{float(1+.65*std::clamp(re, -.4, .4)), float(.65*std::clamp(im, -.25, .25))};
                Bin& v = bins[c][i];
                v = v*gain;
                corrected += power(v);
                // irfft discards the imaginary DC and Nyquist parts after normalization.
                if (i && i < size/2) bins[c][size-i] = {v.re, -v.im};
                else v.im = 0;
            }
            fft.fft(bins[c], true);
        }

        float scale = corrected > 0 ? float(std::sqrt(total/corrected)/size) : 0;
        for (int i = 0; i < 2*hop; ++i) {
            float mid = bins[0][i].re, side = bins[1][i].re;
            float w = window[i]*scale;
            if (i < hop) {
                output[2*i] = tail[2*i] + (mid+side)*w;
                output[2*i+1] = tail[2*i+1] + (mid-side)*w;
            } else {
                tail[2*(i-hop)] = (mid+side)*w;
                tail[2*(i-hop)+1] = (mid-side)*w;
            }
        }
    }
};
