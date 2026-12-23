package in.anytimework.atwbackend.payroll.statutory.api.admin.dto;

import in.anytimework.atwbackend.payroll.statutory.domain.PaidBy;
import in.anytimework.atwbackend.payroll.statutory.domain.StatutoryRounding;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.math.BigDecimal;
import java.util.UUID;

/**
 * One row of a statutory version. Bean Validation only checks the shape (required, lengths, digits); the rules
 * (ranges, names unique across categories, age rule targets, ...) are checked by the service and come back as a
 * 422 with one {@code fieldErrors} entry per problem.
 */
public record StatutoryRowRequest(
        @Schema(description = "The row's `componentId` (from the GET response) to keep an existing row. Leave empty "
                + "to add a new row.", nullable = true)
        UUID componentId,
        @Schema(description = "Row name, unique across ALL categories (case and spaces ignored).", example = "Employee PF")
        @NotBlank @Size(max = 100) String name,
        @Schema(description = "WORKER = deducted from the worker's payout; COMPANY = added to the company bill.",
                example = "WORKER")
        @NotNull PaidBy paidBy,
        @Schema(description = "Where the amount goes in the ECR / ESIC file. Write \"Not in any file\" if none.",
                example = "ECR: employee share")
        @NotBlank @Size(max = 100) String reportField,
        @Schema(description = "false = this row is switched off from this date.", example = "true")
        @NotNull Boolean active,
        @Schema(description = "Rate in percent, 0 to 100 (a new row: above 0), up to 4 decimals.", example = "12")
        @NotNull @Digits(integer = 3, fraction = 4) BigDecimal ratePercent,
        @Schema(description = "Monthly wage ceiling the rate applies to (above 0), or empty for none.",
                example = "15000", nullable = true)
        @Digits(integer = 10, fraction = 2) BigDecimal wageCeiling,
        @Schema(description = "Age rule: from this age the row stops and its amount moves to `moveToComponentId`. "
                + "Send both or neither.", example = "58", nullable = true)
        Integer stopAtAge,
        @Schema(description = "Age rule: the `componentId` of another EXISTING row of the same category, paid by "
                + "the same side, that takes over the amount.", nullable = true)
        UUID moveToComponentId,
        @Schema(description = "Month-end rounding: UP (to the next rupee), NEAREST (rupee), NONE (paisa).",
                example = "UP")
        @NotNull StatutoryRounding rounding
) {
}
