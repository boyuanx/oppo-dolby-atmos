#pragma once

// Xiaomi's V3 spatializer consumes an Android effect parameter in the spatializer vendor extension.
static ndk::ScopedAStatus requestProfile(IEffect& effect, int profile) {
    if (profile < 0 || profile > 3) return ndk::ScopedAStatus::fromExceptionCode(EX_ILLEGAL_ARGUMENT);
    const int32_t words[] = {0, 4, 4, 0x100, profile};
    DefaultExtension ext;
    ext.bytes.resize(sizeof(words));
    memcpy(ext.bytes.data(), words, sizeof(words));
    VendorExtension v;
    if (v.extension.setParcelable(ext)) return ndk::ScopedAStatus::fromExceptionCode(EX_ILLEGAL_ARGUMENT);
    return effect.setParameter(Parameter::make<Parameter::specific>(
                  Parameter::Specific::make<Parameter::Specific::spatializer>(
                      Spatializer::make<Spatializer::vendor>(v))));
}
