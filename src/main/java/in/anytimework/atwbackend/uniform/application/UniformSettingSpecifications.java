package in.anytimework.atwbackend.uniform.application;

import in.anytimework.atwbackend.shared.kernel.ActiveStatus;
import in.anytimework.atwbackend.uniform.domain.UniformSetting;
import in.anytimework.atwbackend.uniform.domain.UniformSettingType;
import org.springframework.data.jpa.domain.Specification;

import java.util.Set;

final class UniformSettingSpecifications {

    private UniformSettingSpecifications() {
    }

    static Specification<UniformSetting> hasSettingType(Set<UniformSettingType> types) {
        return (root, query, cb) -> root.get("settingType").in(types);
    }

    static Specification<UniformSetting> hasStatuses(Set<ActiveStatus> statuses) {
        return (root, query, cb) -> root.get("status").in(statuses);
    }
}
