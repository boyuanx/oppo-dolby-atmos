#pragma once
#include <binder_rpc_unstable.hpp>
#include <fcntl.h>
#include <signal.h>
#include <sys/wait.h>
#include <unistd.h>

// For a single-threaded launcher. No socket path, public port or system registry.
class Session {
    pid_t child = -1;
    int lifetime = -1;
    ARpcSession* rpc = nullptr;

  public:
    Session() = default;
    Session(const Session&) = delete;
    Session& operator=(const Session&) = delete;
    ~Session() { finish(); }

    std::shared_ptr<ISpatializer> connect(const char* backend) {
        if (child != -1) return {};
        int pair[2], stop[2];
        if (socketpair(AF_UNIX, SOCK_STREAM | SOCK_CLOEXEC, 0, pair)) return {};
        if (pipe2(stop, O_CLOEXEC)) {
            close(pair[0]);
            close(pair[1]);
            return {};
        }
        child = fork();
        if (!child) {
            // Duplicate first to avoid collisions with the destination descriptors.
            int channel = fcntl(pair[1], F_DUPFD_CLOEXEC, 5);
            int lease = fcntl(stop[0], F_DUPFD_CLOEXEC, 5);
            if (channel < 0 || lease < 0 || dup2(channel, 3) < 0 || dup2(lease, 4) < 0) _exit(126);
            execl("./spatial-service", "spatial-service", backend, nullptr);
            _exit(127);
        }
        close(pair[1]);
        close(stop[0]);
        if (child < 0) {
            close(stop[1]);
            close(pair[0]);
            return {};
        }
        lifetime = stop[1];
        rpc = ARpcSession_new();
        if (!rpc) {
            close(pair[0]);
            return {};
        }
        ARpcSession_setFileDescriptorTransportMode(rpc, ARpcSession_FileDescriptorTransportMode::Unix);
        ARpcSession_setMaxIncomingThreads(rpc, 2);
        ndk::SpAIBinder binder(ARpcSession_setupUnixDomainBootstrapClient(rpc, pair[0]));
        close(pair[0]);
        if (!binder.get() || !AIBinder_isRemote(binder.get())) return {};
        return ISpatializer::fromBinder(binder);
    }

    // Releasing the lease also happens automatically if the client dies.
    void releaseWorker() {
        if (lifetime >= 0) close(lifetime);
        lifetime = -1;
    }

    bool finish() {
        if (child <= 0) return true;
        if (rpc) ARpcSession_free(rpc);
        rpc = nullptr;
        releaseWorker();
        int status = 0;
        pid_t pid = child;
        child = -1;
        for (int i = 0; i < 200; ++i) {
            auto result = waitpid(pid, &status, WNOHANG);
            if (result == pid) return WIFEXITED(status) && WEXITSTATUS(status) == 0;
            if (result < 0 && errno != EINTR) return false;
            usleep(10000);
        }
        kill(pid, SIGKILL);
        while (waitpid(pid, &status, 0) < 0 && errno == EINTR) {}
        return false;
    }
};
