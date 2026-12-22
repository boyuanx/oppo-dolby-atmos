#include "live_eq.h"
#include <cassert>
#include <thread>

using studio::LiveEq;
using studio::ChannelMeter;

struct Renderer {
    unsigned count = 20;
    int gain = -96;
    unsigned first = 47;
    unsigned calls = 0;
    bool stereo = false, decoder = true;
};

static void get(void* state, unsigned* count, unsigned* hz, int* gain, int* levels) {
    auto& renderer = *static_cast<Renderer*>(state);
    ++renderer.calls;
    *count = renderer.count;
    assert(!levels);
    if (!hz) return;
    assert(*count == 20 && gain);
    unsigned centers[] = {renderer.first,141,234,328,469,656,844,1031,1313,1688,
            2250,3000,3750,4688,5813,7125,9000,11250,13875,19688};
    std::copy_n(centers, 20, hz);
    std::fill_n(gain, 20, renderer.gain);
}

int main() {
    uint32_t h[] = {0, 4, 72, LiveEq::kKey};
    assert(LiveEq::request(h, sizeof(h)) == LiveEq::kKey);
    assert(!LiveEq::request(h, 15));
    h[2] = 28;
    assert(!LiveEq::request(h, sizeof(h)));
    h[3] = ChannelMeter::kParamKey;
    assert(ChannelMeter::parseRequest(h, sizeof(h)) && !LiveEq::request(h, sizeof(h)));

    LiveEq a, b;
    Renderer first, second{20, 576};
    ChannelMeter meter;
    float frame[12]{1};
    meter.push(frame, 1);
    std::vector<uint8_t> bytes;
    auto sample = [&](LiveEq& eq, bool valid, int expected = 0) {
        eq.reply(LiveEq::kGainsOnly, meter, bytes, get);
        assert(bytes.size() == 88);
        assert(LiveEq::request(bytes.data(), bytes.size()) == LiveEq::kGainsOnly);
        assert(bytes[16] == 1 && bytes[32] == 0 && bytes[44] == valid);
        for (int i = 0; i < 20; ++i) {
            int16_t value;
            std::memcpy(&value, bytes.data() + 48 + 2*i, 2);
            assert(value == expected);
        }
    };
    {
        LiveEq::Scope outer(a);
        std::thread unrelated([&] { LiveEq::initialized(&second); });
        unrelated.join();
        sample(a, false);
        {
            LiveEq::Scope inner(b);
            LiveEq::initialized(&second);
        }
        LiveEq::initialized(&first);
    }
    sample(a, true, -96);
    sample(b, true, 576);
    auto setMode = [](void* state, int mode, int channels, void* matrix) {
        assert(mode == 1 && channels == 0 && !matrix);
        static_cast<Renderer*>(state)->stereo = true;
    };
    auto setDecoder = [](void* state, int enabled) {
        auto& r = *static_cast<Renderer*>(state);
        assert(r.stereo && enabled == 0);
        r.decoder = false;
    };
    assert(!b.mobileIeq(setMode, setDecoder));
    {
        LiveEq::Scope stereo(b);
        assert(!a.mobileIeq(setMode, setDecoder));
        assert(!b.mobileIeq(nullptr, setDecoder));
        assert(!b.mobileIeq(setMode, nullptr));
        assert(!second.stereo && second.decoder);
        assert(b.mobileIeq(setMode, setDecoder));
        assert(!first.stereo && first.decoder);
        assert(second.stereo && !second.decoder);
    }
    {
        LiveEq unknown;
        LiveEq::Scope scope(unknown);
        assert(!unknown.mobileIeq(setMode, setDecoder));
        LiveEq::initialized(&first); // aliased with the main renderer
        assert(!unknown.mobileIeq(setMode, setDecoder));
        assert(!first.stereo && first.decoder);
    }
    a.reply(LiveEq::kKey, meter, bytes, nullptr);
    assert(bytes[32] == 255 && bytes[44] == 0 && first.calls == 2);
    a.reply(LiveEq::kKey, meter, bytes, get);
    assert(bytes[32] == 0 && bytes[44] == 1);
    first.count = 21;
    sample(a, false);
    first.count = 20;
    first.first = 48;
    sample(a, false);
    first.first = 47;
    first.gain = 577;
    sample(a, false);
    Renderer replacement{20, -192};
    {
        LiveEq::Scope reopen(a);
        LiveEq::initialized(&replacement);
    }
    LiveEq::retiring(&first);
    sample(a, true, -192);
    LiveEq::retiring(&replacement);
    sample(a, false);
    sample(b, true, 576);
    b.clear();
    sample(b, false);
    LiveEq::Scope closed(b);
    assert(!b.mobileIeq(setMode, setDecoder));
}
