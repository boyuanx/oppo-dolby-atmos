#pragma once
#ifdef __ANDROID__
#include <sys/prctl.h>
#include <sys/resource.h>
#endif

namespace studio {
// android::PRIORITY_URGENT_AUDIO and PRIORITY_NORMAL from system/thread_defs.h.
constexpr int kUrgentAudio = -19, kNormal = 0;

// Call first on a new thread, which otherwise keeps its creator's priority.
// Best effort. Host tests keep the default priority and name.
inline void enterThread([[maybe_unused]] const char* name, [[maybe_unused]] int priority) {
#ifdef __ANDROID__
    prctl(PR_SET_NAME, name, 0, 0, 0);
    setpriority(PRIO_PROCESS, 0, priority);
#endif
}
}
