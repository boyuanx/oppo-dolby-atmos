#pragma once
#include <C2Component.h>
#include <memory>
#include <utility>

// Factories install their descriptors on the platform and Dolby singletons,
// even when the component itself is constructed by a separate test store.
class SoftwareDescriptors final : public C2ParamReflector {
    std::shared_ptr<C2ComponentStore> platform_, dolby_;
public:
    SoftwareDescriptors(std::shared_ptr<C2ComponentStore> platform,
                        std::shared_ptr<C2ComponentStore> dolby)
        : platform_(std::move(platform)), dolby_(std::move(dolby)) {}

    std::unique_ptr<C2StructDescriptor> describe(C2Param::CoreIndex id) const override {
        auto desc = platform_->getParamReflector()->describe(id);
        if (desc) return desc;
        return dolby_->getParamReflector()->describe(id);
    }
};

class ReflectedStore final : public C2ComponentStore {
    std::shared_ptr<C2ComponentStore> impl_;
    std::shared_ptr<C2ParamReflector> descriptors_;
public:
    ReflectedStore(std::shared_ptr<C2ComponentStore> impl,
                   std::shared_ptr<C2ParamReflector> descriptors)
        : impl_(std::move(impl)), descriptors_(std::move(descriptors)) {}
    std::shared_ptr<C2ParamReflector> getParamReflector() const override { return descriptors_; }
    C2String getName() const override { return impl_->getName(); }
    c2_status_t createComponent(C2String name, std::shared_ptr<C2Component>* out) override {
        return impl_->createComponent(std::move(name), out);
    }
    c2_status_t createInterface(C2String name, std::shared_ptr<C2ComponentInterface>* out) override {
        return impl_->createInterface(std::move(name), out);
    }
    std::vector<std::shared_ptr<const C2Component::Traits>> listComponents() override {
        return impl_->listComponents();
    }
    c2_status_t copyBuffer(std::shared_ptr<C2GraphicBuffer> src,
                           std::shared_ptr<C2GraphicBuffer> dst) override {
        return impl_->copyBuffer(std::move(src), std::move(dst));
    }
    c2_status_t query_sm(const std::vector<C2Param*>& params,
                         const std::vector<C2Param::Index>& indices,
                         std::vector<std::unique_ptr<C2Param>>* out) const override {
        return impl_->query_sm(params, indices, out);
    }
    c2_status_t config_sm(const std::vector<C2Param*>& params,
                          std::vector<std::unique_ptr<C2SettingResult>>* failures) override {
        return impl_->config_sm(params, failures);
    }
    c2_status_t querySupportedParams_nb(
            std::vector<std::shared_ptr<C2ParamDescriptor>>* params) const override {
        return impl_->querySupportedParams_nb(params);
    }
    c2_status_t querySupportedValues_sm(std::vector<C2FieldSupportedValuesQuery>& fields) const override {
        return impl_->querySupportedValues_sm(fields);
    }
};
