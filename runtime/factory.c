// Standalone Android Codec2 factory lifecycle test. No system registration.
#include <dlfcn.h>
#include <stdio.h>
#include <stdlib.h>

typedef struct C2ComponentFactory Factory;
typedef Factory *(*create_fn)(void);
typedef void (*destroy_fn)(Factory *);

int main(int argc, char **argv) {
    setbuf(stdout, NULL);
    if (argc != 2) return 64;
    void *lib = dlopen(argv[1], RTLD_NOW | RTLD_LOCAL);
    if (!lib) {
        puts(dlerror());
        return 1;
    }
    puts("loaded");
    create_fn create = (create_fn)dlsym(lib, "CreateCodec2Factory");
    destroy_fn destroy = (destroy_fn)dlsym(lib, "DestroyCodec2Factory");
    if (!create || !destroy) return 2;
    puts("factory exports present");
    Factory *factory = create();
    if (!factory) return 3;
    puts("factory created");
    destroy(factory);
    puts("factory destroyed");
    return 0;
}
