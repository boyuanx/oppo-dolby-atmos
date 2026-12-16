#pragma once

// Common transport for offline effect tests. The caller provides a block large enough for both sides.
constexpr uint32_t dataReady = 1u << 11; // kEventFlagDataMqNotEmpty, V3
using Clock = std::chrono::steady_clock;

static bool ok(const ndk::ScopedAStatus& result, const char* step) {
    if (result.isOk()) return true;
    fprintf(stderr, "%s: %s\n", step, result.getDescription().c_str());
    return false;
}

// Synchronized FMQ grantors: read and write byte counters, ring, optional event word.
// Map each separately because different grantors may use different backing fds.
struct Mapping {
    void* base = MAP_FAILED;
    size_t length = 0;
    char* ptr = nullptr;
    ~Mapping() { if (base != MAP_FAILED) munmap(base, length); }

    bool map(const auto& desc, size_t index, size_t minimum) {
        if (index >= desc.grantors.size()) return false;
        const auto& g = desc.grantors[index];
        if (g.fdIndex < 0 || size_t(g.fdIndex) >= desc.handle.fds.size() ||
            g.offset < 0 || g.offset % 4 || g.extent < int64_t(minimum)) return false;
        const size_t offset = g.offset % getpagesize();
        length = offset + g.extent;
        base = mmap(nullptr, length, PROT_READ | PROT_WRITE, MAP_SHARED,
                    desc.handle.fds[g.fdIndex].get(), g.offset - offset);
        if (base == MAP_FAILED) return false;
        ptr = static_cast<char*>(base) + offset;
        return true;
    }
};

template<class T>
struct Queue {
    Mapping rd, wr, ring;
    size_t capacity = 0;

    bool bind(const auto& desc, size_t count) {
        if (desc.quantum != sizeof(T) || !rd.map(desc, 0, 8) || !wr.map(desc, 1, 8) ||
            !ring.map(desc, 2, count * sizeof(T))) return false;
        capacity = desc.grantors[2].extent;
        return capacity % sizeof(T) == 0 && desc.grantors[0].offset % 8 == 0 &&
               desc.grantors[1].offset % 8 == 0;
    }

    bool transfer(T* data, size_t count, bool write, Clock::time_point deadline) {
        auto r = reinterpret_cast<uint64_t*>(rd.ptr);
        auto w = reinterpret_cast<uint64_t*>(wr.ptr);
        const size_t bytes = count * sizeof(T);
        do {
            uint64_t readPos = __atomic_load_n(r, __ATOMIC_ACQUIRE);
            uint64_t writePos = __atomic_load_n(w, __ATOMIC_ACQUIRE);
            uint64_t used = writePos - readPos;
            if (used > capacity) return false;
            if ((write ? capacity - used : used) >= bytes) {
                const uint64_t pos = write ? writePos : readPos;
                const size_t offset = pos % capacity;
                const size_t first = std::min(bytes, capacity - offset);
                auto copy = [&](char* buffer, size_t start, size_t n) {
                    char* local = reinterpret_cast<char*>(data) + start;
                    if (write) memcpy(buffer, local, n);
                    else memcpy(local, buffer, n);
                };
                copy(ring.ptr + offset, 0, first);
                copy(ring.ptr, first, bytes - first);
                __atomic_store_n(write ? w : r, pos + bytes, __ATOMIC_RELEASE);
                return true;
            }
            usleep(200);
        } while (Clock::now() < deadline);
        return false;
    }
};

struct Stream {
    Queue<float> input, output;
    Queue<IEffect::Status> status;
    Mapping event;

    int count = samples, produced = samples;
    bool bind(const IEffect::OpenEffectReturn& mq, int size = samples, int outSize = 0) {
        count = size;
        produced = outSize ? outSize : count;
        if (!input.bind(mq.inputDataMQ, count) || !output.bind(mq.outputDataMQ, produced) ||
            !status.bind(mq.statusMQ, 1) || !event.map(mq.statusMQ, 3, 4)) {
            fprintf(stderr, "Invalid FMQ layout\n");
            return false;
        }
        return true;
    }

    bool process(float* block, int n) {
        auto word = reinterpret_cast<uint32_t*>(event.ptr);
        auto deadline = Clock::now() + std::chrono::seconds(1);
        if (!input.transfer(block, count, true, deadline)) {
            fprintf(stderr, "Input FMQ stalled\n");
            return false;
        }
        __atomic_fetch_or(word, dataReady, __ATOMIC_RELEASE);
        syscall(SYS_futex, word, FUTEX_WAKE, 1, nullptr, nullptr, 0);
        IEffect::Status result{};
        if (!status.transfer(&result, 1, false, deadline) || result.status != 0 ||
            result.fmqConsumed != count || result.fmqProduced != produced ||
            !output.transfer(block, produced, false, deadline)) {
            fprintf(stderr, "FMQ error block=%d status=%d consumed=%d produced=%d\n",
                    n, result.status, result.fmqConsumed, result.fmqProduced);
            return false;
        }
        return true;
    }
};
