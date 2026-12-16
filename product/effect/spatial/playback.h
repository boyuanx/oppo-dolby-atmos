#pragma once
#include <aaudio/AAudio.h>
#include <atomic>

// Single control thread. The renderer and its cookie must remain valid until stop returns.
class Playback {
    AAudioStream* stream = nullptr;
    void* context = nullptr;
    void (*fill)(void*, float*, int) = nullptr;
    std::atomic<bool> failed{false};

    static aaudio_data_callback_result_t data(AAudioStream*, void* user, void* audio, int32_t frames) {
        auto& self = *static_cast<Playback*>(user);
        if (!audio || frames < 1 || frames > 480) {
            self.failed = true;
            return AAUDIO_CALLBACK_RESULT_STOP;
        }
        self.fill(self.context, static_cast<float*>(audio), frames);
        return AAUDIO_CALLBACK_RESULT_CONTINUE;
    }

    static void error(AAudioStream*, void* user, aaudio_result_t) {
        static_cast<Playback*>(user)->failed = true;
    }

  public:
    Playback() = default;
    Playback(const Playback&) = delete;
    Playback& operator=(const Playback&) = delete;
    ~Playback() { stop(); }

    bool start(void* cookie, void (*render)(void*, float*, int)) {
        if (stream || !render) return false;
        AAudioStreamBuilder* builder = nullptr;
        if (AAudio_createStreamBuilder(&builder) != AAUDIO_OK) return false;
        context = cookie;
        fill = render;
        failed = false;
        AAudioStreamBuilder_setDirection(builder, AAUDIO_DIRECTION_OUTPUT);
        AAudioStreamBuilder_setUsage(builder, AAUDIO_USAGE_MEDIA);
        AAudioStreamBuilder_setContentType(builder, AAUDIO_CONTENT_TYPE_MUSIC);
        AAudioStreamBuilder_setSharingMode(builder, AAUDIO_SHARING_MODE_SHARED);
        AAudioStreamBuilder_setPerformanceMode(builder, AAUDIO_PERFORMANCE_MODE_NONE);
        AAudioStreamBuilder_setFormat(builder, AAUDIO_FORMAT_PCM_FLOAT);
        AAudioStreamBuilder_setChannelCount(builder, 2);
        AAudioStreamBuilder_setSampleRate(builder, 48000);
        AAudioStreamBuilder_setFramesPerDataCallback(builder, 480);
        AAudioStreamBuilder_setDataCallback(builder, data, this);
        AAudioStreamBuilder_setErrorCallback(builder, error, this);
        auto result = AAudioStreamBuilder_openStream(builder, &stream);
        AAudioStreamBuilder_delete(builder);
        if (result != AAUDIO_OK) return false;
        if (AAudioStream_getChannelCount(stream) != 2 ||
            AAudioStream_getSampleRate(stream) != 48000 ||
            AAudioStream_getFormat(stream) != AAUDIO_FORMAT_PCM_FLOAT ||
            AAudioStream_getSharingMode(stream) != AAUDIO_SHARING_MODE_SHARED ||
            AAudioStream_requestStart(stream) != AAUDIO_OK) {
            AAudioStream_close(stream);
            stream = nullptr;
            return false;
        }
        return true;
    }

    bool healthy() const {
        if (!stream || failed.load()) return false;
        auto state = AAudioStream_getState(stream);
        return state == AAUDIO_STREAM_STATE_STARTING || state == AAUDIO_STREAM_STATE_STARTED;
    }

    int xruns() const { return stream ? AAudioStream_getXRunCount(stream) : -1; }

    bool stop() {
        if (!stream) return true;
        bool ok = AAudioStream_requestStop(stream) == AAUDIO_OK;
        auto state = AAudioStream_getState(stream);
        if (ok && state == AAUDIO_STREAM_STATE_STOPPING)
            ok = AAudioStream_waitForStateChange(stream, AAUDIO_STREAM_STATE_STOPPING,
                                                 &state, 1000000000) == AAUDIO_OK;
        // Always close, even on disconnect or timeout.
        auto result = AAudioStream_close(stream);
        stream = nullptr;
        return ok && state == AAUDIO_STREAM_STATE_STOPPED && result == AAUDIO_OK && !failed.load();
    }
};
