package in.anytimework.atwbackend.vacancy.api.admin.dto;

import in.anytimework.atwbackend.vacancy.domain.PayoutFrequency;
import in.anytimework.atwbackend.vacancy.domain.VacancyStatus;
import in.anytimework.atwbackend.vacancy.domain.VacancyType;
import io.swagger.v3.oas.annotations.media.Schema;

import java.math.BigDecimal;
import java.time.DayOfWeek;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.List;
import java.util.Set;
import java.util.UUID;

/**
 * Full vacancy detail - used for BOTH the paginated admin list AND the single-vacancy GET endpoint, per
 * this codebase's locked list-vs-view DTO rule: one shared Response, not a separate
 * {@code VacancySummaryResponse}, whenever every field is cheap to batch-resolve for a whole page (see
 * {@code vacancy.application.VacancyView}'s own Javadoc - {@code company}/{@code designation} are the
 * only two fields not a plain column on the entity, both batch-resolved once per page). Built from
 * {@code VacancyView} by {@code AdminVacancyController}.
 *
 * <p>{@code publishedAt} stays {@code null} until this vacancy is published. {@code payValues} are the company's
 * picks for the Pay Structure's Benefits and Extra Pay; the complete locked values and the quote saved at publish are
 * payroll's ({@code GET /api/v1/admin/payroll/vacancies/{id}/pay-terms}), the live cost is the cost-preview endpoint.
 * {@code warnings} is populated only on the response to the Publish operation itself - see {@code VacancyView}'s own
 * Javadoc.</p>
 */
@Schema(description = "Full vacancy detail, returned by both the list and single-vacancy endpoints. publishedAt is "
        + "null until this vacancy is published. The locked pay terms are at GET "
        + "/api/v1/admin/payroll/vacancies/{id}/pay-terms.")
public record VacancyResponse(
        UUID id,
        String vacancyCode,
        CompanyRef company,
        UUID companyAddressId,
        DesignationRef designation,
        VacancyType vacancyType,
        VacancyStatus status,
        int headcountRequired,
        @Schema(description = "Workers already placed into this role. System-maintained; always 0 this phase (no direct-assign flow exists yet).")
        int headcountFilled,
        BigDecimal payRate,
        LocalDate startDate,
        LocalDate endDate,
        LocalTime shiftStartTime,
        LocalTime shiftEndTime,
        int lunchDurationMinutes,
        boolean lunchPaid,
        boolean foodProvided,
        @Schema(description = "Days this vacancy's shift does NOT run.") Set<DayOfWeek> weekOffDays,
        boolean overtimeAllowed,
        @Schema(description = "Set by the server from the vacancy type's rule (GET /admin/vacancies/type-rules); "
                + "fixed from publish on.") PayoutFrequency payoutFrequency,
        @Schema(description = "The company's picks for the Pay Structure's Benefits and Extra Pay, ordered by "
                + "componentId. A component not listed uses its default.") List<PayValue> payValues,
        boolean transportSafetyConfirmed,
        @Schema(nullable = true, description = "SALARY only: the trial in days.") Integer trialPeriodDays,
        @Schema(nullable = true, description = "DAILY, HOURLY and PIECE_RATE only: the trial in paid hours.")
        Integer trialPeriodHours,
        boolean trialPeriodPaid,
        @Schema(description = "Whether this vacancy automatically keeps seeking a replacement when a worker who joined later leaves a filled slot.")
        boolean autoRefillEnabled,
        @Schema(nullable = true) BigDecimal minimumRating,
        @Schema(nullable = true, description = "Stamped the moment the first worker joins this vacancy. Always null this phase - no application flow exists yet.")
        Instant firstApplicantAt,
        @Schema(nullable = true, description = "Stamped once, by Publish. Null for a DRAFT vacancy.") Instant publishedAt,
        @Schema(description = "Non-fatal warnings raised by Publish (e.g. Overtime below the legal multiplier, or a "
                + "gross-pay-cap breach under WARN enforcement). Always empty except on the Publish response itself.")
        List<String> warnings,
        Instant createdAt
) {

    /** One pick. */
    public record PayValue(UUID componentId, BigDecimal value,
                           @Schema(nullable = true, description = "Overtime Pay only.") Integer startsAfterHours) {
    }
}
