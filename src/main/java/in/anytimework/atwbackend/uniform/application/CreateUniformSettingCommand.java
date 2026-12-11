package in.anytimework.atwbackend.uniform.application;

import in.anytimework.atwbackend.uniform.domain.UniformSettingType;

import java.time.LocalDate;

public record CreateUniformSettingCommand(UniformSettingType settingType, Integer settingValue, LocalDate effectiveFrom) {
}
