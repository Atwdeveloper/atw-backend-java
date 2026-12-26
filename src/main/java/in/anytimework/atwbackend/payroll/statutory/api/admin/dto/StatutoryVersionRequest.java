package in.anytimework.atwbackend.payroll.statutory.api.admin.dto;

import in.anytimework.atwbackend.payroll.statutory.domain.EligibilityPeriod;
import in.anytimework.atwbackend.payroll.statutory.domain.EligibilityRule;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

/**
 * "Change from a date": the category's rules and EVERY row from {@code effectiveFrom} (a full snapshot - list
 * every existing row once; switch a row off instead of leaving it out). Also the first version of a new category.
 */
public record StatutoryVersionRequest(
        @Schema(description = "The date the change starts. A future date (from tomorrow, IST), unless lateNotice.",
                example = "2027-04-01")
        @NotNull LocalDate effectiveFrom,
        @Schema(description = "A late government notice: lets the date be today or in the past. When it only changes "
                + "rates, payroll posts arrears for credits already made right after the save; any other change to "
                + "them is settled by hand. Default false.", example = "false", nullable = true)
        Boolean lateNotice,
        @Schema(description = "Why the law changed (e.g. the notification number). Always required. Also shown to the "
                + "owners of the affected companies in the change notice email.",
                example = "EPFO notification 12/2027: EDLI rate revised")
        @NotBlank @Size(max = 500) String reason,
        @Schema(description = "false = the whole category is inactive from this date (nothing in it is charged).",
                example = "true")
        @NotNull Boolean categoryActive,
        @Schema(description = "EVERYONE, or WAGE_LIMIT (only workers whose wages are up to wageLimit).",
                example = "EVERYONE")
        @NotNull EligibilityRule eligibilityRule,
        @Schema(description = "Monthly wage limit; required with WAGE_LIMIT, empty otherwise.", example = "21000",
                nullable = true)
        @Digits(integer = 10, fraction = 2) BigDecimal wageLimit,
        @Schema(description = "How long an eligibility decision lasts: MONTH, or HALF_YEAR (Apr-Sep, Oct-Mar).",
                example = "MONTH")
        @NotNull EligibilityPeriod eligibilityPeriod,
        @Schema(description = "Whether the 50% wage rule applies to this category.", example = "true")
        @NotNull Boolean applyFiftyPercentRule,
        @Schema(description = "Every row of the category (existing rows by componentId) plus any new rows: 1 to "
                + "50 (50 is a technical limit).")
        @NotEmpty @Size(max = 50) List<@NotNull @Valid StatutoryRowRequest> rows
) {
}
