#pragma once

static int expectedFrames(int delay) {
    return ((144000 + delay + 479) / 480) * 480;
}

// Record the vendor effect's own offline output before opening a live endpoint.
static bool vendorExpected(int nc, int profile, std::vector<float>& expected) {
    Session session;
    auto e = session.connect("vendor");
    if (!e || !e->isRemote()) return false;
    IEffect::OpenEffectReturn mq;
    Stream stream;
    if (!ok(e->open(48000, nc, &mq), "expected open") || !ok(e->setEnabled(true), "expected level") ||
        !ok(e->setProfile(profile), "expected profile") ||
        !stream.bind(mq, 480*nc, 960) || !ok(e->start(), "expected start")) return false;
    expected.resize(expectedFrames(vendorDelay)*2);
    std::array<float, 480 * 12> input{};
    for (int t = 0; t < expectedFrames(vendorDelay); t += 480) {
        for (int i = 0; i < 480; ++i)
            for (int ch = 0; ch < nc; ++ch)
                input[i*nc+ch] = syntheticSample(t+i, ch);
        if (!stream.process(input.data(), t/480)) return false;
        std::copy_n(input.data(), 960, expected.data()+t*2);
    }
    if (!ok(e->stop(), "expected stop") || !ok(e->close(), "expected close")) return false;
    e.reset();
    return session.finish();
}
