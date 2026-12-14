#pragma once
// Exercise fixed 48 kHz, six-block E-AC-3 syncframes. One work item per frame.
#include <condition_variable>
#include <mutex>
#include <cstring>
#include <chrono>
#include <cstdlib>

namespace android {
c2_status_t GetCodec2BlockPool(C2BlockPool::local_id_t, std::shared_ptr<const C2Component>,
                               std::shared_ptr<C2BlockPool>*);
}

struct Receiver final : C2Component::Listener {
    std::mutex lock;
    std::condition_variable changed;
    unsigned done = 0;
    size_t bytes = 0;
    bool eos = false;
    bool failed = false;
    FILE *sink;
    explicit Receiver(FILE *file) : sink(file) {}

    void onWorkDone_nb(std::weak_ptr<C2Component>,
                       std::list<std::unique_ptr<C2Work>> items) override {
        std::lock_guard<std::mutex> guard(lock);
        for (auto &work : items) {
            ++done;
            if (work->result || !work->workletsProcessed || work->worklets.empty()) {
                printf("work error=%d processed=%u\n", work->result, work->workletsProcessed);
                failed = true;
                continue;
            }
            auto &output = work->worklets.front()->output;
            bool end = output.flags & C2FrameData::FLAG_END_OF_STREAM;
            eos |= end;
            size_t before = bytes;
            for (auto &buffer : output.buffers) {
                if (!buffer) continue;
                auto data = buffer->data();
                for (auto &block : data.linearBlocks()) {
                    auto view = block.map().get();
                    if (view.error() || fwrite(view.data(), 1, view.capacity(), sink) != view.capacity()) {
                        failed = true;
                        break;
                    }
                    bytes += view.capacity();
                }
            }
            if (done <= 4 || end)
                printf("callback=%u bytes=%zu eos=%d\n", done, bytes - before, end);
        }
        changed.notify_all();
    }
    void onTripped_nb(std::weak_ptr<C2Component>,
                      std::vector<std::shared_ptr<C2SettingResult>> results) override {
        printf("tripped=%zu\n", results.size());
        onError_nb({}, C2_BAD_VALUE);
    }
    void onError_nb(std::weak_ptr<C2Component>, uint32_t code) override {
        std::lock_guard<std::mutex> guard(lock);
        printf("listener error=%u\n", code);
        failed = true;
        changed.notify_all();
    }
};
