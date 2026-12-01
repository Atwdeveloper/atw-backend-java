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
 * The full desired new state of every field a vacancy update is allowed to ever touch - the wire-level
 * shape for {@code vacancy.application.UpdateVacancyCommand}. A complete replacement, not a partial
 * PATCH (every field is always required here, even one the caller doesn't intend to change). Only plain
 * structural rules are enforced here (non-null references, positive amounts/counts, a
 * same-day-or-later {@code endDate}); every field-locking tier and directional rule described on
 * {@code UpdateVacancyCommand}'s own Javadoc is enforced by {@code VacancyService.update} against the
 * vacancy's current persisted state, never by this DTO - a submitted value equal to the vacancy's
 * current value for a locked field always succeeds as a no-op, only an actual change is rejected.
 *
 * <p>Deliberately excludes {@code companyId} (permanently immutable after creation), {@code vacancyCode}/
 * {@code status} (their own dedicated lifecycle - see the Publish/Delete operations), and
 * {@code headcountFilled} (system-maintained only, never directly settable).</p>
 */
@Schema(description = "Full replacement of every editable vacancy field. See VacancyService.update's "
        + "field-locking rules (summarized on this controller's Update Vacancy operation) for which fields "
        + "a submitted change to may be rejected depending on this vacancy's current status.")
public record UpdateVacancyRequest(
        @Schema(description = "Tier 1 - locked once PUBLISHED.") @NotNull UUID designationId,
        @Schema(description = "Tier 1 - locked once PUBLISHED. Must belong to this vacancy's (immutable) company.")
        @NotNull UUID companyAddressId,
        @Schema(description = "Tier 1 - locked once PUBLISHED.") @NotNull VacancyType vacancyType,
        @Schema(description = "Tier 1 - locked once PUBLISHED.", example = "09:00:00") @NotNull LocalTime shiftStartTime,
        @Schema(description = "Tier 1 - locked once PUBLISHED.", example = "18:00:00") @NotNull LocalTime shiftEndTime,
        @Schema(description = "Tier 1 - locked once PUBLISHED.", example = "30") @PositiveOrZero int lunchDurationMinutes,
        @Schema(description = "Tier 1 - locked once PUBLISHED.") boolean lunchPaid,
        @Schema(description = "Tier 1 - locked once PUBLISHED.") boolean foodProvided,
        @Schema(description = "Tier 1 - locked once PUBLISHED (compared as an order-independent set). Omit "
                + "or send empty for none.", nullable = true) Set<DayOfWeek> weekOffDays,
        @Schema(description = "Tier 1 - locked once PUBLISHED.") boolean overtimeAllowed,
        @Schema(description = "Tier 1 - locked once PUBLISHED. Up to 3 integer and 2 fraction digits.",
                example = "1.50", nullable = true) @DecimalMin(value = "0.0") @Digits(integer = 3, fraction = 2) BigDecimal overtimeRateMultiplier,
        @Schema(description = "Tier 1 - locked once PUBLISHED.", example = "8", nullable = true) @PositiveOrZero Integer overtimeMinimumHours,
        @Schema(description = "Tier 1 - locked once PUBLISHED.", nullable = true) WageBase overtimeBase,
        @Schema(description = "Tier 1 - locked once PUBLISHED.", nullable = true) PayoutFrequency payoutFrequency,
        @Schema(description = "Tier 1 - locked once PUBLISHED. Percent; up to 3 integer and 2 fraction digits.",
                example = "8.33", nullable = true) @DecimalMin(value = "0.0") @Digits(integer = 3, fraction = 2) BigDecimal bonusPercent,
        @Schema(description = "Tier 1 - locked once PUBLISHED. Up to 8 integer and 2 fraction digits.",
                example = "2500.00", nullable = true) @DecimalMin(value = "0.0") @Digits(integer = 8, fraction = 2) BigDecimal elAmount,
        @Schema(description = "Tier 1 - locked once PUBLISHED.") boolean transportSafetyConfirmed,
        @Schema(description = "Tier 2 - locked once PUBLISHED and a first applicant has joined.", example = "2026-12-01")
        @NotNull LocalDate startDate,
        @Schema(description = "Tier 2 - locked once PUBLISHED and a first applicant has joined.", example = "30", nullable = true)
        @PositiveOrZero Integer trialPeriodDays,
        @Schema(description = "Tier 2 - locked once PUBLISHED and a first applicant has joined.", example = "40", nullable = true)
        @PositiveOrZero Integer trialPeriodHours,
        @Schema(description = "Tier 2 - locked once PUBLISHED and a first applicant has joined.") boolean trialPeriodPaid,
        @Schema(description = "Tier 2 - locked once PUBLISHED and a first applicant has joined.") boolean autoRefillEnabled,
        @Schema(description = "Tier 2 - locked once PUBLISHED and a first applicant has joined. 0.0-9.9 "
                + "(1 integer and 1 fraction digit).", example = "3.5", nullable = true)
        @DecimalMin(value = "0.0") @Digits(integer = 1, fraction = 1) BigDecimal minimumRating,
        @Schema(description = "Tier 2 - locked once PUBLISHED and a first applicant has joined. Up to 8 "
                + "integer and 2 fraction digits.", example = "100.00", nullable = true)
        @DecimalMin(value = "0.0") @Digits(integer = 8, fraction = 2) BigDecimal nightAllowanceAmount,
        @Schema(description = "Increase-only once PUBLISHED (freely bidirectional while DRAFT). Up to 8 "
                + "integer and 2 fraction digits.", example = "650.00")
        @NotNull @DecimalMin(value = "0.01") @Digits(integer = 8, fraction = 2) BigDecimal payRate,
        @Schema(description = "Increase-only once PUBLISHED, and never below the number of workers already "
                + "filled, in every status.", example = "5") @Positive int headcountRequired,
        @Schema(description = "Extend-only once PUBLISHED, never moved earlier (freely bidirectional while "
                + "DRAFT). Must not be before startDate.", example = "2027-05-31") @NotNull LocalDate endDate
) {
    public UpdateVacancyRequest {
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
