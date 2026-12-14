#include "receiver.h"

static int decode(std::shared_ptr<C2Component> component, FILE *input, FILE *output) {
    auto receiver = std::make_shared<Receiver>(output);
    auto status = component->setListener_vb(receiver, C2_MAY_BLOCK);
    printf("setListener=%d\n", status);
    if (status != C2_OK) return 10;
    auto intf = component->intf();
    C2StreamSampleRateInfo::output rate(0u, 48000u);
    C2StreamChannelCountInfo::output channels(0u, 2u);
    std::vector<std::unique_ptr<C2SettingResult>> failures;
    status = intf->config_vb({&rate, &channels}, C2_MAY_BLOCK, &failures);
    if (status || !failures.empty()) return 11;
    status = component->start();
    printf("start=%d\n", status);
    if (status != C2_OK) return 12;
    std::shared_ptr<C2BlockPool> pool;
    status = android::GetCodec2BlockPool(C2BlockPool::BASIC_LINEAR, component, &pool);
    printf("pool=%d\n", status);
    if (status != C2_OK || !pool) return 13;
    bool drain = std::getenv("LAB_DRAIN") != nullptr;
    bool separate = std::getenv("LAB_EMPTY_EOS") != nullptr;
    unsigned count = 0;
    while (true) {
        uint8_t frame[4096];
        size_t n = fread(frame, 1, 4, input);
        bool empty = n == 0 && feof(input);
        if (empty && !separate) break;
        auto work = std::make_unique<C2Work>();
        work->input.ordinal.frameIndex = count;
        work->input.ordinal.timestamp = count * 32000ULL;
        if (empty) {
            work->input.flags = C2FrameData::FLAG_END_OF_STREAM;
        } else {
            if (n != 4 || frame[0] != 11 || frame[1] != 119) return 14;
            uint32_t size = 2 * (1 + ((frame[2] & 7) << 8) + frame[3]);
            if (size < 6 || fread(frame + 4, 1, size - 4, input) != size - 4) return 15;
            int lookahead = fgetc(input);
            if (lookahead != EOF) ungetc(lookahead, input);
            else if (!separate && !drain) work->input.flags = C2FrameData::FLAG_END_OF_STREAM;
            std::shared_ptr<C2LinearBlock> block;
            status = pool->fetchLinearBlock(size, {C2MemoryUsage::CPU_READ, C2MemoryUsage::CPU_WRITE}, &block);
            if (status || !block) { printf("fetch=%d\n", status); return 16; }
            {
                auto view = block->map().get();
                if (view.error() || view.capacity() < size) return 17;
                memcpy(view.data(), frame, size);
            }
            work->input.buffers.push_back(C2Buffer::CreateLinearBuffer(block->share(0, size, C2Fence())));
        }
        work->worklets.push_back(std::make_unique<C2Worklet>());
        std::list<std::unique_ptr<C2Work>> queue;
        queue.push_back(std::move(work));
        status = component->queue_nb(&queue);
        if (status) { printf("queue=%d\n", status); return 18; }
        ++count;
        std::unique_lock<std::mutex> guard(receiver->lock);
        if (!receiver->changed.wait_for(guard, std::chrono::seconds(4),
                [&] { return receiver->failed || receiver->done >= count; })) {
            printf("timeout frame=%u\n", count);
            return 19;
        }
        if (receiver->failed) return 20;
        if (empty) break;
    }
    if (drain) {
        status = component->drain_nb(C2Component::DRAIN_COMPONENT_WITH_EOS);
        printf("drain=%d\n", status);
        std::unique_lock<std::mutex> guard(receiver->lock);
        if (!status) receiver->changed.wait_for(guard, std::chrono::seconds(2),
                [&] { return receiver->failed || receiver->eos; });
    }
    std::vector<std::unique_ptr<C2Param>> params;
    C2StreamPcmEncodingInfo::output pcm(0u);
    auto pcmStatus = intf->query_vb({&pcm}, {}, C2_MAY_BLOCK, &params);
    printf("PCM encoding query=%d\n", pcmStatus);
    status = intf->query_vb({&rate, &channels}, {}, C2_MAY_BLOCK, &params);
    printf("final query=%d rate=%u channels=%u encoding=%u\n", status, rate.value, channels.value, pcm.value);
    status = component->stop();
    printf("output_eos=%d separate=%d\n", receiver->eos, separate);
    printf("stop=%d frames=%u bytes=%zu\n", status, count, receiver->bytes);
    return !status && receiver->bytes && receiver->eos && !receiver->failed ? 0 : 21;
}
