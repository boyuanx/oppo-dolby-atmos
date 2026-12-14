// Non-blocking discovery from the shell process. Never registers or starts a store.
#include <android/binder_ibinder.h>
#include <dlfcn.h>
#include <stdbool.h>
#include <stdio.h>

typedef void (*visitor)(const char *, void *);
typedef void (*enumerate_fn)(const char *, void *, visitor);
typedef bool (*declared_fn)(const char *);
typedef AIBinder *(*check_fn)(const char *);

static const char descriptor[] = "android.hardware.media.c2.IComponentStore";

static void report(const char *name, void *cookie) {
    (void)cookie;
    printf("declared %s\n", name);
}

int main(void) {
    void *lib = dlopen("libbinder_ndk.so", RTLD_NOW);
    if (!lib) return 1;
    enumerate_fn enumerate = (enumerate_fn)dlsym(lib, "AServiceManager_forEachDeclaredInstance");
    declared_fn declared = (declared_fn)dlsym(lib, "AServiceManager_isDeclared");
    check_fn check = (check_fn)dlsym(lib, "AServiceManager_checkService");
    if (!enumerate || !declared || !check) return 2;
    enumerate(descriptor, NULL, report);
    const char *names[] = {"default", "software", "default9", "vendor0_software", "dolby"};
    for (size_t i = 0; i < sizeof(names) / sizeof(names[0]); ++i) {
        char instance[128];
        snprintf(instance, sizeof(instance), "%s/%s", descriptor, names[i]);
        AIBinder *service = check(instance);
        printf("store %s %d %d\n", names[i], declared(instance), service != NULL);
        if (service) AIBinder_decStrong(service);
    }
    return 0;
}
