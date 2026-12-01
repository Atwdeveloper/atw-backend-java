package in.anytimework.atwbackend.vacancy.api.admin.dto;

import in.anytimework.atwbackend.vacancy.domain.PayoutFrequency;
import in.anytimework.atwbackend.vacancy.domain.VacancyStatus;
import in.anytimework.atwbackend.vacancy.domain.VacancyType;
import in.anytimework.atwbackend.vacancy.domain.WageBase;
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
 * <p>Every {@code cost*}/{@code minimumWageRateSnapshot} field, plus {@code publishedAt}, stays
 * {@code null} until this vacancy is published and is then frozen forever at the value computed at that
 * moment, even if the underlying payroll rates change later. {@code costBeforeFeePerWorkerSnapshot} is a
 * PER-WORKER figure - see the dedicated cost-preview endpoint for the live, headcount-multiplied grand
 * total. {@code hourlyEquivalentWageBase}/{@code warnings} are transient, informational-only values
 * populated only on the response to the Publish operation itself - see {@code VacancyView}'s own
 * Javadoc.</p>
 */
@Schema(description = "Full vacancy detail, returned by both the list and single-vacancy endpoints. Every "
        + "cost*/minimumWageRateSnapshot field (and publishedAt) is null until this vacancy is published, "
        + "and is then frozen forever at the value computed at that moment.")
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
        @Schema(nullable = true) BigDecimal overtimeRateMultiplier,
        @Schema(nullable = true, description = "Minimum hours of work beyond which overtime applies.") Integer overtimeMinimumHours,
        @Schema(nullable = true) WageBase overtimeBase,
        @Schema(nullable = true) PayoutFrequency payoutFrequency,
        @Schema(nullable = true) BigDecimal bonusPercent,
        @Schema(nullable = true) BigDecimal elAmount,
        boolean transportSafetyConfirmed,
        @Schema(nullable = true) Integer trialPeriodDays,
        @Schema(nullable = true, description = "Hour-based alternative to trialPeriodDays.") Integer trialPeriodHours,
        boolean trialPeriodPaid,
        @Schema(description = "Whether this vacancy automatically keeps seeking a replacement when a worker who joined later leaves a filled slot.")
        boolean autoRefillEnabled,
        @Schema(nullable = true) BigDecimal minimumRating,
        @Schema(nullable = true) BigDecimal nightAllowanceAmount,
        @Schema(nullable = true, description = "Stamped the moment the first worker joins this vacancy. Always null this phase - no application flow exists yet.")
        Instant firstApplicantAt,
        @Schema(nullable = true, description = "Stamped once, by Publish. Null for a DRAFT vacancy.") Instant publishedAt,
        @Schema(nullable = true, description = "The minimum daily wage rate resolved and frozen at publish time.") BigDecimal minimumWageRateSnapshot,
        @Schema(nullable = true, description = "Employer PF percent used in the cost calculation at publish time (0 if this designation has PF disabled).") BigDecimal costPfPercentUsed,
        @Schema(nullable = true, description = "Employer ESI percent used in the cost calculation at publish time (0 if this designation has ESIC disabled).") BigDecimal costEsiPercentUsed,
        @Schema(nullable = true, description = "Gratuity percent used in the cost calculation at publish time (0 if this designation has gratuity disabled).") BigDecimal costGratuityPercentUsed,
        @Schema(nullable = true, description = "Per-WORKER total (rate + bonus + EL + employer PF + employer ESI + gratuity), frozen at publish time. Excludes platform fee/GST (resolved only at monthly billing) and is never pre-multiplied by headcount - see the cost-preview endpoint for the live grand total.") BigDecimal costBeforeFeePerWorkerSnapshot,
        @Schema(nullable = true, description = "Informational only, populated only on the Publish response: the hourly-equivalent pay rate (after excluding components like bonus/EL) the minimum-wage check compared. Most relevant for PIECE_RATE, where that check never hard-blocks.") BigDecimal hourlyEquivalentWageBase,
        @Schema(description = "Non-fatal warnings raised by Publish (e.g. a gross-pay-cap breach under WARN enforcement). Always empty except on the Publish response itself.") List<String> warnings,
        Instant createdAt
) {
}
