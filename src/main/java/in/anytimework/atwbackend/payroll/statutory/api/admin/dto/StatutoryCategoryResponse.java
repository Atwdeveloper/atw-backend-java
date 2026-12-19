package in.anytimework.atwbackend.payroll.statutory.api.admin.dto;

import in.anytimework.atwbackend.payroll.statutory.application.StatutoryCategoryView;
import io.swagger.v3.oas.annotations.media.Schema;

import java.util.List;
import java.util.UUID;

public record StatutoryCategoryResponse(
        UUID id,
        @Schema(description = "Stable code used by government files.", example = "EPF")
        String code,
        String name,
        int displayOrder,
        @Schema(description = "The version in force on the asked date; null if the category only starts later.",
                nullable = true)
        StatutoryVersionResponse inForce,
        @Schema(description = "Changes scheduled after the asked date, oldest first (cancelled ones are not listed).")
        List<StatutoryVersionResponse> upcoming
) {
    public static StatutoryCategoryResponse from(StatutoryCategoryView v) {
        return new StatutoryCategoryResponse(v.id(), v.code(), v.name(), v.displayOrder(),
                v.inForce() == null ? null : StatutoryVersionResponse.from(v.inForce()),
                v.upcoming().stream().map(StatutoryVersionResponse::from).toList());
    }
}
