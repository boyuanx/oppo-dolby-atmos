#pragma once
#include "speaker_lfe.h"
#include <algorithm>
#include <chrono>
#include <cmath>

namespace studio {
class BluetoothRoute {
    using Clock = std::chrono::steady_clock;
    static constexpr int kDrainFrames = 4800; // 100 ms at 48 kHz
    static constexpr int kResponseFrames = 1216; // Dominant renderer impulse
    Clock::time_point hintExpires{}, stereoGraceUntil{};
    int hint = 0;
    int drainFrames = 0;
    int responseFrames = 0;
    bool feedingDolby = false;
    bool dolbyLatched = false;
    bool stereoEnteredDirect = false;
    float directWeight = 1.f;

    static float step(float weight, bool up) {
        return std::clamp(weight + (up ? 1.f : -1.f) / 512.f, 0.f, 1.f);
    }

    static float safe(float x) {
        return std::isfinite(x) ? std::clamp(x, -1.f, 1.f) : 0.f;
    }

    static bool hasNonFront(const float* src, int frames) {
        for (int i = 0; i < frames; ++i, src += 12) {
            for (int ch = 2; ch < 12; ++ch) {
                if (src[ch] != 0.f) return true;
            }
        }
        return false;
    }

public:
    enum class Path { Direct, FadeToDirect, Dolby, BlendToDolby, StereoEffect };

private:
    // The renderer returns silence until its response catches up with the input.
    Path feedDolby() {
        if (!feedingDolby) responseFrames = kResponseFrames;
        feedingDolby = true;
        drainFrames = kDrainFrames;
        ++dolbyBlocks;
        return responseFrames || directWeight > 0.f ? Path::BlendToDolby : Path::Dolby;
    }

public:
    unsigned directBlocks = 0, dolbyBlocks = 0, upmixBlocks = 0, mobileIeqBlocks = 0;

    // Only the control thread changes the lease deadline.
    bool fresh(Clock::time_point now = Clock::now()) const { return now < hintExpires; }
    // False once the PCM has contradicted the current hint. Audio thread only.
    bool hinted() const { return hint != 0; }

    void renew(int channels, Clock::time_point now = Clock::now()) {
        if (!channels) {
            hint = 0;
            hintExpires = {};
            return;
        }
        if (channels == 12) {
            hint = 12;
            hintExpires = now + std::chrono::seconds(8);
            dolbyLatched = true;
            stereoEnteredDirect = false;
            return;
        }
        if (channels == 2 || SpeakerMix::stereoEffect(channels)) {
            bool wasDolby = dolbyLatched;
            hint = channels;
            hintExpires = now + std::chrono::seconds(8);
            if (wasDolby) {
                stereoGraceUntil = now + std::chrono::milliseconds(200);
                stereoEnteredDirect = false;
            } else {
                stereoEnteredDirect = true;
            }
        }
    }

    Path prepare(const float* src, int frames, Clock::time_point now = Clock::now()) {
        if (hint != 0 && !fresh(now)) hint = 0;
        const bool stereoEffect = SpeakerMix::stereoEffect(hint);
        if (hint == 12 || hasNonFront(src, frames)) {
            dolbyLatched = true;
            if ((hint == 2 || stereoEffect) && (stereoEnteredDirect || now >= stereoGraceUntil)) hint = 0;
            return feedDolby();
        }
        if (hint == 2 || stereoEffect) {
            dolbyLatched = feedingDolby = false;
            stereoEnteredDirect = true;
            // Complete the 7.1.4 zero drain before the stereo queues see any PCM.
            if (stereoEffect && directWeight == 1.f && !drainFrames) return Path::StereoEffect;
        }
        if (dolbyLatched) return feedDolby();
        feedingDolby = false;
        ++directBlocks;
        return (directWeight < 1.f || drainFrames > 0) ? Path::FadeToDirect : Path::Direct;
    }

    void finish(Path path, const float* src, float* dst, int frames) {
        if (path == Path::Direct) {
            for (int i = 0; i < frames; ++i) {
                dst[2 * i] = safe(src[12 * i]);
                dst[2 * i + 1] = safe(src[12 * i + 1]);
            }
            return;
        }
        if (path == Path::Dolby || path == Path::StereoEffect) return;
        if (path == Path::BlendToDolby) {
            for (int i = 0; i < frames; ++i) {
                // Hold the direct path until the response arrives. After an
                // interrupted fade, bring it back up in the meantime.
                directWeight = step(directWeight, responseFrames > 0);
                if (responseFrames > 0) --responseFrames;
                if (directWeight == 0.f) break;
                for (int ear = 0; ear < 2; ++ear) {
                    int j = 2 * i + ear;
                    dst[j] = directWeight * safe(src[12 * i + ear]) + (1.f - directWeight) * safe(dst[j]);
                }
            }
            return;
        }
        for (int i = 0; i < frames; ++i) {
            directWeight = step(directWeight, true);
            for (int ear = 0; ear < 2; ++ear) {
                int j = 2 * i + ear;
                float dry = safe(src[12 * i + ear]);
                dst[j] = directWeight == 1.f ? dry : directWeight * dry + (1.f - directWeight) * safe(dst[j]);
            }
        }
        if (drainFrames > 0) drainFrames = std::max(0, drainFrames - frames);
    }
};
}
