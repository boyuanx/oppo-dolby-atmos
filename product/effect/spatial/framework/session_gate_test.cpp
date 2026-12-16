#include "session_gate.h"
#include <cassert>

int main() {
    roomlab::SessionGate gate;
    auto block = [&](int io, int session) {
        roomlab::publish(io, session);
        return gate.accept(45);
    };
    gate.reset();
    assert(!gate.accept(45));
    assert(!block(45, 17));
    assert(block(45, 17));
    assert(!gate.accept(45)); // No fresh insert.
    assert(!block(45, 17));
    assert(!block(45, 19));
    assert(block(45, 19));
    assert(!block(77, 19));
    assert(!block(45, 19));
    roomlab::publish(45, 19);
    assert(!block(45, 19)); // Two publications.
    assert(!block(45, 19));
    assert(block(45, 19));
    gate.reset();
    assert(!gate.accept(45));
    assert(!block(45, 0));
    assert(!block(65536+45, 19));
    roomlab::stamp.store(65534);
    gate.reset();
    assert(!block(45, 19));
    assert(block(45, 19)); // Sequence wrapped.
}
