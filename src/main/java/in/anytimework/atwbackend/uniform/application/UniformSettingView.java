package in.anytimework.atwbackend.uniform.application;

import in.anytimework.atwbackend.shared.kernel.ActiveStatus;
import in.anytimework.atwbackend.uniform.domain.UniformSettingType;

import java.time.LocalDate;
import java.util.UUID;

public record UniformSettingView(UUID id, UniformSettingType settingType, Integer settingValue, LocalDate effectiveFrom, ActiveStatus status) {
}
