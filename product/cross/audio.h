#pragma once
#include <aidl/android/hardware/media/c2/BnComponentListener.h>
#include <aidl/android/hardware/media/c2/IComponent.h>
#include <codec2/common/BufferPoolSender.h>
#include <aidl/android/hardware/media/c2/WorkBundle.h>
#include "../../runtime/receiver.h"

// Signatures from Android 16 codec2/aidl/BufferTypes.h. Basic linear blocks
// are transferred as native handles, without a pool sender.
namespace aidl::android::hardware::media::c2::utils {
struct BufferPoolTypes;
bool ToAidl(WorkBundle*, const std::list<std::unique_ptr<C2Work>>&,
            ::android::BufferPoolSender<BufferPoolTypes>*);
bool FromAidl(std::list<std::unique_ptr<C2Work>>*, const WorkBundle&);
}


struct Listener final : hal::BnComponentListener {
    using Result = ndk::ScopedAStatus;
    std::unique_ptr<FILE, decltype(&fclose)> file{fopen("returned.pcm","wb"), fclose};
    Receiver receiver{file.get()};
    Result onError(const hal::Status& s, int32_t code) override {
        printf("listener_error=%d code=%d\n", s.status, code);
        receiver.onError_nb({}, C2_BAD_VALUE);
        return Result::ok();
    }
    Result onTripped(const std::vector<hal::SettingResult>&) override {
        receiver.onError_nb({}, C2_BAD_VALUE);
        return Result::ok();
    }
    Result onWorkDone(const hal::WorkBundle& bundle) override {
        std::list<std::unique_ptr<C2Work>> works;
        if (!hal::utils::FromAidl(&works, bundle)) receiver.onError_nb({}, C2_BAD_VALUE);
        else receiver.onWorkDone_nb({}, std::move(works));
        return Result::ok();
    }
    Result onFramesRendered(const std::vector<RenderedFrame>&) override { return Result::ok(); }
    Result onInputBuffersReleased(const std::vector<InputBuffer>&) override { return Result::ok(); }
};

static bool configure(const std::shared_ptr<hal::IComponent>& component) {
    std::shared_ptr<hal::IComponentInterface> intf;
    std::shared_ptr<hal::IConfigurable> config;
    if (!component->getInterface(&intf).isOk() || !intf ||
            !intf->getConfigurable(&config).isOk() || !config) return false;
    C2StreamSampleRateInfo::output rate(0u,48000u);
    C2StreamChannelCountInfo::output channels(0u,2u);
    hal::Params params;
    hal::IConfigurable::ConfigResult out;
    if (!hal::utils::CreateParamsBlob(&params,std::vector<C2Param*>{&rate,&channels})
            || !config->config(params,true,&out).isOk()) return false;
    printf("config=%d failures=%zu\n",out.status.status,out.failures.size());
    return out.status.status == C2_OK && out.failures.empty();
}

static int transfer(const std::shared_ptr<hal::IComponent>& component, Receiver& receiver) {
    std::unique_ptr<FILE,decltype(&fclose)> input(fopen("fixture.ec3","rb"),fclose);
    if (!input || fseek(input.get(),0,SEEK_END)) return 40;
    long bytes = ftell(input.get());
    if (bytes != 256000 && bytes != 6044160) return 41;
    rewind(input.get());
    std::shared_ptr<C2BlockPool> pool;
    if (android::GetCodec2BlockPool(C2BlockPool::BASIC_LINEAR,nullptr,&pool) || !pool) return 42;
    constexpr unsigned size = 2560;
    unsigned count = bytes/size;
    for (unsigned i=0; i<count; ++i) {
        std::shared_ptr<C2LinearBlock> block;
        if (pool->fetchLinearBlock(size,{C2MemoryUsage::CPU_READ,C2MemoryUsage::CPU_WRITE},&block)
                || !block) return 43;
        {
            auto view = block->map().get();
            if (view.error() || view.capacity()<size || fread(view.data(),1,size,input.get())!=size
                    || view.data()[0]!=0x0b || view.data()[1]!=0x77) return 44;
        }
        auto work = std::make_unique<C2Work>();
        work->input.ordinal.frameIndex = i;
        work->input.ordinal.timestamp = i*32000ULL;
        if (i+1==count) work->input.flags = C2FrameData::FLAG_END_OF_STREAM;
        work->input.buffers.push_back(C2Buffer::CreateLinearBuffer(block->share(0,size,C2Fence())));
        work->worklets.push_back(std::make_unique<C2Worklet>());
        std::list<std::unique_ptr<C2Work>> queue;
        queue.push_back(std::move(work));
        hal::WorkBundle bundle;
        if (!hal::utils::ToAidl(&bundle,queue,nullptr)) return 45;
        auto result = component->queue(bundle);
        if (!result.isOk()) { printf("queue=%s\n", result.getDescription().c_str()); return 46; }
        std::unique_lock<std::mutex> guard(receiver.lock);
        if (!receiver.changed.wait_for(guard,std::chrono::seconds(4),
            [&]{ return receiver.done > i || receiver.failed; })) return 47;
        if (receiver.failed || receiver.done != i+1 || receiver.eos != (i+1==count)) return 48;
    }
    std::lock_guard<std::mutex> guard(receiver.lock);
    printf("packets=%u callbacks=%u eos=%d bytes=%zu\n",count,receiver.done,receiver.eos,receiver.bytes);
    return fflush(receiver.sink) || !receiver.bytes ? 49 : 0;
}

static int lifecycle(const std::shared_ptr<hal::IComponentStore>& client, const std::string& name) {
    auto listener = ndk::SharedRefBase::make<Listener>();
    std::shared_ptr<hal::utils::IClientManager> pool;
    auto result = client->getPoolClientManager(&pool);
    printf("pool=%s present=%d\n",result.getDescription().c_str(), !!pool);
    if (!result.isOk() || !pool) return 30;
    std::shared_ptr<hal::IComponent> component;
    result = client->createComponent(name, listener, pool, &component);
    printf("create=%s present=%d\n", result.getDescription().c_str(), !!component);
    if (!result.isOk() || !component) return 31;
    if (!listener->file || !configure(component)) { component->release(); return 33; }
    auto started = component->start();
    printf("start=%s remote=%d\n",started.getDescription().c_str(), component->isRemote());
    int code = started.isOk() && component->isRemote() ? transfer(component,listener->receiver) : 34;
    printf("transfer=%d\n",code);
    auto stopped = component->stop();
    auto released = component->release();
    printf("stop=%s release=%s\n", stopped.getDescription().c_str(), released.getDescription().c_str());
    return started.isOk() && stopped.isOk() && released.isOk() ? code : 32;
}
