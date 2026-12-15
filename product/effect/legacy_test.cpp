#include "legacy.cpp"
#include <cassert>
#include <cstdio>
#include <vector>
#include <cmath>
int main() {
    effect_handle_t h = nullptr;
    auto& lib = AELI;
    auto id = descriptor.uuid;
    effect_descriptor_t desc;
    assert(lib.get_descriptor(&id,&desc) == 0);
    assert(lib.get_descriptor(&desc.type,&desc) != 0);
    assert((desc.flags & EFFECT_FLAG_VOLUME_MASK)==EFFECT_FLAG_VOLUME_NONE);
    assert(lib.create_effect(&id,0,0,&h) != 0);
    assert(lib.create_effect(&id,7,0,&h) == 0);
    auto command = [&](uint32_t cmd, void* data=nullptr,uint32_t size=0) {
        uint32_t bytes = 4;
        int32_t result=0;
        int status=(*h)->command(h,cmd,size,data,&bytes,&result);
        return status?status:result;
    };
    assert(command(EFFECT_CMD_INIT)==0);
    assert(command(EFFECT_CMD_ENABLE)!=0);
    effect_config_t c{};
    c.inputCfg.format=c.outputCfg.format=AUDIO_FORMAT_PCM_FLOAT;
    c.inputCfg.channels=c.outputCfg.channels=0x2d63f;
    c.inputCfg.samplingRate=c.outputCfg.samplingRate=48000;
    c.inputCfg.accessMode=EFFECT_BUFFER_ACCESS_READ;
    c.outputCfg.accessMode=EFFECT_BUFFER_ACCESS_WRITE;
    c.inputCfg.mask=c.outputCfg.mask=EFFECT_CONFIG_ALL;
    assert(command(EFFECT_CMD_SET_CONFIG,&c,sizeof(c))==0);
    assert(command(EFFECT_CMD_ENABLE)==0);
    int32_t mute[7]{0,4,12,2,11,-1000,1};
    int32_t band[10]{0,4,24,1,3,30,1000,1000,-1200,0};
    assert(command(EFFECT_CMD_SET_PARAM,mute,sizeof(mute))==0);
    assert(command(EFFECT_CMD_SET_PARAM,band,sizeof(band))==0);
    for (int i=0; i<40; ++i) assert(command(EFFECT_CMD_SET_PARAM,band,i)!=0);
    mute[4]=12; assert(command(EFFECT_CMD_SET_PARAM,mute,sizeof(mute))!=0);
    band[5]=31; assert(command(EFFECT_CMD_SET_PARAM,band,sizeof(band))!=0);
    auto render = [&](bool accumulate) {
        std::vector<float> x(12001*12),y(x.size(),.25);
        for(size_t i=0;i<x.size();i++) x[i]=.125*std::sin(2*M_PI*(i/12)/48);
        audio_buffer_t in{},out{};
        in.f32=x.data();out.f32=y.data();in.frameCount=out.frameCount=12001;
        assert((*h)->process(h,&in,&out)==0);
        for(size_t i=6000*12;i<x.size();i++) {
            double factor = i%12==11?0:i%12==3?pow(10.,-12./20.):1;
            assert(std::abs(y[i]-(accumulate?.25:0)-x[i]*factor)<1e-6);
        }
    };
    render(false);
    c.outputCfg.accessMode=EFFECT_BUFFER_ACCESS_ACCUMULATE;
    assert(command(EFFECT_CMD_SET_CONFIG,&c,sizeof(c))==0);
    assert(command(EFFECT_CMD_RESET)==0);
    render(true);
    int32_t p[4]{0,4,16,3}, reply[8]{};
    uint32_t n=sizeof(reply);
    assert((*h)->command(h,EFFECT_CMD_GET_PARAM,sizeof(p),p,&n,reply)==0);
    assert(n==32 && reply[4]==48000 && reply[5]==0x2d63f && reply[6]==1 && reply[7]==2);
    c.inputCfg.channels=c.outputCfg.channels=AUDIO_CHANNEL_OUT_STEREO;
    assert(command(EFFECT_CMD_SET_CONFIG,&c,sizeof(c))!=0);
    assert(command(EFFECT_CMD_DISABLE)==0);
    assert(lib.release_effect(h)==0);
    puts("PASS legacy type/implementation, config, malformed requests, 12ch -12dB & mute, accumulate, get, reset, release");
}
