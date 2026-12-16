#include "session_gate.h"
#ifdef NDEBUG
#error Session gate tests require assertions
#endif
#include <cassert>
#include <thread>
#include <limits>

int main() {
    roomlab::DeviceGate device;
    assert(!device.start()); // No device notification.
    device.select(true, true);
    assert(!device.start()); // Stock-only playback cannot arm a duplicate START.
    device.stop();
    device.select(true, false);
    assert(!device.start()); // Stock rejected the description.
    device.stop();
    device.select(true, true);
    device.select(false, true);
    assert(!device.start()); // Last selection was not eligible.
    device.stop();
    device.select(true, true);
    assert(device.start());
    assert(!device.start()); // A failed START must not leave permission behind.
    device.stop();
    assert(!device.start()); // Reconnect needs a fresh selection.
    device.stop();
    device.select(true, true);
    assert(device.start());

    roomlab::SessionGate gate;
    auto& insert = roomlab::insert;
    float source[12]{0.1f}, mix[12]{0.1f};
    auto block = [&](int io, int session) {
        insert.publish(io, session, source, 12);
        return gate.accept(45, mix, 12);
    };
    gate.reset();
    assert(!gate.accept(45, mix, 12));
    assert(!block(45, 17));
    assert(block(45, 17));
    assert(!gate.accept(45, mix, 12)); // No fresh insert.
    assert(!block(45, 17));
    assert(!block(45, 19));
    assert(block(45, 19));
    assert(!block(77, 19));
    assert(!block(45, 19));
    insert.publish(45, 19, source, 12);
    assert(!block(45, 19)); // Two publications.
    assert(!block(45, 19));
    assert(block(45, 19));
    mix[11] = 0.001f;
    assert(!block(45, 19)); // One added channel.
    assert(gate.different == 1 && !insert.count && insert.data[0] == 0);
    mix[11] = 0;
    assert(!block(45, 19));
    assert(block(45, 19));
    insert.publish(45, 19, source, 12);
    assert(!gate.accept(45, mix, 11));
    assert(!block(45, 0));
    assert(!block(65536+45, 19));
    insert.sequence.store(std::numeric_limits<uint64_t>::max()-1);
    gate.reset();
    assert(!block(45, 19));
    assert(block(45, 19)); // Sequence wrapped.
    insert.publish(45, 19, source, 12);
    insert.retire(45, 19);
    assert(!insert.count && insert.data[0] == 0);
    assert(!gate.accept(45, mix, 12));
    assert(!block(45, 19));
    assert(block(45, 19));
    {
        std::lock_guard lock(insert.mutex);
        std::thread concurrent([&] { assert(!block(45, 19)); });
        concurrent.join();
    }
    assert(!block(45, 19));
    assert(block(45, 19));

    // Concurrent publications must never admit a different input.
    mix[11] = 0.001f;
    std::thread producer([&] {
        for (int i = 0; i < 10000; ++i) insert.publish(45, 19, source, 12);
    });
    for (int i = 0; i < 10000; ++i) assert(!gate.accept(45, mix, 12));
    producer.join();
    insert.retire(45, 19);
    assert(!insert.count);
}
