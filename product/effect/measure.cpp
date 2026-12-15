// Offline V3 effect test. No mixer service, audio device, or playback stream.
#include <aidl/android/hardware/audio/effect/IEffect.h>
#include <aidl/android/hardware/audio/effect/Descriptor.h>
#include <aidl/android/hardware/audio/effect/DefaultExtension.h>
#include <algorithm>
#include <array>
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
using DP = DynamicsProcessing;
using Effect = std::shared_ptr<IEffect>;
constexpr int channels = 12, frames = 480, samples = frames * channels;
constexpr uint32_t dataReady = 1u << 11; // kEventFlagDataMqNotEmpty, V3
using Clock = std::chrono::steady_clock;

static bool ok(const ndk::ScopedAStatus& result, const char* step) {
    if (result.isOk()) return true;
    fprintf(stderr, "%s: %s\n", step, result.getDescription().c_str());
    return false;
}

// Synchronized FMQ grantors: read and write byte counters, ring, optional event word.
// Map each separately because different grantors may use different backing fds.
struct Mapping {
    void* base = MAP_FAILED;
    size_t length = 0;
    char* ptr = nullptr;
    ~Mapping() { if (base != MAP_FAILED) munmap(base, length); }

    bool map(const auto& desc, size_t index, size_t minimum) {
        if (index >= desc.grantors.size()) return false;
        const auto& g = desc.grantors[index];
        if (g.fdIndex < 0 || size_t(g.fdIndex) >= desc.handle.fds.size() ||
            g.offset < 0 || g.offset % 4 || g.extent < int64_t(minimum)) return false;
        const size_t offset = g.offset % getpagesize();
        length = offset + g.extent;
        base = mmap(nullptr, length, PROT_READ | PROT_WRITE, MAP_SHARED,
                    desc.handle.fds[g.fdIndex].get(), g.offset - offset);
        if (base == MAP_FAILED) return false;
        ptr = static_cast<char*>(base) + offset;
        return true;
    }
};

template<class T>
struct Queue {
    Mapping rd, wr, ring;
    size_t capacity = 0;

    bool bind(const auto& desc, size_t count) {
        if (desc.quantum != sizeof(T) || !rd.map(desc, 0, 8) || !wr.map(desc, 1, 8) ||
            !ring.map(desc, 2, count * sizeof(T))) return false;
        capacity = desc.grantors[2].extent;
        return capacity % sizeof(T) == 0 && desc.grantors[0].offset % 8 == 0 &&
               desc.grantors[1].offset % 8 == 0;
    }

    bool transfer(T* data, size_t count, bool write, Clock::time_point deadline) {
        auto r = reinterpret_cast<uint64_t*>(rd.ptr);
        auto w = reinterpret_cast<uint64_t*>(wr.ptr);
        const size_t bytes = count * sizeof(T);
        do {
            uint64_t readPos = __atomic_load_n(r, __ATOMIC_ACQUIRE);
            uint64_t writePos = __atomic_load_n(w, __ATOMIC_ACQUIRE);
            uint64_t used = writePos - readPos;
            if (used > capacity) return false;
            if ((write ? capacity - used : used) >= bytes) {
                const uint64_t pos = write ? writePos : readPos;
                const size_t offset = pos % capacity;
                const size_t first = std::min(bytes, capacity - offset);
                auto copy = [&](char* buffer, size_t start, size_t n) {
                    char* local = reinterpret_cast<char*>(data) + start;
                    if (write) memcpy(buffer, local, n);
                    else memcpy(local, buffer, n);
                };
                copy(ring.ptr + offset, 0, first);
                copy(ring.ptr, first, bytes - first);
                __atomic_store_n(write ? w : r, pos + bytes, __ATOMIC_RELEASE);
                return true;
            }
            usleep(200);
        } while (Clock::now() < deadline);
        return false;
    }
};

constexpr int thirdOctave[] = {20,25,31,40,50,63,80,100,125,160,200,250,315,400,500,630,
        800,1000,1250,1600,2000,2500,3150,4000,5000,6300,8000,10000,12500,16000,20000};
static int bandCount = 10;
constexpr float hz[] = {44, 89, 177, 354, 707, 1414, 2828, 5657, 11314, 20000};

static bool set(IEffect& effect, DP value, const char* name) {
    return ok(effect.setParameter(Parameter::make<Parameter::specific>(
            Parameter::Specific::make<Parameter::Specific::dynamicsProcessing>(value))), name);
}

// This HAL rejects a repeated band number in one update, even across channels.
static bool setCut(IEffect& effect, int ch, int cut) {
    std::vector<DP::EqBandConfig> bands;
    for (int b = 0; b < bandCount; ++b) {
        float edge = bandCount == 10 ? hz[b] : b == 30 ? 22000.f :
                std::sqrt(float(thirdOctave[b]*thirdOctave[b+1]));
        bands.push_back({.channel = ch, .band = b, .enable = true,
                         .cutoffFrequencyHz = edge, .gainDb = b == cut ? -12.f : 0.f});
    }
    return set(effect, DP::make<DP::preEqBand>(bands), "preEqBand");
}

static bool configure(IEffect& effect) {
    std::vector<DP::ChannelConfig> enabled;
    std::vector<DP::InputGain> gains;
    for (int ch = 0; ch < channels; ++ch) {
        enabled.push_back({.channel = ch, .enable = true});
        gains.push_back({.channel = ch, .gainDb = -3.f});
    }
    if (!set(effect, DP::make<DP::preEq>(enabled), "preEq")) return false;
    for (int ch = 0; ch < channels; ++ch)
        if (!setCut(effect, ch, -1)) return false;
    return set(effect, DP::make<DP::inputGain>(gains), "inputGain");
}

struct Stream {
    Queue<float> input, output;
    Queue<IEffect::Status> status;
    Mapping event;

    int count = samples;
    bool bind(const IEffect::OpenEffectReturn& mq, int size = samples) {
        count = size;
        if (!input.bind(mq.inputDataMQ, count) || !output.bind(mq.outputDataMQ, count) ||
            !status.bind(mq.statusMQ, 1) || !event.map(mq.statusMQ, 3, 4)) {
            fprintf(stderr, "Invalid FMQ layout\n");
            return false;
        }
        return true;
    }

    bool process(float* block, int n) {
        auto word = reinterpret_cast<uint32_t*>(event.ptr);
        auto deadline = Clock::now() + std::chrono::seconds(1);
        if (!input.transfer(block, count, true, deadline)) {
            fprintf(stderr, "Input FMQ stalled\n");
            return false;
        }
        __atomic_fetch_or(word, dataReady, __ATOMIC_RELEASE);
        syscall(SYS_futex, word, FUTEX_WAKE, 1, nullptr, nullptr, 0);
        IEffect::Status result{};
        if (!status.transfer(&result, 1, false, deadline) || result.status != 0 ||
            result.fmqConsumed != count || result.fmqProduced != count ||
            !output.transfer(block, count, false, deadline)) {
            fprintf(stderr, "FMQ error block=%d status=%d consumed=%d produced=%d\n",
                    n, result.status, result.fmqConsumed, result.fmqProduced);
            return false;
        }
        return true;
    }
};

static bool measure(IEffect& effect, Stream& stream, bool ctrl) {
    std::array<double, channels> baseline{};
    bool follows = true;
    for (float volume : {1.f, .25f, 0.f}) {
        if (ctrl && !ok(effect.setParameter(Parameter::make<Parameter::volumeStereo>(
                Parameter::VolumeStereo{.left = volume, .right = volume})), "volumeStereo"))
            return false;
        float block[samples];
        std::array<double, channels> power{};
        // Ten full 1 kHz cycles per block. Discard 200 ms for overlap and latency.
        for (int n = 0; n < 40; ++n) {
            for (int frame = 0; frame < frames; ++frame) {
                float tone = .1f * std::sin(2 * M_PI * frame / 48) * (ctrl ? 1.f : volume);
                std::fill_n(block + frame * channels, channels, tone);
            }
            if (!stream.process(block, n)) return false;
            if (n >= 20) {
                for (int i = 0; i < samples; ++i) power[i % channels] += double(block[i]) * block[i];
            }
        }
        printf("volume=%.2f rms", volume);
        for (int ch = 0; ch < channels; ++ch) {
            power[ch] = std::sqrt(power[ch] / (20 * frames));
            printf(" %.8g", power[ch]);
            if (volume == 1.f) baseline[ch] = power[ch];
        }
        printf("\nvolume=%.2f relative", volume);
        for (int ch = 0; ch < channels; ++ch) {
            double ratio = power[ch] / baseline[ch];
            printf(" %.6g", ratio);
            follows &= baseline[ch] > 1e-6 && std::abs(ratio - volume) <= (volume ? .01 : 1e-5);
        }
        puts("");
    }
    printf("volume_tracking=%s\n", follows ? "PASS" : "FAIL");
    return follows;
}

struct Reading {
    std::array<double, channels> rms{}, peak{};
};

static double db(double ratio) {
    return 20 * std::log10(std::max(ratio, 1e-12));
}

// Each segment lasts exactly one second, maintaining phase across changes.
// The last half-second spans an integer number of half cycles at every center.
static bool tone(Stream& stream, int frequency, Reading& result, int solo = -1) {
    result = {};
    float block[samples];
    for (int n = 0; n < 100; ++n) {
        for (int frame = 0; frame < frames; ++frame) {
            float value = .1 * std::sin(2 * M_PI * frequency * (n * frames + frame) / 48000);
            auto row = block + frame * channels;
            std::fill_n(row, channels, solo < 0 ? value : 0.f);
            if (solo >= 0) row[solo] = value;
        }
        if (!stream.process(block, n)) return false;
        for (int i = 0; i < samples; ++i) {
            int ch = i % channels;
            double sample = block[i];
            if (!std::isfinite(sample)) return false;
            result.peak[ch] = std::max(result.peak[ch], std::abs(sample));
            if (n >= 50) result.rms[ch] += sample * sample;
        }
    }
    for (double& v : result.rms) v = std::sqrt(v / (50 * frames));
    return true;
}

static bool sweep(IEffect& effect, Stream& stream) {
    constexpr int centers[] = {31, 63, 125, 250, 500, 1000, 2000, 4000, 8000, 16000};
    double minCut = 240, maxCut = 0, neighbor = 0, untouched = 0, peak = 0;
    Reading ref, test;
    for (int band = 0; band < bandCount; ++band) {
        int frequency = bandCount == 10 ? centers[band] : thirdOctave[band];
        if (!tone(stream, frequency, ref)) return false;
        for (double rms : ref.rms) {
            if (std::abs(db(rms * std::sqrt(2.) / .1) + 3) > .1) {
                fprintf(stderr, "Unexpected flat response at %d Hz: rms=%g\n", frequency, rms);
                return false;
            }
        }
        double least = 240, most = 0, adjacent = 0;
        // All channels receive the same tone. Rotate four settings so each channel
        // sees a center cut, lower and upper adjacent cuts (if present), and flat.
        for (int shift = 0; shift < 4; ++shift) {
            for (int ch = 0; ch < channels; ++ch) {
                int role = (ch + shift) % 4;
                if (!setCut(effect, ch, role == 3 ? -1 : band + role - 1)) return false;
            }
            if (!tone(stream, frequency, test)) return false;
            for (int ch = 0; ch < channels; ++ch) {
                int role = (ch + shift) % 4;
                double loss = -db(test.rms[ch] / ref.rms[ch]);
                if (role == 1) {
                    least = std::min(least, loss);
                    most = std::max(most, loss);
                } else if (role == 3) untouched = std::max(untouched, std::abs(loss));
                else adjacent = std::max(adjacent, std::abs(loss));
                peak = std::max(peak, test.peak[ch]);
            }
        }
        for (int ch = 0; ch < channels; ++ch) if (!setCut(effect, ch, -1)) return false;
        printf("hz=%d center_loss_db=%.4f..%.4f adjacent_max_db=%.4f\n", frequency, least, most, adjacent);
        minCut = std::min(minCut, least);
        maxCut = std::max(maxCut, most);
        neighbor = std::max(neighbor, adjacent);
    }

    // A single active input must reach only its own slot. Then drive every
    // slot and vary a single gain, including mute and restore transitions.
    double leakage = -240, gainError = 0, mute = 240;
    if (!tone(stream, 1000, ref)) return false;
    for (double rms : ref.rms) if (rms < .01) return false;
    for (int target = 0; target < channels; ++target) {
        if (!tone(stream, 1000, test, target)) return false;
        for (int ch = 0; ch < channels; ++ch) {
            double level = db(test.rms[ch] / ref.rms[ch]);
            if (ch == target) gainError = std::max(gainError, std::abs(level));
            else leakage = std::max(leakage, level);
        }
        if (!tone(stream, 1000, test)) return false;
        for (float gain : {-15.f, -180.f, -3.f}) {
            std::vector<DP::InputGain> values{{.channel = target, .gainDb = gain}};
            if (!set(effect, DP::make<DP::inputGain>(values), "gain") ||
                !tone(stream, 1000, test)) return false;
            for (int ch = 0; ch < channels; ++ch) {
                double level = db(test.rms[ch] / ref.rms[ch]);
                if (ch == target && gain == -180.f) mute = std::min(mute, -level);
                else {
                    double expected = ch == target ? gain + 3 : 0;
                    gainError = std::max(gainError, std::abs(level - expected));
                }
                peak = std::max(peak, test.peak[ch]);
            }
        }
    }
    double overshoot = db(peak / .1) + 3;
    printf("channels=12 min_cut_db=%.4f adjacent_max_db=%.4f flat_error_db=%.5f "
           "leakage_db=%.3f gain_error_db=%.5f mute_loss_db=%.3f peak_over_flat_db=%.4f\n",
           minCut, neighbor, untouched, leakage, gainError, mute, overshoot);
    bool pass = minCut >= 11.5 && maxCut <= 12.5 && neighbor <= .5 && untouched < .1 &&
                leakage < -100 &&
                gainError < .1 && mute > 120 && overshoot <= .5;
    printf("matrix=%s\n", pass ? "PASS" : "FAIL");
    return pass;
}

static bool vendor(IEffect& effect, std::initializer_list<int32_t> data) {
    DefaultExtension ext;
    ext.bytes.resize(data.size()*sizeof(int32_t));
    memcpy(ext.bytes.data(), data.begin(), ext.bytes.size());
    VendorExtension v;
    if (v.extension.setParcelable(ext)) return false;
    return effect.setParameter(Parameter::make<Parameter::specific>(
        Parameter::Specific::make<Parameter::Specific::vendorEffect>(v))).isOk();
}

static bool readInfo(IEffect& effect, int32_t (&data)[8]) {
    DefaultExtension request;
    request.bytes.resize(sizeof(data));
    memcpy(request.bytes.data(), data, sizeof(data));
    VendorExtension ext;
    Parameter reply;
    if (ext.extension.setParcelable(request) ||
        !effect.getParameter(Parameter::Id::make<Parameter::Id::vendorEffectTag>(ext), &reply).isOk()
        || reply.getTag() != Parameter::specific) return false;
    const auto& s = reply.get<Parameter::specific>();
    std::optional<DefaultExtension> payload;
    if (s.getTag() != Parameter::Specific::vendorEffect ||
        s.get<Parameter::Specific::vendorEffect>().extension.getParcelable(&payload) ||
        !payload || payload->bytes.size() != sizeof(data)) return false;
    memcpy(data, payload->bytes.data(), sizeof(data));
    return true;
}

static bool readBlocks(IEffect& effect, int minimum) {
    int32_t data[8]{0,4,16,3};
    if (!readInfo(effect, data)) return false;
    printf("AIDL rate=%d mask=0x%x enabled=%d blocks=%d\n",data[4],data[5],data[6],data[7]);
    return !data[0] && data[1] == 4 && data[2] == 16 && data[3] == 3 &&
        data[4] == 48000 && data[5] == 0x2d63f && data[6] == 1 && data[7] >= minimum;
}

static bool dedicatedSweep(IEffect& effect, Stream& stream) {
    int32_t removed[8]{0,4,16,6};
    if (vendor(effect,{0,4,8,7,1,1}) || readInfo(effect, removed) || !readBlocks(effect, 0)) return false;
    if (!measure(effect, stream, false) ||
        effect.setParameter(Parameter::make<Parameter::volumeStereo>(Parameter::VolumeStereo{})).isOk() ||
        vendor(effect,{0,4,24,1,0,31,1000,4300,-1200,0}) ||
        vendor(effect,{0,4,24,1,0,17,1000,4318,1,0}) ||
        vendor(effect,{0,4,24,1,0,0,1000,20000,-1500,1}) ||
        vendor(effect,{0,4,12,2,12,0,1})) return false;
    Reading ref, test;
    double error = 0, other = 0;
    for (int b = 0; b < 31; b++) {
        if (!tone(stream, thirdOctave[b], ref)) return false;
        for (int parity = 0; parity < 2; parity++) {
            for (int ch = 0; ch < channels; ch++)
                if (!vendor(effect, {0,4,24,1,ch,b,thirdOctave[b],4318,
                            ch % 2 == parity ? -1200 : 0,0})) return false;
            if (!tone(stream, thirdOctave[b], test)) return false;
            for (int ch = 0; ch < channels; ch++) {
                if (ref.rms[ch] < .01) return false;
                double gain = db(test.rms[ch] / ref.rms[ch]);
                if (ch % 2 == parity) error = std::max(error, std::abs(gain + 12));
                else other = std::max(other, std::abs(gain));
            }
        }
        for (int ch = 0; ch < channels; ch++)
            if (!vendor(effect,{0,4,24,1,ch,b,thirdOctave[b],4318,0,0})) return false;
    }
    printf("AIDL centers=372 max_error_db=%.6f other_channels_db=%.6f\n", error, other);
    if (error > .05 || other > .05 || !tone(stream,432,ref)) return false;
    if (!vendor(effect,{0,4,24,1,9,17,432,8000,-600,0}) ||
        !vendor(effect,{0,4,12,2,11,-600,1}) || !tone(stream,432,test) ||
        std::abs(db(test.rms[9]/ref.rms[9])+6) > .05 || test.rms[11] != 0 ||
        !vendor(effect,{0,4,12,2,11,-600,0}) || !tone(stream,432,test) ||
        std::abs(db(test.rms[11]/ref.rms[11])+6) > .05) return false;
    puts("AIDL arbitrary_peak=432Hz Q=8 trim_mute=PASS");
    // Channel 0 starts flat. Do not trust a caller to supply the required trim.
    if (!tone(stream,910,ref) ||
        vendor(effect,{0,4,36,4,0,5,0,0,0,0,3001,0,0}) ||
        vendor(effect,{0,4,36,4,0,10,0,0,0,0,0,0,0}) ||
        !vendor(effect,{0,4,36,4,0,5,0,0,0,0,3000,0,0}) ||
        vendor(effect,{0,4,12,2,0,0,0}) ||
        !tone(stream,910,test) || std::abs(db(test.rms[0]/ref.rms[0])+1) > .05 ||
        std::abs(db(test.rms[1]/ref.rms[1])) > .05 ||
        !tone(stream,1000,ref) ||
        !vendor(effect,{0,4,56,4,0,10,0,0,0,0,0,0,0,1500,0,0,0,0}) ||
        !tone(stream,1000,test) || std::abs(db(test.rms[0]/ref.rms[1])+1) > .05 ||
        !vendor(effect,{0,4,56,4,0,10,0,0,3000,3000,3000,3000,3000,3000,3000,3000,3000,3000}) ||
        !tone(stream,1000,test) || test.rms[0] > ref.rms[1]*.9 ||
        !vendor(effect,{0,4,140,4,0,31,0,0, 0,0,0,0,0,0,0,0,0,0, 0,0,0,0,0,0,0,-600,0,0,
                          0,0,0,0,0,0,0,0,0,0,0}) ||
        !tone(stream,1000,test) || std::abs(db(test.rms[0]/ref.rms[1])+6) > .05 ||
        !vendor(effect,{0,4,140,4,0,31,0,0, 0,0,0,0,0,0,0,0,0,0, 0,0,0,0,0,0,0,1500,0,0,
                          0,0,0,0,0,0,0,0,0,0,0}) ||
        !tone(stream,1000,test) || std::abs(db(test.rms[0]/ref.rms[1])+1) > .05) return false;
    puts("AIDL profiles=5/10/31 boost_headroom=PASS");
    return readBlocks(effect, 9720);
}

static bool txSweep(IEffect& effect, Parameter::Common common) {
    common.input.base.channelMask = AudioChannelLayout::make<AudioChannelLayout::layoutMask>(3);
    common.output = common.input;
    IEffect::OpenEffectReturn mq;
    Stream stream;
    if (!effect.open(common, std::nullopt, &mq).isOk() || !stream.bind(mq, frames*2) ||
        !effect.command(CommandId::START).isOk() ||
        vendor(effect,{0,4,4,5,-2}) || vendor(effect,{0,4,4,5,7}) ||
        vendor(effect,{0,4,8,5,1}) || vendor(effect,{0,4,4,5,1,2})) return false;
    // Exercise the actual FMQ, including switching back to exact dry passthrough.
    float block[frames*2], dry[frames*2];
    for (int i = 0; i < frames; ++i) {
        dry[2*i] = .08f * std::sin(i * .13);
        dry[2*i+1] = .06f * std::cos(i * .023);
    }
    int32_t removed[8]{0,4,16,6};
    if (readInfo(effect, removed)) return false;
    int32_t caps[8]{0,4,16,8};
    if (!readInfo(effect,caps) || caps[4] != 2 || caps[5] || caps[6] || caps[7] ||
        vendor(effect,{0,4,8,7,4,1}) || vendor(effect,{0,4,8,7,1,-2}) ||
        vendor(effect,{0,4,4,5,6}) || vendor(effect,{0,4,8,7,-1,0})) return false;
    std::array<std::array<float, frames*2>, 16> variants{};
    for (int i = 0; i < 16; ++i) {
        if (!vendor(effect,{0,4,8,7,i/4,i%4})) return false;
        for (int n = 0; n < 50; ++n) {
            memcpy(block,dry,sizeof(block));
            if (!stream.process(block,n)) return false;
            for (float sample : block)
                if (!std::isfinite(sample) || std::abs(sample) > .081f) return false;
        }
        for (int j = 0; j < i; ++j) if (!memcmp(block,variants[j].data(),sizeof(block))) return false;
        if (i == 0 && memcmp(block,dry,sizeof(block))) return false;
        memcpy(variants[i].data(),block,sizeof(block));
    }
    if (!vendor(effect,{0,4,8,7,0,0})) return false;
    for (int n = 0; n < 4; ++n) {
        memcpy(block,dry,sizeof(block));
        if (!stream.process(block,n)) return false;
    }
    if (memcmp(block,dry,sizeof(block))) return false;
    puts("Dolby Mobile surround x bass 16 combinations=PASS");
    if (!vendor(effect,{0,4,8,7,2,1}) || !stream.process(block,0) ||
        !effect.command(CommandId::RESET).isOk() || !effect.command(CommandId::START).isOk()) return false;
    memset(block,0,sizeof(block));
    if (!stream.process(block,1)) return false;
    for (float sample : block) if (sample != 0) return false;
    return effect.command(CommandId::STOP).isOk() && effect.close().isOk();
}

static bool run(IEffect& effect, bool ctrl, bool matrix, bool dedicated) {
    Parameter::Common common;
    common.session = 1;
    common.ioHandle = 1;
    common.input.frameCount = frames;
    common.input.base.sampleRate = 48000;
    common.input.base.channelMask = AudioChannelLayout::make<AudioChannelLayout::layoutMask>(0x2d63f);
    common.input.base.format.type = AudioFormatType::PCM;
    common.input.base.format.pcm = PcmType::FLOAT_32_BIT;
    common.output = common.input;
    DP::EngineArchitecture engine;
    // At 40 ms the 63 Hz band overlaps its neighbor on the tested implementation.
    engine.preferredProcessingDurationMs = matrix ? 80 : 10;
    if (matrix) printf("preferred_ms=%.0f target_cut_db=12 mute_gain_db=-180\n",
                       engine.preferredProcessingDurationMs);
    engine.preEqStage = {.inUse = true, .bandCount = bandCount};
    auto specific = Parameter::Specific::make<Parameter::Specific::dynamicsProcessing>(
            DP::make<DP::engineArchitecture>(engine));
    IEffect::OpenEffectReturn mq;
    if (dedicated) {
        auto global = common;
        global.session = 0;
        if (effect.open(global, std::nullopt, &mq).isOk() ||
            !ok(effect.open(common, std::nullopt, &mq), "lab open")) return false;
        Stream stream;
        if (!stream.bind(mq) || !ok(effect.command(CommandId::START), "start") ||
            vendor(effect,{0,4,4,5,2}) || !dedicatedSweep(effect, stream) || !ok(effect.command(CommandId::RESET), "reset") ||
            !ok(effect.command(CommandId::START), "restart") || !readBlocks(effect, 9720) ||
            !ok(effect.command(CommandId::STOP), "stop"))
            return false;
        float block[samples]{};
        for (float& sample : block) sample = .125f;
        if (!stream.process(block, 0)) return false;
        for (float sample : block) if (sample != 0) return false;
        if (!ok(effect.command(CommandId::START), "resume") || !stream.process(block, 1) ||
            !readBlocks(effect, 9721) || !ok(effect.command(CommandId::STOP), "stop") ||
            !ok(effect.close(), "close")) return false;
        for (float sample : block) if (sample != 0) return false;
        puts("AIDL inactive_silence_resume=PASS");
        // Unconsumed PCM must never survive a reset into another configuration.
        IEffect::OpenEffectReturn fresh;
        Stream pending;
        State state;
        if (!ok(effect.open(common, std::nullopt, &fresh), "recreate") ||
            !pending.bind(fresh) || !pending.input.transfer(block, samples, true,
                Clock::now() + std::chrono::seconds(1)) ||
            effect.command(CommandId::RESET).isOk() || effect.getState(&state).isOk() ||
            effect.command(CommandId::START).isOk() || !ok(effect.close(), "discard")) return false;
        puts("AIDL pending_reset_rejected=PASS");
        Descriptor d;
        if (!effect.getDescriptor(&d).isOk()) return false;
        if (d.common.implementor == "Atmos EQ + Dolby Mobile") return txSweep(effect, common);
        return true;
    }
    if (!ok(effect.open(common, specific, &mq), "open")) return false;
    bool passed = configure(effect) && ok(effect.command(CommandId::START), "start");
    if (passed) {
        Stream stream;
        passed = stream.bind(mq) && (matrix ? sweep(effect, stream) : measure(effect, stream, ctrl));
        passed &= ok(effect.command(CommandId::STOP), "stop");
    }
    return ok(effect.close(), "close") && passed;
}

int main(int argc, char** argv) {
    if (argc == 3 && !strcmp(argv[2], "--matrix31")) bandCount = 31;
    bool matrix = bandCount == 31 || (argc == 3 && !strcmp(argv[2], "--matrix"));
    bool dedicated = argc == 3 && !strcmp(argv[2], "--dedicated");
    if (argc != 2 && !matrix && !dedicated) {
        fprintf(stderr, "Usage: %s path/to/effect.so [--matrix|--matrix31|--dedicated]\n", argv[0]);
        return 2;
    }
    void* lib = dlopen(argv[1], RTLD_NOW | RTLD_LOCAL);
    if (!lib) {
        fprintf(stderr, "dlopen: %s\n", dlerror());
        return 2;
    }
    using Query = binder_exception_t (*)(const AudioUuid*, Descriptor*);
    using Create = binder_exception_t (*)(const AudioUuid*, Effect*);
    using Destroy = binder_exception_t (*)(const Effect&);
    auto query = reinterpret_cast<Query>(dlsym(lib, "queryEffect"));
    auto create = reinterpret_cast<Create>(dlsym(lib, "createEffect"));
    auto destroy = reinterpret_cast<Destroy>(dlsym(lib, "destroyEffect"));
    const AudioUuid stock{int32_t(0xe0e6539b), 0x1781, 0x7261, 0x676f,
                         {0x6d, 0x75, 0x73, 0x69, 0x63, 0x40}};
    const AudioUuid lab{0x779c2e01,0xbefa,0x4cd6,0xaa01,{0x41,0xef,0xab,0x51,0xc9,0x31}};
    const auto& uuid = dedicated ? lab : stock;
    Descriptor desc;
    if (!query || !create || !destroy || query(&uuid, &desc) != EX_NONE) {
        fprintf(stderr, "Missing entry point or unsupported DP implementation UUID\n");
        return 2;
    }
    if (dedicated) {
        Effect wrong;
        Descriptor other;
        if (query(&stock,&other) == EX_NONE || create(&stock,&wrong) == EX_NONE ||
            desc.common.id.uuid != lab || desc.common.name != "Atmos EQ Studio" ||
            desc.common.flags.volume != Flags::Volume::NONE) return 2;
    }
    auto mode = desc.common.flags.volume;
    if (mode != Flags::Volume::CTRL && mode != Flags::Volume::NONE) {
        fprintf(stderr, "Unsupported volume mode %d\n", int(mode));
        return 2;
    }
    printf("mode=%s rate=48000 mask=0x2d63f input_gain_db=%d\n",
           mode == Flags::Volume::CTRL ? "CTRL" : "NONE", dedicated ? 0 : -3);
    if (matrix && mode != Flags::Volume::NONE) {
        fprintf(stderr, "Matrix requires volume NONE\n");
        return 2;
    }
    Effect effect;
    if (create(&uuid, &effect) != EX_NONE || !effect) {
        fprintf(stderr, "createEffect failed\n");
        return 2;
    }
    Descriptor live;
    bool passed = effect->getDescriptor(&live).isOk() && live.common == desc.common &&
            run(*effect, mode == Flags::Volume::CTRL, matrix, dedicated);
    if (destroy(effect) != EX_NONE) {
        fprintf(stderr, "destroyEffect failed\n");
        return 2;
    }
    effect.reset();
    return passed ? 0 : 1;
}
