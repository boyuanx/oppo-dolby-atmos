#pragma once
#include <algorithm>
#include <cmath>

class Reflections {
    friend class Spectrum;
  public:
    static constexpr int length = 7680;

  private:
    static constexpr int hop = 480, size = 1024, parts = length / hop;
    static_assert(length % hop == 0 && size >= 2*hop-1);
    struct Bin {
        float re, im;
        Bin operator*(Bin b) const {
            return {re*b.re - im*b.im, re*b.im + im*b.re};
        }
    };
    Bin kernel[parts][size]{}, history[parts][size]{};
    Bin sum[size]{}, overlap[hop]{}, roots[size/2];
    int head = 0;

    // Iterative radix-2 transform. Normalize the kernels in prepare instead
    // of scaling the inverse transform on every audio block.
    void fft(Bin* x, bool inverse) const {
        for (int i = 1, j = 0; i < size; ++i) {
            int bit = size/2;
            while (j & bit) {
                j ^= bit;
                bit >>= 1;
            }
            j ^= bit;
            if (i < j) std::swap(x[i], x[j]);
        }
        for (int half = 1; half < size; half *= 2) {
            int stride = size/(2*half);
            for (int start = 0; start < size; start += 2*half) {
                for (int i = 0; i < half; ++i) {
                    Bin w = roots[i*stride];
                    if (inverse) w.im = -w.im;
                    Bin a = x[start+i], b = x[start+i+half]*w;
                    x[start+i] = {a.re+b.re, a.im+b.im};
                    x[start+i+half] = {a.re-b.re, a.im-b.im};
                }
            }
        }
    }

  public:
    Reflections() {
        for (int i = 0; i < size/2; ++i) {
            double angle = -6.283185307179586*i/size;
            roots[i] = {float(std::cos(angle)), float(std::sin(angle))};
        }
    }

    void prepare(const float* left, const float* right) {
        head = 0;
        std::fill_n(overlap, hop, Bin{});
        // Real mono input lets one complex convolution carry both ears.
        for (int p = 0; p < parts; ++p) {
            std::fill_n(history[p], size, Bin{});
            for (int i = 0; i < hop; ++i)
                kernel[p][i] = {left[p*hop+i]/size, right[p*hop+i]/size};
            std::fill_n(kernel[p]+hop, size-hop, Bin{});
            fft(kernel[p], false);
        }
    }

    void process(const float* mono, float* stereo) {
        Bin* current = history[head];
        for (int i = 0; i < hop; ++i) current[i] = {mono[i], 0};
        std::fill_n(current+hop, size-hop, Bin{});
        fft(current, false);
        std::fill_n(sum, size, Bin{});
        for (int p = 0; p < parts; ++p) {
            const Bin* x = history[(head+parts-p)%parts];
            for (int i = 0; i < size; ++i) {
                Bin v = x[i]*kernel[p][i];
                sum[i].re += v.re;
                sum[i].im += v.im;
            }
        }
        head = (head+1)%parts;
        fft(sum, true);
        // Each linear convolution spans at most 959 frames.
        for (int i = 0; i < hop; ++i) {
            stereo[2*i] = sum[i].re + overlap[i].re;
            stereo[2*i+1] = sum[i].im + overlap[i].im;
            overlap[i] = sum[i+hop];
        }
    }
};
