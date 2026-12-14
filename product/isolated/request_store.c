// One ordinary on-demand request in the isolated Android product.
// Invoke with a bounded timeout, since the declared service may fail to start.
#include <android/binder_ibinder.h>
#include <stdbool.h>
#include <dlfcn.h>
#include <stdio.h>

int main(void) {
    const char *name = "android.hardware.media.c2.IComponentStore/default9";
    void *lib = dlopen("libbinder_ndk.so", RTLD_NOW);
    if (!lib) return 1;
    bool (*declared)(const char *) = dlsym(lib, "AServiceManager_isDeclared");
    void (*start)(void) = dlsym(lib, "ABinderProcess_startThreadPool");
    AIBinder *(*wait_for_store)(const char *) = dlsym(lib, "AServiceManager_waitForService");
    if (!declared || !start || !wait_for_store) return 1;
    if (!declared(name)) return 2;
    start();
    AIBinder *store = wait_for_store(name);
    if (!store) return 3;
    puts("default9 returned a live handle");
    AIBinder_decStrong(store);
    return 0;
}
