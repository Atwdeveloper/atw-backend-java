package in.anytimework.atwbackend.payroll.deduction.api.admin.dto;

import in.anytimework.atwbackend.payroll.deduction.application.DeductionTypeView;
import in.anytimework.atwbackend.shared.kernel.ActiveStatus;
import io.swagger.v3.oas.annotations.media.Schema;

import java.time.Instant;
import java.util.UUID;

@Schema(description = "A deduction type.")
public record DeductionTypeResponse(
        UUID id,
        @Schema(example = "Custom") String name,
        @Schema(example = "Other deduction") String payslipName,
        @Schema(description = "A different admin must approve each deduction of this type.") boolean needsApproval,
        @Schema(description = "Screen order (new types go last).", example = "4") int displayOrder,
        @Schema(description = "INACTIVE: new deductions can't use it; existing ones keep applying.") ActiveStatus status,
        Instant createdAt,
        Instant updatedAt) {

    public static DeductionTypeResponse from(DeductionTypeView v) {
        return new DeductionTypeResponse(v.id(), v.name(), v.payslipName(), v.needsApproval(), v.displayOrder(),
                v.status(), v.createdAt(), v.updatedAt());
    }
}
