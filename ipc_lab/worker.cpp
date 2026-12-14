// Single-use lab worker. Bind loopback only and accept only the exact fixture.
// Reuse the verified Codec2 store and decoder path in the existing test executable.
#include <arpa/inet.h>
#include <cstdio>
#include <cstdlib>
#include <cstring>
#include <sys/socket.h>
#include <unistd.h>
#include <vector>

int run_store(const char *, FILE *, FILE *);

int main(int argc, char **argv) {
    if (argc != 3 || (strcmp(argv[1], "--store3") && strcmp(argv[1], "--store4"))) return 64;
    setbuf(stdout, nullptr);
    FILE *expected = fopen(argv[2], "rb");
    if (!expected || fseek(expected, 0, SEEK_END)) return 1;
    long length = ftell(expected);
    if (length < 1 || length > 7 * 1024 * 1024) return 2;
    rewind(expected);
    int server = socket(AF_INET, SOCK_STREAM | SOCK_CLOEXEC, 0);
    sockaddr_in addr{};
    addr.sin_family = AF_INET;
    addr.sin_addr.s_addr = htonl(INADDR_LOOPBACK);
    socklen_t len = sizeof(addr);
    if (server < 0 || bind(server, (sockaddr*)&addr, len) || listen(server, 1)
        || getsockname(server, (sockaddr*)&addr, &len)) return 3;
    printf("port=%d\n", ntohs(addr.sin_port));
    int client = accept(server, nullptr, nullptr);
    close(server);
    if (client < 0) return 4;
    std::vector<unsigned char> input(length);
    if (recv(client, input.data(), length, MSG_WAITALL) != length) return 5;
    unsigned char buf[65536];
    if (recv(client, buf, 1, 0) != 0) return 6;
    for (long off = 0; off < length;) {
        size_t n = fread(buf, 1, sizeof(buf), expected);
        if (!n || n > static_cast<size_t>(length - off) || memcmp(buf, input.data()+off, n)) return 7;
        off += n;
    }
    fclose(expected);
    FILE *source = fmemopen(input.data(), input.size(), "rb");
    char *pcm = nullptr;
    size_t bytes = 0;
    FILE *sink = open_memstream(&pcm, &bytes);
    if (!source || !sink) return 8;
    int result = run_store(argv[1], source, sink);
    fclose(source);
    fclose(sink);
    if (result || !bytes || bytes > 16*1024*1024) return 9;
    FILE *response = fdopen(client, "wb");
    uint32_t header[] = {htonl(getpid()), htonl(static_cast<uint32_t>(bytes))};
    if (!response || fwrite(header, 1, sizeof(header), response) != sizeof(header)
        || fwrite(pcm, 1, bytes, response) != bytes || fclose(response)) return 10;
    free(pcm);
    printf("delivered=%zu\n", bytes);
    return 0;
}
