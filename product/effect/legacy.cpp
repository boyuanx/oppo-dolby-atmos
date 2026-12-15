// Emulator only. A distinct insert effect, never a replacement for DynamicsProcessing.
#include <hardware/audio_effect.h>
#include <atomic>
#include <cstring>
#include <new>
#include "controls.h"

namespace {
constexpr effect_descriptor_t descriptor{
    {0x779c2e00, 0xbefa, 0x4cd6, 0xaa01, {0x41,0xef,0xab,0x51,0xc9,0x31}},
    {0x779c2e01, 0xbefa, 0x4cd6, 0xaa01, {0x41,0xef,0xab,0x51,0xc9,0x31}},
    EFFECT_CONTROL_API_VERSION,
    EFFECT_FLAG_TYPE_INSERT | EFFECT_FLAG_VOLUME_NONE |
        EFFECT_FLAG_INPUT_DIRECT | EFFECT_FLAG_OUTPUT_DIRECT,
    0, 0, "Atmos EQ Studio", "Atmos EQ"
};

struct Context {
    effect_interface_s* ops;
    std::atomic_flag busy = ATOMIC_FLAG_INIT;
    effect_config_t config{};
    atmos::Parametric dsp;
    bool enabled = false;
    int channels = 0;
    uint32_t blocks = 0;

    int configure(const effect_config_t& next) {
        const auto& in = next.inputCfg;
        const auto& out = next.outputCfg;
        if (in.samplingRate != out.samplingRate || in.channels != out.channels ||
            in.format != AUDIO_FORMAT_PCM_FLOAT || out.format != in.format ||
            in.accessMode != EFFECT_BUFFER_ACCESS_READ ||
            (out.accessMode != EFFECT_BUFFER_ACCESS_WRITE &&
             out.accessMode != EFFECT_BUFFER_ACCESS_ACCUMULATE) ||
            (in.channels != AUDIO_CHANNEL_OUT_STEREO &&
             in.channels != AUDIO_CHANNEL_OUT_7POINT1POINT4)) return -EINVAL;
        // Access mode can change when the framework adds/removes another effect.
        // Preserve controls. Require a new instance for a new stream layout.
        if (channels && (in.samplingRate != config.inputCfg.samplingRate ||
                         in.channels != config.inputCfg.channels)) return -EINVAL;
        int n = __builtin_popcount(in.channels);
        if (!channels && !dsp.configure(in.samplingRate, n)) return -EINVAL;
        channels = n;
        config = next;
        return 0;
    }
};
static_assert(sizeof(effect_param_t) == 12);

// HAL commands and audio are serialized by the mixer. Reject overlapping calls
// from other clients without blocking the processing thread.
struct Guard {
    Context& c;
    bool acquired = !c.busy.test_and_set(std::memory_order_acquire);
    ~Guard() { if (acquired) c.busy.clear(std::memory_order_release); }
};

int process(effect_handle_t h, audio_buffer_t* in, audio_buffer_t* out) {
    if (!h || !in || !out || !in->f32 || !out->f32 || in->frameCount != out->frameCount)
        return -EINVAL;
    auto& c = *reinterpret_cast<Context*>(h);
    Guard lock{c};
    if (!lock.acquired) return -EBUSY;
    if (!c.enabled) return -ENODATA;
    if (c.config.outputCfg.accessMode == EFFECT_BUFFER_ACCESS_WRITE) {
        c.dsp.process(in->f32, out->f32, in->frameCount);
    } else {
        float scratch[64 * 12];
        for (size_t offset = 0; offset < in->frameCount; ) {
            const size_t n = std::min<size_t>(64, in->frameCount - offset);
            const size_t index = offset * c.channels;
            c.dsp.process(in->f32 + index, scratch, n);
            for (size_t i = 0; i < n * c.channels; ++i) out->f32[index + i] += scratch[i];
            offset += n;
        }
    }
    ++c.blocks;
    return 0;
}

int command(effect_handle_t h, uint32_t cmd, uint32_t bytes, void* data,
            uint32_t* size, void* reply) {
    if (!h) return -EINVAL;
    auto& c = *reinterpret_cast<Context*>(h);
    Guard lock{c};
    if (!lock.acquired) return -EBUSY;
    if (cmd == EFFECT_CMD_RESET) {
        c.dsp.reset();
        return 0;
    }
    if (!size || !reply || *size < 4) return -EINVAL;
    int32_t status = 0;
    switch (cmd) {
        case EFFECT_CMD_INIT:
            c.enabled = false;
            c.dsp.reset();
            break;
        case EFFECT_CMD_SET_CONFIG: {
            if (!data || bytes != sizeof(effect_config_t)) return -EINVAL;
            effect_config_t next;
            memcpy(&next, data, sizeof(next));
            status = c.configure(next);
            break;
        }
        case EFFECT_CMD_GET_CONFIG:
            if (!c.channels || *size < sizeof(c.config)) return -EINVAL;
            *size = sizeof(c.config);
            memcpy(reply, &c.config, *size);
            return 0;
        case EFFECT_CMD_ENABLE:
            if (!c.channels) status = -EINVAL;
            else c.enabled = true;
            break;
        case EFFECT_CMD_DISABLE:
            c.enabled = false;
            c.dsp.reset();
            break;
        case EFFECT_CMD_SET_PARAM:
            status = c.channels && atmos::setControl(c.dsp, data, bytes) ? 0 : -EINVAL;
            break;
        case EFFECT_CMD_GET_PARAM: {
            uint32_t req[4];
            if (!data || bytes < sizeof(req) || *size < 32) return -EINVAL;
            memcpy(req, data, sizeof(req));
            if (req[1] != 4 || req[2] < 16 || req[3] != 3) return -EINVAL;
            const uint32_t info[]{0, 4, 16, 3, c.config.inputCfg.samplingRate,
                                  c.config.inputCfg.channels, c.enabled, c.blocks};
            *size = sizeof(info);
            memcpy(reply, info, *size);
            return 0;
        }
        default:
            return -EINVAL;
    }
    *size = sizeof(status);
    memcpy(reply, &status, *size);
    return 0;
}

int describe(effect_handle_t h, effect_descriptor_t* out) {
    if (!h || !out) return -EINVAL;
    *out = descriptor;
    return 0;
}

effect_interface_s ops{process, command, describe, nullptr};

int query(const effect_uuid_t* id, effect_descriptor_t* out) {
    if (!id || !out) return -EINVAL;
    if (memcmp(id, &descriptor.uuid, sizeof(*id))) return -ENOENT;
    *out = descriptor;
    return 0;
}

int create(const effect_uuid_t* id, int32_t session, int32_t, effect_handle_t* out) {
    if (!id || !out || session <= 0) return -EINVAL;
    if (memcmp(id, &descriptor.uuid, sizeof(*id))) return -ENOENT;
    auto* c = new(std::nothrow) Context{};
    if (!c) return -ENOMEM;
    c->ops = &ops;
    *out = &c->ops;
    return 0;
}

int release(effect_handle_t h) {
    if (!h) return -EINVAL;
    delete reinterpret_cast<Context*>(h);
    return 0;
}
}

extern "C" {
__attribute__((visibility("default"))) audio_effect_library_t AUDIO_EFFECT_LIBRARY_INFO_SYM{
    AUDIO_EFFECT_LIBRARY_TAG, EFFECT_LIBRARY_API_VERSION, "Atmos EQ Studio",
    "Atmos EQ", create, release, query, nullptr
};
}
