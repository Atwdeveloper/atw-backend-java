package in.anytimework.atwbackend.payroll.statutory.api.admin.dto;

import in.anytimework.atwbackend.payroll.statutory.application.StatutoryRowView;
import in.anytimework.atwbackend.payroll.statutory.domain.PaidBy;
import in.anytimework.atwbackend.payroll.statutory.domain.StatutoryRounding;
import io.swagger.v3.oas.annotations.media.Schema;

import java.math.BigDecimal;
import java.util.UUID;

public record StatutoryRowResponse(
        @Schema(description = "The row's identity, the same in every version. Send it back to keep the row in a change.")
        UUID componentId,
        @Schema(description = "This version's settings row (what a payroll credit stores).")
        UUID rateId,
        int displayOrder,
        String name,
        PaidBy paidBy,
        String reportField,
        boolean active,
        BigDecimal ratePercent,
        @Schema(nullable = true) BigDecimal wageCeiling,
        @Schema(nullable = true) Integer stopAtAge,
        @Schema(nullable = true) UUID moveToComponentId,
        @Schema(description = "The name, in this version, of the row the age rule moves the amount to.", nullable = true)
        String moveToName,
        StatutoryRounding rounding
) {
    public static StatutoryRowResponse from(StatutoryRowView v) {
        return new StatutoryRowResponse(v.componentId(), v.rateId(), v.displayOrder(), v.name(), v.paidBy(),
                v.reportField(), v.active(), v.ratePercent(), v.wageCeiling(), v.stopAtAge(), v.moveToComponentId(),
                v.moveToName(), v.rounding());
    }
}
