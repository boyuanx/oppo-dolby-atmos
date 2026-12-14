// Emulator audio experiment only. Report absence of the optional DMS service.
// This does not implement DMS, effects, device tuning, or a successful connection.
#include <memory>
#ifdef DMS_LAB_TRACE
#include <unistd.h>
#endif

namespace dolby {
class DmsHal {
public:
    __attribute__((visibility("default"))) static std::shared_ptr<DmsHal> create();
};

std::shared_ptr<DmsHal> DmsHal::create() {
#ifdef DMS_LAB_TRACE
    constexpr char marker[] = "DMS lab: service unavailable\n";
    (void)write(STDERR_FILENO, marker, sizeof(marker) - 1);
#endif
    return {};
}
}  // namespace dolby
