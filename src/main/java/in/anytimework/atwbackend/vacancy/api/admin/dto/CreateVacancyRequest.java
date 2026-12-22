package in.anytimework.atwbackend.vacancy.api.admin.dto;

import in.anytimework.atwbackend.vacancy.domain.VacancyType;
import com.fasterxml.jackson.annotation.JsonIgnore;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.Valid;
import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.PositiveOrZero;
import jakarta.validation.constraints.Size;

import java.math.BigDecimal;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.List;
import java.util.Set;
import java.util.UUID;

/**
 * Creates a new {@code DRAFT} vacancy - the wire-level shape for {@code vacancy.application.CreateVacancyCommand}.
 * Only plain structural rules are enforced here (non-null references, positive amounts/counts, a
 * same-day-or-later {@code endDate}) - see {@code CreateVacancyCommand}'s own Javadoc for the small,
 * deliberately light set of checks {@code VacancyService.create} itself still performs (company active,
 * address belongs to company, designation exists, {@code payValues} inside the Pay Structure's limits). Every
 * lock-tier, directional and minimum-wage rule is enforced later, only at publish time - never here and never at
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
        @Schema(description = "Up to 8 integer and 2 fraction digits. Checked against the minimum wage (after "
                + "the Benefits inside the pay rate) at publish time, not here.", example = "650.00")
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
        @Schema(description = "Whether overtime is paid on this vacancy. Allowed only when the type's Pay Structure "
                + "in force has an active Overtime Pay (never Piece Rate). Its multiplier, base and \"starts after\" "
                + "hours come from the Pay Structure (payValues).") boolean overtimeAllowed,
        @Schema(description = "The company's picks for the Pay Structure's Benefits and Extra Pay; each component "
                + "at most once. Omit or send empty to use every default.", nullable = true)
        @Size(max = 50) List<@Valid @NotNull VacancyPayValueRequest> payValues,
        @Schema(description = "Must be true before this vacancy can be published if its shift overlaps the "
                + "night shift window (a Payroll Setting).") boolean transportSafetyConfirmed,
        @Schema(description = "SALARY only: the trial in days (up to the \"trial max days (Salary)\" Payroll "
                + "Setting). Omit for the other types.", example = "2", nullable = true)
        @PositiveOrZero Integer trialPeriodDays,
        @Schema(description = "DAILY, HOURLY and PIECE_RATE only: the trial in paid hours (up to the \"trial max "
                + "hours\" Payroll Setting). Omit for SALARY.", example = "4", nullable = true)
        @PositiveOrZero Integer trialPeriodHours,
        boolean trialPeriodPaid,
        @Schema(description = "Whether this vacancy automatically keeps seeking a replacement when a worker "
                + "who joined later leaves a filled slot.") boolean autoRefillEnabled,
        @Schema(description = "0.0-9.9 (1 integer and 1 fraction digit).", example = "3.5", nullable = true)
        @DecimalMin(value = "0.0") @Digits(integer = 1, fraction = 1) BigDecimal minimumRating
) {
    public CreateVacancyRequest {
        if (weekOffDays == null) {
            weekOffDays = Set.of();
        }
        if (payValues == null) {
            payValues = List.of();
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
