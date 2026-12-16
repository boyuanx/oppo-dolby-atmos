// Synthetic PCM only. No mixer or playback endpoint.
#include <aidl/android/hardware/audio/effect/IEffect.h>
#include <aidl/local/audio/ISpatializer.h>
#include <algorithm>
#include <chrono>
#include <cmath>
#include <cstdio>
#include <cstring>
#include <linux/futex.h>
#include <sys/mman.h>
#include <sys/syscall.h>
#include <unistd.h>

using namespace aidl::android::hardware::audio::effect;
using namespace aidl::android::media::audio::common;
constexpr int frames = 480, samples = frames * 12;
#include "../offline_fmq.h"
#include "../dap/fixture.h"
using aidl::local::audio::ISpatializer;
#include "session.h"

static bool verify(Stream& stream, int nc, ISpatializer& e) {
    float block[samples]{};
    if (nc == 2) {
        for (int i = 0; i < frames*2; ++i) block[i] = (i % 33 - 16) / 32.f;
        if (!stream.process(block, 0)) return false;
        for (int i = 0; i < frames*2; ++i)
            if (block[i] != (i % 33 - 16) / 32.f) return false;
        puts("stereo exact");
        return true;
    }
    for (int ch = 0; ch < 12; ++ch) {
        std::fill_n(block, samples, 0.f);
        block[ch] = 1.f;
        if (!stream.process(block, ch)) return false;
        float left = 0, right = 0;
        for (int i = 0; i < frames; ++i) {
            left += std::abs(block[2*i]);
            right += std::abs(block[2*i+1]);
        }
        if (!(left > 0 && right > 0)) return false;
        if (ch == 2 || ch == 3) {
            if (left != right) return false;
        } else if ((ch % 2 == 0) ? left <= right : right <= left) return false;
    }
    if (!ok(e.setEnabled(false), "disable")) return false;
    std::fill_n(block, samples, 0.f);
    block[0] = 1;
    if (!stream.process(block, 12) || block[0] <= 0 || block[1] != 0) return false;
    if (!ok(e.setEnabled(true), "enable")) return false;
    puts("12 impulses and level control passed");
    return true;
}

static bool render(ISpatializer& e, int nc, int profile) {
    IEffect::OpenEffectReturn mq;
    if (profile < 0) {
        if (e.open(44100, nc, &mq).isOk() || e.open(48000, 6, &mq).isOk()) return false;
        puts("invalid config rejected");
    }
    if (!ok(e.open(48000, nc, &mq), "open") || !ok(e.setEnabled(true), "enable")) return false;
    if (profile >= 0 && (!ok(e.setProfile(profile ? 0 : 1), "initial profile") ||
                         !ok(e.setProfile(profile), "profile"))) return false;
    Stream stream;
    if (!stream.bind(mq, frames*nc, frames*2) || !ok(e.start(), "start")) return false;
    if (profile < 0 && (e.start().isOk() || e.close().isOk() || e.setProfile(0).isOk() ||
                        !verify(stream, nc, e))) return false;
    auto raw = fopen("mix.raw", "wb");
    if (!raw) return false;
    auto start = Clock::now();
    bool passed = measure(stream, nc, raw);
    auto elapsed = std::chrono::duration_cast<std::chrono::milliseconds>(Clock::now()-start).count();
    printf("700 blocks elapsed_ms=%lld\n", static_cast<long long>(elapsed));
    return !fclose(raw) && passed && ok(e.stop(), "stop") && ok(e.close(), "close");
}

static bool lifecycle() {
    Session session;
    auto e = session.connect("reference");
    if (!e || e->start().isOk() || e->close().isOk()) return false;
    {
        IEffect::OpenEffectReturn mq;
        Stream stream;
        float invalid[frames * 2] = {NAN};
        if (!e->open(48000, 2, &mq).isOk() || !stream.bind(mq, frames * 2) ||
            !e->start().isOk() || !stream.input.transfer(invalid, frames * 2, true,
                Clock::now() + std::chrono::seconds(1))) return false;
        auto word = reinterpret_cast<uint32_t*>(stream.event.ptr);
        __atomic_fetch_or(word, dataReady, __ATOMIC_RELEASE);
        syscall(SYS_futex, word, FUTEX_WAKE, 1, nullptr, nullptr, 0);
        IEffect::Status status{};
        if (!stream.status.transfer(&status, 1, false, Clock::now() + std::chrono::seconds(1)) ||
            status.status != -EINVAL || status.fmqProduced || e->stop().isOk()) return false;
        puts("nonfinite block rejected");
    }
    for (int nc : {2, 12, 2}) {
        if (!render(*e, nc, -1)) return false;
    }
    puts("reopened 2/12/2");
    IEffect::OpenEffectReturn queues;
    if (!e->open(48000, 12, &queues).isOk() || !e->start().isOk()) return false;
    session.releaseWorker();
    std::string name;
    for (int attempt = 0; attempt < 100; ++attempt) {
        usleep(10000);
        if (!e->getName(&name).isOk()) {
            e.reset();
            if (!session.finish()) return false;
            puts("worker disconnect detected");
            return true;
        }
    }
    return false;
}

static bool profiles() {
    Session session;
    auto e = session.connect("reference");
    if (!e || !e->isRemote()) return false;
    for (int nc : {2, 12}) {
        for (int p = 0; p < 4; ++p) {
            IEffect::OpenEffectReturn mq;
            Stream stream;
            if (!e->open(48000,nc,&mq).isOk() || !e->setEnabled(true).isOk() ||
                e->setProfile(-1).isOk() || e->setProfile(4).isOk() || !e->setProfile(p).isOk() ||
                !stream.bind(mq, frames*nc, frames*2) || !e->start().isOk() ||
                e->setProfile((p+1)%4).isOk() || e->setEnabled(false).isOk()) return false;
            char path[48];
            snprintf(path,sizeof(path),"profile-%d-%d.raw",nc,p);
            FILE* out = fopen(path,"wb");
            if (!out) return false;
            bool valid = measure(stream,nc,out);
            if (fclose(out) || !valid || !e->stop().isOk() || !e->close().isOk()) return false;
            printf("profile=%d channels=%d complete\n",p,nc);
        }
    }
    e.reset();
    return session.finish();
}

int main(int argc, char** argv) {
    setbuf(stdout, nullptr);
    if (argc == 2 && !strcmp(argv[1], "profiles")) return profiles() ? 0 : 7;
    if (argc == 2 && !strcmp(argv[1], "lifecycle")) return lifecycle() ? 0 : 6;
    if (argc != 3 || (strcmp(argv[1], "reference") &&
        (strlen(argv[1]) != 1 || *argv[1] < '0' || *argv[1] > '3'))) return 2;
    int nc = !strcmp(argv[2], "stereo") ? 2 : !strcmp(argv[2], "multichannel") ? 12 : 0;
    if (!nc) return 2;
    int profile = !strcmp(argv[1], "reference") ? -1 : *argv[1]-'0';
    Session session;
    auto e = session.connect(profile < 0 ? "reference" : "vendor");
    std::string name;
    if (!e || !e->isRemote() || !ok(e->getName(&name), "descriptor")) return 3;
    printf("client_pid=%d remote=1 name=%s\n", getpid(), name.c_str());
    if (!render(*e, nc, profile)) return 4;
    e.reset();
    if (!session.finish()) return 5;
    puts("complete");
    return 0;
}
