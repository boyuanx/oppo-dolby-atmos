// Standalone reference headphone renderer for the AIDL V3 effect lab.
#include <aidl/android/hardware/audio/effect/BnEffect.h>
#include <fmq/AidlMessageQueue.h>
#include <aidl/android/hardware/audio/effect/DefaultExtension.h>
#include "profiles/model.h"
#include <algorithm>
#include <array>
#include <atomic>
#include <cmath>
#include <mutex>
#include <thread>
#ifdef ROOMLAB_WORKER
#include <android/log.h>
#include <unistd.h>
#endif

using namespace aidl::android::hardware::audio::effect;
using namespace aidl::android::media::audio::common;
using Result = ndk::ScopedAStatus;
using Level = Spatialization::Level;
using android::hardware::EventFlag;
template<typename T> using Queue = android::AidlMessageQueue<T, android::SynchronizedReadWrite>;

namespace {
constexpr size_t frames = 480;

struct Renderer {
    // Android 7.1.4 order. Each pair uses mirrored near/far ear paths.
    // The far ear gets a delayed, low-passed copy (up to 0.625 ms at 48 kHz).
    // Near + far gains across all pairs plus center and LFE sum to 0.96 per ear.
    struct Pair {
        int left, delay;
        float nearGain, farGain, nearAlpha, farAlpha;
    };
    static constexpr Pair pairs[] = {
        {0,  13, .210f, .090f, .95f, .54f}, // front
        {4,  20, .115f, .045f, .54f, .28f}, // back
        {6,  30, .125f, .035f, .82f, .21f}, // side
        {8,  10, .085f, .035f, .72f, .46f}, // top front
        {10, 15, .075f, .025f, .46f, .32f}, // top back
    };
    float history[12][32]{};
    float near[12]{}, far[12]{};
    unsigned pos = 0;

    void render(const float* in, float* out, Level level) {
        for (size_t i = 0; i < frames; ++i, in += 12, out += 2) {
            out[0] = out[1] = .09f * in[2] + .03f * in[3];
            for (auto p : pairs) {
                for (int ear = 0; ear < 2; ++ear) {
                    int ch = p.left + ear;
                    if (level == Level::NONE) {
                        out[ear] += (p.nearGain + p.farGain) * in[ch];
                        continue;
                    }
                    history[ch][pos] = in[ch];
                    float delayed = history[ch][(pos - p.delay) & 31];
                    near[ch] += p.nearAlpha * (in[ch] - near[ch]);
                    far[ch] += p.farAlpha * (delayed - far[ch]);
                    out[ear] += p.nearGain * near[ch];
                    out[1 - ear] += p.farGain * far[ch];
                }
            }
            pos = (pos + 1) & 31;
        }
    }
};

struct Stream {
    static constexpr uint32_t ready = 1u << 11;
    Queue<IEffect::Status> status{1,true};
    Queue<float> input, output{frames * 2};
    EventFlag* event = nullptr;
    std::vector<float> buffer;
    std::array<float, frames * 2> stereo{};
    std::mutex guard;
    Renderer dsp;
    std::unique_ptr<ProfileRenderer> model;
    int profile = -1;
    Level level = Level::NONE;
    std::vector<AudioDeviceDescription> devices;
    bool active = false;
    std::atomic<bool> exit{false};
    std::thread worker;
#ifdef ROOMLAB_LOSS
    unsigned requests = 0;
#endif

    explicit Stream(size_t samples) : input(samples), buffer(samples) {}
    bool start(IEffect::OpenEffectReturn& mq) {
        if (!status.isValid() || !input.isValid() || !output.isValid() ||
            EventFlag::createEventFlag(status.getEventFlagWord(), &event)) return false;
        mq.statusMQ = status.dupeDesc();
        mq.inputDataMQ = input.dupeDesc();
        mq.outputDataMQ = output.dupeDesc();
        worker = std::thread([this] {
            while (!exit.load()) {
                uint32_t bits = 0;
                auto rc = event->wait(ready, &bits, 0, true);
                if (rc == -EINTR || rc == -EAGAIN) continue;
                if (rc != 0 || exit.load()) break;
                std::lock_guard lock(guard);
                if (exit.load()) break;
                size_t n = input.availableToRead();
                if (!n) continue;
#ifdef ROOMLAB_LOSS
                // One silent warmup, then leave the 601st live request unanswered.
                if (++requests == 602) {
#ifdef ROOMLAB_WORKER
                    __android_log_print(ANDROID_LOG_INFO, "RoomLabWorker", "exiting at live request 601");
                    _exit(0);
#else
                    break;
#endif
                }
#endif
                IEffect::Status result{.status = -EINVAL};
                if (n <= buffer.size() && input.read(buffer.data(), n) && n == buffer.size() &&
                    output.availableToWrite() >= stereo.size() &&
                    std::all_of(buffer.begin(), buffer.end(), [](float v) { return std::isfinite(v); })) {
                    if (!active) {
                        stereo.fill(0);
                    } else if (profile >= 0 && level == Level::MULTICHANNEL) {
                        model->render(buffer.data(), stereo.data(), n / frames, profile);
                    } else if (n == stereo.size()) {
                        std::copy(buffer.begin(), buffer.end(), stereo.begin());
                    } else {
                        for (auto& v : buffer) v = std::clamp(v, -1.f, 1.f);
                        dsp.render(buffer.data(), stereo.data(), level);
                    }
                    if (output.write(stereo.data(), stereo.size()))
                        result = {0, int(n), int(stereo.size())};
                }
                if (result.status) exit = true;
                if (!status.writeBlocking(&result, 1, 100000000) || result.status) break;
            }
            exit = true;
        });
        return true;
    }
    ~Stream() {
        exit = true;
        if (event) event->wake(ready);
        if (worker.joinable()) worker.join();
        if (event) EventFlag::deleteEventFlag(&event);
    }
};
class Reference final : public BnEffect {
    std::mutex mutex;
    std::unique_ptr<Stream> stream;
    Parameter::Common config;
    static Result bad() { return Result::fromExceptionCode(EX_ILLEGAL_ARGUMENT); }
    static Result wrongState() { return Result::fromExceptionCode(EX_ILLEGAL_STATE); }
public:
    Result open(const Parameter::Common& c, const std::optional<Parameter::Specific>& specific,
                OpenEffectReturn* out) override {
        std::lock_guard lock(mutex);
        if (stream) return wrongState();
        const auto& b = c.input.base;
        auto stereo = c.input;
        stereo.base.channelMask = AudioChannelLayout::make<AudioChannelLayout::layoutMask>(3);
        if (specific || c.session < 0 || c.input.frameCount != frames || c.output != stereo ||
            b.sampleRate != 48000 || b.format.type != AudioFormatType::PCM ||
            b.format.pcm != PcmType::FLOAT_32_BIT || !b.format.encoding.empty() ||
            b.channelMask.getTag() != AudioChannelLayout::layoutMask) return bad();
        int mask = b.channelMask.get<AudioChannelLayout::layoutMask>();
        if (mask != 3 && mask != 0x2d63f) return bad();
        auto s = std::make_unique<Stream>(frames * __builtin_popcount(mask));
        if (!s->start(*out)) return wrongState();
        config = c;
        stream = std::move(s);
        return Result::ok();
    }
    Result getDescriptor(Descriptor* out) override {
        *out = {};
        out->common.id.type = {int32_t(0xccd4cf09),0xa79d,0x46c2,0x9aae,{0x06,0xa1,0x69,0x8d,0x6c,0x8f}};
        out->common.id.uuid = {0x779c2e02,0xbefa,0x4cd6,0xaa01,{0x41,0xef,0xab,0x51,0xc9,0x31}};
        out->common.name = "Reference Headphone Spatializer";
        out->common.implementor = "Atmos EQ";
        out->common.flags.volume = Flags::Volume::NONE;
        return Result::ok();
    }
    Result reopen(OpenEffectReturn*) override {
        return Result::fromExceptionCode(EX_UNSUPPORTED_OPERATION);
    }
    Result close() override {
        std::lock_guard lock(mutex);
        if (stream && stream->active && !stream->exit) return wrongState();
        stream.reset();
        return Result::ok();
    }
    Result getState(State* out) override {
        std::lock_guard lock(mutex);
        if (stream && stream->exit) return wrongState();
        *out = !stream ? State::INIT : stream->active ? State::PROCESSING : State::IDLE;
        return Result::ok();
    }
    Result command(CommandId id) override {
        std::lock_guard lock(mutex);
        if (!stream) return wrongState();
        std::lock_guard audio(stream->guard);
        if (stream->exit) return wrongState();
        switch (id) {
            case CommandId::START: stream->active = true; break;
            case CommandId::STOP:
            case CommandId::RESET:
                // Do not reuse pending PCM across a reset. Recreate dirty queues.
                if (stream->input.availableToRead() || stream->output.availableToRead() ||
                    stream->status.availableToRead()) {
                    stream->exit = true;
                    return wrongState();
                }
                stream->active = false;
                stream->dsp = {};
                if (stream->profile >= 0) stream->model = std::make_unique<ProfileRenderer>();
                break;
            default: return bad();
        }
        return Result::ok();
    }
    Result setParameter(const Parameter& p) override {
        std::lock_guard lock(mutex);
        if (!stream || stream->exit) return wrongState();
        if (p.getTag() == Parameter::deviceDescription) {
            const auto& devices = p.get<Parameter::deviceDescription>();
#ifdef ROOMLAB_A2DP
            if (devices.size() != 1 || devices[0].type != AudioDeviceType::OUT_DEVICE ||
                devices[0].connection != "bt-a2dp") return bad();
#else
            if (devices.size() != 1 || devices[0].type != AudioDeviceType::OUT_HEADPHONE) return bad();
#endif
            stream->devices = devices;
            return Result::ok();
        }
        if (p.getTag() != Parameter::specific) return bad();
        const auto& s = p.get<Parameter::specific>();
        if (s.getTag() != Parameter::Specific::spatializer) return bad();
        const auto& value = s.get<Parameter::Specific::spatializer>();
        if (value.getTag() == Spatializer::vendor) {
            std::optional<DefaultExtension> payload;
            int32_t words[5];
            if (value.get<Spatializer::vendor>().extension.getParcelable(&payload) ||
                !payload || payload->bytes.size() != sizeof(words)) return bad();
            memcpy(words, payload->bytes.data(), sizeof(words));
            if (words[0] || words[1] != 4 || words[2] != 4 || words[3] != 0x100 ||
                words[4] < 0 || words[4] > 3) return bad();
            std::lock_guard audio(stream->guard);
            if (stream->active) return wrongState();
            stream->profile = words[4];
            stream->model = std::make_unique<ProfileRenderer>();
            return Result::ok();
        }
        if (value.getTag() != Spatializer::spatializationLevel) return bad();
        auto level = value.get<Spatializer::spatializationLevel>();
        if (level != Level::MULTICHANNEL && level != Level::NONE) return bad();
        std::lock_guard audio(stream->guard);
        if (stream->level != level) {
            if (stream->active && stream->profile >= 0) return wrongState();
            stream->dsp = {};
            if (stream->profile >= 0) stream->model = std::make_unique<ProfileRenderer>();
        }
        stream->level = level;
        return Result::ok();
    }
    Result getParameter(const Parameter::Id& id, Parameter* out) override {
        std::lock_guard lock(mutex);
        if (!stream || stream->exit) return wrongState();
        if (id.getTag() == Parameter::Id::commonTag) {
            switch (id.get<Parameter::Id::commonTag>()) {
                case Parameter::common: *out = Parameter::make<Parameter::common>(config); break;
                case Parameter::deviceDescription:
                    *out = Parameter::make<Parameter::deviceDescription>(stream->devices);
                    break;
                default: return bad();
            }
            return Result::ok();
        }
        if (id.getTag() != Parameter::Id::spatializerTag) return bad();
        const auto& tag = id.get<Parameter::Id::spatializerTag>();
        if (tag.getTag() != Spatializer::Id::commonTag ||
            tag.get<Spatializer::Id::commonTag>() != Spatializer::spatializationLevel) return bad();
        *out = Parameter::make<Parameter::specific>(
                Parameter::Specific::make<Parameter::Specific::spatializer>(
                    Spatializer::make<Spatializer::spatializationLevel>(stream->level)));
        return Result::ok();
    }
};
}

std::shared_ptr<IEffect> makeReference() {
    return ndk::SharedRefBase::make<Reference>();
}
