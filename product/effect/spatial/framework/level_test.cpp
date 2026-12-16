#include "level.h"
#include <array>
#include <cassert>
#include <limits>

int main() {
    std::array<float, 192> stock{}, result{};
    float last[] = {1.f, -1.f};
    fadeToStock(result.data(), stock.data(), last, 96);
    assert(result == stock);

    stock.fill(.001f);
    fadeToStock(result.data(), stock.data(), last, 96);
    assert(result[0] > 0 && result[1] < 0);
    for (float v : result) assert(std::abs(v) <= .001f);

    // Equal peak, but the worker sustains it longer than stock.
    stock.fill(0);
    stock[0] = .5f;
    result.fill(.5f);
    assert(limitToStock(result.data(), stock.data(), result.size()));
    double energy = 0;
    for (float v : result) energy += double(v)*v;
    assert(energy > .249 && energy <= .250001);

    result.fill(0);
    result[1] = -.125f;
    auto quiet = result;
    assert(limitToStock(result.data(), stock.data(), result.size()));
    assert(result == quiet);
    result[0] = std::numeric_limits<float>::infinity();
    assert(!limitToStock(result.data(), stock.data(), result.size()));

    // The whole window is within budget. Replacing its silent second
    // half with stock would double the permitted energy without splitting.
    for (int split = 1; split < 96; ++split) {
        stock.fill(0);
        result.fill(0);
        stock[split*2] = result[0] = .5f;
        assert(limitToStock(result.data(), stock.data(), result.size()));
        assert(result[0] == .5f);
        limitSplit(result.data(), stock.data(), 96, split);
        assert(result[0] == 0.f);
        stock.swap(result);
        stock[0] = .5f;
        limitSplit(result.data(), stock.data(), 96, split);
        assert(result[split*2] == 0.f);
    }
}
