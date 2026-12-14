// Android 17 lab only. See android-17.0.0_r1 codec2/hidl/client.h lines 376-412.
namespace android {
c2_status_t GetCodec2BlockPool(C2BlockPool::local_id_t, std::shared_ptr<const C2Component>,
                               std::shared_ptr<C2BlockPool>*);
struct Codec2Client::Listener {
    using Ref = const std::weak_ptr<Component>&;
    virtual void onWorkDone(Ref, std::list<std::unique_ptr<C2Work>>&) = 0;
    virtual void onTripped(Ref, const std::vector<std::shared_ptr<C2SettingResult>>&) = 0;
    virtual void onError(Ref, uint32_t) = 0;
    virtual void onDeath(Ref) = 0;
    virtual void onInputBufferDone(uint64_t, size_t) = 0;
    virtual void onFrameRendered(uint64_t, int32_t, int64_t) = 0;
    virtual ~Listener() = default;
};
}
struct RemoteSink final : android::Codec2Client::Listener {
    std::mutex lock;
    std::condition_variable changed;
    bool failed = false, eos = false;
    size_t bytes = 0, nonzero = 0, completed = 0;
    std::vector<uint8_t> pcm;
    void onWorkDone(Ref, std::list<std::unique_ptr<C2Work>>& items) override {
        std::lock_guard<std::mutex> guard(lock);
        for (auto &w : items) {
            if (w->result || !w->workletsProcessed || w->worklets.empty()) {
                printf("bad work=%d\n", w->result);
                failed = true;
                continue;
            }
            auto &out = w->worklets.front()->output;
            eos |= out.flags & C2FrameData::FLAG_END_OF_STREAM;
            ++completed;
            for (auto &b : out.buffers) {
                if (!b) continue;
                auto data = b->data();
                for (auto &block : data.linearBlocks()) {
                    auto view = block.map().get();
                    if (view.error()) { failed = true; break; }
                    if (view.capacity() > 4*1024*1024 - bytes) { failed = true; break; }
                    if (view.capacity()) pcm.insert(pcm.end(), view.data(), view.data()+view.capacity());
                    bytes += view.capacity();
                    for (size_t i = 0; i < view.capacity(); ++i)
                        nonzero += view.data()[i] != 0;
                }
            }
        }
        changed.notify_all();
    }
    void onTripped(Ref c, const std::vector<std::shared_ptr<C2SettingResult>>&) override { onError(c, C2_BAD_VALUE); }
    void onDeath(Ref c) override { onError(c, C2_CORRUPTED); }
    void onError(Ref, uint32_t e) override {
        std::lock_guard<std::mutex> guard(lock);
        printf("remote error=%u\n", e);
        failed = true;
        changed.notify_all();
    }
    void onInputBufferDone(uint64_t, size_t) override {}
    void onFrameRendered(uint64_t, int32_t, int64_t) override {}
};

// Only the two lab fixtures, AAC-LC 48 kHz stereo (ADTS) and raw six-block JOC.
static bool remote(const char *name, const char *path, const char *expectedOwner, const char *reference) {
    bool aac = !expectedOwner;
    using Client = android::Codec2Client;
    std::unique_ptr<FILE,decltype(&fclose)> in(fopen(path, "rb"), fclose);
    if (!in) return false;
    auto sink = std::make_shared<RemoteSink>();
    std::shared_ptr<Client::Component> component;
    std::shared_ptr<Client> owner;
    auto status = Client::CreateComponentByName(name, sink, &component, &owner, 1);
    printf("remote=%s create=%d owner=%s\n", name, status, owner ? owner->getServiceName().c_str() : "-");
    if (status || !component) return false;
    std::shared_ptr<C2BlockPool> pool;
    status = android::GetCodec2BlockPool(C2BlockPool::BASIC_LINEAR, nullptr, &pool);
    if (status || !pool) { component->release(); return false; }
    status = component->start();
    printf("start=%d\n", status);
    if (status) { component->release(); return false; }
    unsigned sent = 0;
    for (; sent < 128; ) {
        uint8_t buf[8192] = {0x11, 0x90};
        size_t size = 2;
        auto w = std::make_unique<C2Work>();
        if (aac && !sent) {
            w->input.flags = C2FrameData::FLAG_CODEC_CONFIG;
        } else {
            size_t header = aac ? 7 : 4;
            if (fread(buf, 1, header, in.get()) != header) break;
            if (aac) {
                if (buf[0] != 0xff || (buf[1] & 0xf7) != 0xf1 || buf[2] != 0x4c || (buf[3] >> 6) != 2) break;
                size = ((buf[3]&3)<<11) + (buf[4]<<3) + (buf[5]>>5);
            } else {
                if (buf[0] != 0x0b || buf[1] != 0x77) break;
                size = 2 * (1 + ((buf[2]&7)<<8) + buf[3]);
            }
            if (size <= header || fread(buf + header, 1, size-header, in.get()) != size-header) break;
            if (aac) { size -= header; memmove(buf, buf+header, size); }
            int next = fgetc(in.get());
            if (next == EOF && feof(in.get())) w->input.flags = C2FrameData::FLAG_END_OF_STREAM;
            else ungetc(next, in.get());
            w->input.ordinal.timestamp = aac ? (sent-1)*1024000ULL/48 : sent*32000ULL;
        }
        w->input.ordinal.frameIndex = sent;
        bool finalPacket = w->input.flags & C2FrameData::FLAG_END_OF_STREAM;
        std::shared_ptr<C2LinearBlock> b;
        status = pool->fetchLinearBlock(size, {C2MemoryUsage::CPU_READ, C2MemoryUsage::CPU_WRITE}, &b);
        if (status || !b) break;
        {
            auto view = b->map().get();
            if (view.error() || view.capacity() < size) break;
            memcpy(view.data(), buf, size);
        }
        w->input.buffers.push_back(C2Buffer::CreateLinearBuffer(b->share(0, size, C2Fence())));
        w->worklets.push_back(std::make_unique<C2Worklet>());
        std::list<std::unique_ptr<C2Work>> q;
        q.push_back(std::move(w));
        status = component->queue(&q);
        if (status) break;
        ++sent;
        std::unique_lock<std::mutex> guard(sink->lock);
        if (!sink->changed.wait_for(guard, std::chrono::seconds(3), [&]{
            return sink->failed || sink->eos || (!finalPacket && sink->completed + 6 >= sent);
        }) || sink->failed || sink->eos) break;
    }
    auto stopped = component->stop();
    auto released = component->release();
    std::lock_guard<std::mutex> guard(sink->lock);
    printf("queue=%d sent=%u callbacks=%zu bytes=%zu nonzero=%zu eos=%d stop=%d release=%d\n",
           status, sent, sink->completed, sink->bytes, sink->nonzero, sink->eos, stopped, released);
    if (aac && sink->bytes == 95*4096) {
        // Ignore the first and last four AAC packets. Count positive zero crossings.
        unsigned rises[2] = {};
        for (size_t i = 4096; i < sink->bytes/4 - 4096; ++i)
            for (size_t c = 0; c < 2; ++c)
                rises[c] += (sink->pcm[4*(i-1)+2*c+1] & 128) && !(sink->pcm[4*i+2*c+1] & 128);
        double scale = 48000.0 / (sink->bytes/4 - 8192);
        double left = rises[0]*scale, right = rises[1]*scale;
        printf("aac left=%.2fHz right=%.2fHz\n", left, right);
        if (left < 995 || left > 999 || right < 658 || right > 662) return false;
    } else if (aac) return false;
    else {
        if (!owner || owner->getServiceName() != expectedOwner || sink->bytes != 600572) return false;
        std::unique_ptr<FILE,decltype(&fclose)> file(fopen(reference, "rb"), fclose);
        std::vector<uint8_t> expected(sink->bytes);
        if (!file || fread(expected.data(), 1, expected.size(), file.get()) != expected.size()
                || fgetc(file.get()) != EOF || ferror(file.get()) || expected != sink->pcm) return false;
        puts("JOC PCM matches short stereo reference");
    }
    return !status && !stopped && !released && !sink->failed && sink->nonzero && sink->eos
            && feof(in.get()) && (aac || sent == 100);
}
