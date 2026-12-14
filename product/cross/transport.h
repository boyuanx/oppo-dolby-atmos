#pragma once
#include <binder_rpc_unstable.hpp>
#include <sys/wait.h>
#include <unistd.h>

// Isolated test endpoints only, no listening port or system registration.
static constexpr auto transport = ARpcSession_FileDescriptorTransportMode::Unix;
static int serve(int socket, int shutdownFd) {
    printf("server_pid=%d\n", getpid());
    auto adapter = makeAdapter();
    if (!adapter) return 20;
    auto binder = adapter->asBinder();
    ARpcServer* server = ARpcServer_newUnixDomainBootstrap(binder.get(), socket);
    if (!server) return 21;
    ARpcServer_setSupportedFileDescriptorTransportModes(server, &transport, 1);
    ARpcServer_setMaxThreads(server, 4);
    ARpcServer_start(server);
    char stop;
    while (read(shutdownFd, &stop, 1) == -1 && errno == EINTR) {}
    ARpcServer_free(server);
    return 0;
}

static int runPair() {
    int sockets[2], shutdown[2];
    if (socketpair(AF_UNIX, SOCK_STREAM | SOCK_CLOEXEC, 0, sockets) || pipe(shutdown)) return 22;
    pid_t child = fork();
    if (child < 0) return 23;
    if (!child) {
        close(sockets[0]);
        close(shutdown[1]);
        _exit(serve(sockets[1], shutdown[0]));
    }
    close(sockets[1]);
    close(shutdown[0]);
    printf("client_pid=%d\n", getpid());
    ARpcSession* session = ARpcSession_new();
    ARpcSession_setMaxIncomingThreads(session, 2);
    ARpcSession_setFileDescriptorTransportMode(session, transport);
    int result = 24;
    {
        ndk::SpAIBinder remote(ARpcSession_setupUnixDomainBootstrapClient(session, sockets[0]));
        if (remote.get() && AIBinder_isRemote(remote.get())) result = exercise(remote, true);
    }
    ARpcSession_free(session);
    close(shutdown[1]);
    int status = 0;
    if (waitpid(child, &status, 0) != child || !WIFEXITED(status) || WEXITSTATUS(status)) return 25;
    return result;
}
