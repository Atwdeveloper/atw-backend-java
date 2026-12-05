package in.anytimework.atwbackend.uniform.api.admin.dto;

import in.anytimework.atwbackend.uniform.domain.UniformSettingType;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;

import java.time.LocalDate;

public record CreateUniformSettingRequest(
        @NotNull UniformSettingType settingType,
        @NotNull @Min(1) Integer settingValue,
        @NotNull LocalDate effectiveFrom
) {
}
