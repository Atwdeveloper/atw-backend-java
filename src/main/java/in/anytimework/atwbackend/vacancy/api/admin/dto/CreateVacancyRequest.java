package in.anytimework.atwbackend.vacancy.api.admin.dto;

import in.anytimework.atwbackend.vacancy.domain.PayoutFrequency;
import in.anytimework.atwbackend.vacancy.domain.VacancyType;
import in.anytimework.atwbackend.vacancy.domain.WageBase;
import com.fasterxml.jackson.annotation.JsonIgnore;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.PositiveOrZero;

import java.math.BigDecimal;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.Set;
import java.util.UUID;

/**
 * Creates a new {@code DRAFT} vacancy - the wire-level shape for {@code vacancy.application.CreateVacancyCommand}.
 * Only plain structural rules are enforced here (non-null references, positive amounts/counts, a
 * same-day-or-later {@code endDate}) - see {@code CreateVacancyCommand}'s own Javadoc for the small,
 * deliberately light set of checks {@code VacancyService.create} itself still performs (company active,
 * address belongs to company, designation exists). Every lock-tier, directional, minimum-wage-floor,
 * bonus-floor, and payroll-rate rule is enforced later, only at publish time - never here and never at
 * creation.
 */
@Schema(description = "Creates a new DRAFT vacancy. Every field below is freely editable later while the "
        + "vacancy stays DRAFT - field locking only begins once it is published (see the Update Vacancy "
        + "operation's description).")
public record CreateVacancyRequest(
        @Schema(description = "Must reference an existing company that is currently ACTIVE.") @NotNull UUID companyId,
        @Schema(description = "Must be an address belonging to companyId.") @NotNull UUID companyAddressId,
        @Schema(description = "Must reference an existing designation.") @NotNull UUID designationId,
        @NotNull VacancyType vacancyType,
        @Schema(example = "5") @Positive int headcountRequired,
        @Schema(description = "Up to 8 integer and 2 fraction digits. Checked against the applicable "
                + "minimum wage rate (converted to an hourly equivalent) at publish time, not here.", example = "650.00")
        @NotNull @DecimalMin(value = "0.01") @Digits(integer = 8, fraction = 2) BigDecimal payRate,
        @Schema(example = "2026-12-01") @NotNull LocalDate startDate,
        @Schema(description = "Must not be before startDate.", example = "2027-05-31") @NotNull LocalDate endDate,
        @Schema(example = "09:00:00") @NotNull LocalTime shiftStartTime,
        @Schema(example = "18:00:00") @NotNull LocalTime shiftEndTime,
        @Schema(example = "30") @PositiveOrZero int lunchDurationMinutes,
        boolean lunchPaid,
        boolean foodProvided,
        @Schema(description = "Days this vacancy's shift does NOT run. Omit or send empty for none.", nullable = true)
        Set<DayOfWeek> weekOffDays,
        boolean overtimeAllowed,
        @Schema(description = "e.g. 1.50 for 1.5x pay. Up to 3 integer and 2 fraction digits.",
                example = "1.50", nullable = true) @DecimalMin(value = "0.0") @Digits(integer = 3, fraction = 2) BigDecimal overtimeRateMultiplier,
        @Schema(description = "Minimum hours of work beyond which overtime applies. Only meaningful when overtimeAllowed is true.",
                example = "8", nullable = true) @PositiveOrZero Integer overtimeMinimumHours,
        @Schema(nullable = true) WageBase overtimeBase,
        @Schema(nullable = true) PayoutFrequency payoutFrequency,
        @Schema(description = "Percent, e.g. 8.33 for 8.33%. When set (including zero), checked against the "
                + "statutory minimum bonus rate at publish time. Up to 3 integer and 2 fraction digits.",
                example = "8.33", nullable = true) @DecimalMin(value = "0.0") @Digits(integer = 3, fraction = 2) BigDecimal bonusPercent,
        @Schema(description = "Up to 8 integer and 2 fraction digits.", example = "2500.00", nullable = true)
        @DecimalMin(value = "0.0") @Digits(integer = 8, fraction = 2) BigDecimal elAmount,
        @Schema(description = "Must be true before this vacancy can be published if its shift overlaps the "
                + "hardcoded 22:00-06:00 night window.") boolean transportSafetyConfirmed,
        @Schema(example = "30", nullable = true) @PositiveOrZero Integer trialPeriodDays,
        @Schema(description = "Hour-based alternative to trialPeriodDays.", example = "40", nullable = true)
        @PositiveOrZero Integer trialPeriodHours,
        boolean trialPeriodPaid,
        @Schema(description = "Whether this vacancy automatically keeps seeking a replacement when a worker "
                + "who joined later leaves a filled slot.") boolean autoRefillEnabled,
        @Schema(description = "0.0-9.9 (1 integer and 1 fraction digit).", example = "3.5", nullable = true)
        @DecimalMin(value = "0.0") @Digits(integer = 1, fraction = 1) BigDecimal minimumRating,
        @Schema(description = "Up to 8 integer and 2 fraction digits.", example = "100.00", nullable = true)
        @DecimalMin(value = "0.0") @Digits(integer = 8, fraction = 2) BigDecimal nightAllowanceAmount
) {
    public CreateVacancyRequest {
        if (weekOffDays == null) {
            weekOffDays = Set.of();
        }
    }

    /** Plain structural rule - see this record's class Javadoc. Null endpoints are left to @NotNull to report separately. */
    @JsonIgnore
    @Schema(hidden = true)
    @AssertTrue(message = "endDate must not be before startDate.")
    public boolean isEndDateValid() {
        return startDate == null || endDate == null || !endDate.isBefore(startDate);
    }
}
