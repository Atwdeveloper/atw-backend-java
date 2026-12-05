package in.anytimework.atwbackend.uniform.application;

import in.anytimework.atwbackend.shared.kernel.ActiveStatus;
import in.anytimework.atwbackend.uniform.domain.UniformSettingType;

import java.util.Set;

public record UniformSettingSearchCriteria(Set<UniformSettingType> settingTypes, Set<ActiveStatus> statuses) {
}
