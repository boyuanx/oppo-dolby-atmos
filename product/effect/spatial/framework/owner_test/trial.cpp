#include <android/binder_ibinder_jni.h>
#include <chrono>
#include <condition_variable>
#include <mutex>
#include "../owner.h"

namespace {
struct Trial {
    std::mutex mutex;
    StreamOwner<Trial> owner;
    std::condition_variable changed;
    int deaths = 0, stale = 0;
    bool defer = false, waiting = false, timedOut = false;
    void disconnected(const void* lease) {
        std::unique_lock lock(mutex);
        if (defer) {
            waiting = true;
            timedOut = !changed.wait_for(lock, std::chrono::seconds(5), [&] { return !defer; });
            waiting = false;
        }
        if (owner.consume(lease)) ++deaths;
        else ++stale;
    }
};
auto trial = std::make_shared<Trial>();
}

extern "C" JNIEXPORT jboolean JNICALL
Java_local_audio_ownerlab_Trial_attach(JNIEnv* env, jclass, jobject binder) {
    ndk::SpAIBinder token(AIBinder_fromJavaBinder(env, binder));
    std::lock_guard lock(trial->mutex);
    return trial->owner.attach(token, trial);
}

extern "C" JNIEXPORT jboolean JNICALL
Java_local_audio_ownerlab_Trial_begin(JNIEnv*, jclass) {
    std::lock_guard lock(trial->mutex);
    if (trial->owner || trial->waiting) return false;
    trial->deaths = trial->stale = 0;
    trial->timedOut = trial->defer = false;
    return true;
}

extern "C" JNIEXPORT void JNICALL
Java_local_audio_ownerlab_Trial_defer(JNIEnv*, jclass) {
    std::lock_guard lock(trial->mutex);
    trial->defer = true;
}

extern "C" JNIEXPORT jboolean JNICALL
Java_local_audio_ownerlab_Trial_replace(JNIEnv* env, jclass, jobject binder) {
    ndk::SpAIBinder token(AIBinder_fromJavaBinder(env, binder));
    std::lock_guard lock(trial->mutex);
    if (!trial->waiting) return false;
    trial->owner.release();
    bool attached = trial->owner.attach(token, trial);
    trial->defer = false;
    trial->changed.notify_one();
    return attached;
}

extern "C" JNIEXPORT jboolean JNICALL
Java_local_audio_ownerlab_Trial_check(JNIEnv*, jclass, jint deaths, jint stale,
                                     jboolean active, jboolean waiting) {
    std::lock_guard lock(trial->mutex);
    return !trial->timedOut && trial->deaths == deaths && trial->stale == stale &&
           trial->waiting == bool(waiting) && bool(trial->owner) == bool(active);
}
