/*
 * Lab-only process-local property shim for the Dolby software spatializer.
 *
 * DlbGenClass2::check() decrypts four property/value pairs with a five-byte
 * key and passes when at least one matches:
 *   ro.product.model        "Xiaomi for arm64"
 *   ro.product.brand        "Xiaomi"
 *   ro.product.manufacturer "Xiaomi"
 *   ro.product.device       "mivendor"
 * A failed check reaches Dap2Process::init(), which disables profile
 * processing. This shim only overrides ro.product.brand and manufacturer in
 * the probe process; it does not modify device properties or the library.
 */
#include <string.h>
#include <sys/system_properties.h>

int property_get(const char* key, char* value, const char* def) {
    if (!strcmp(key, "ro.product.brand") || !strcmp(key, "ro.product.manufacturer")) {
        strcpy(value, "Xiaomi");
        return 6;
    }
    int length = __system_property_get(key, value);
    if (length <= 0 && def) {
        strcpy(value, def);
        length = (int)strlen(def);
    }
    return length;
}
