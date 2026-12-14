// Direct-link check for the source launcher's store dependency. No Binder registration.
#include <cstdint>
#include <functional>
#include <memory>
#define ANDROID_C2BUFFER_H_
typedef struct native_handle C2Handle;
#include <C2Config.h>
#include "../product/dolby_store.h"
#include "decode.h"

int main(int argc, char **argv) {
    if (argc != 3) return 64;
    auto store = checkedDolbyStore();
    if (!store) return 1;
    printf("store=%s\n", store->getName().c_str());
    std::shared_ptr<C2Component> component;
    if (store->createComponent("c2.dolby.eac3.decoder", &component) || !component) return 2;
    std::unique_ptr<FILE,decltype(&fclose)> in(fopen(argv[1],"rb"),fclose);
    std::unique_ptr<FILE,decltype(&fclose)> out(fopen(argv[2],"wb"),fclose);
    if (!in || !out) return 3;
    auto result = decode(component, in.get(), out.get());
    auto release = component->release();
    return result || release ? 4 : 0;
}
