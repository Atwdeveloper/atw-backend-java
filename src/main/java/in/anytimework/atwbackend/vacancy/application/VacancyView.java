package in.anytimework.atwbackend.vacancy.application;

import in.anytimework.atwbackend.vacancy.domain.PayoutFrequency;
import in.anytimework.atwbackend.vacancy.domain.VacancyStatus;
import in.anytimework.atwbackend.vacancy.domain.VacancyType;
import in.anytimework.atwbackend.vacancy.domain.WageBase;

import java.math.BigDecimal;
import java.time.DayOfWeek;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.List;
import java.util.Set;
import java.util.UUID;

/**
 * Full detail for a vacancy - used for BOTH the paginated admin list AND the single-GET endpoint, per
 * this codebase's locked list-vs-view DTO rule: one shared View, not a separate
 * {@code VacancySummaryView}, whenever every field is cheap to batch-resolve for a whole page (see
 * {@code VacancyService}'s class Javadoc). {@code companyName}/{@code designationName} are the only two
 * fields not a plain column on {@link in.anytimework.atwbackend.vacancy.domain.Vacancy} itself - both
 * batch-resolved once per page (never once per row) via
 * {@link in.anytimework.atwbackend.company.application.lookup.CompanyLookupService}/
 * {@link in.anytimework.atwbackend.masterdata.application.lookup.DesignationLookupService}, falling back
 * to a generic placeholder if the referenced company/designation can no longer be resolved (e.g. a
 * company soft-deleted after a vacancy was created against it) - see {@code VacancyService}'s private
 * {@code resolveCompanyNames}/{@code resolveDesignationNames}.
 *
 * <p>{@code weekOffDays} is a {@link Set} of real {@link DayOfWeek} constants, not the entity's raw
 * {@code String[]} or this module's own {@code List<String>} command shape - unlike a Command (whose job
 * is to carry an unvalidated submission in for the service to check), a View represents already-valid,
 * already-persisted state, so the richer, order-independent domain type is both safe and clearer here.</p>
 *
 * <p>Every {@code cost*}/{@code minimumWageRateSnapshot} field is {@code null} until
 * {@link in.anytimework.atwbackend.vacancy.domain.Vacancy#publish} stamps them, and never changes again
 * afterward even if the underlying payroll rates change later - see that method's Javadoc.
 * {@code costBeforeFeePerWorkerSnapshot} is a PER-WORKER figure - see {@code VacancyService.costPreview}
 * for the live, headcount-multiplied grand total.</p>
 *
 * <p>{@code hourlyEquivalentWageBase} and {@code warnings} are NOT persisted columns - both are
 * transient, informational-only values computed fresh by {@code VacancyService.publish} at the moment of
 * publishing (the former the hourly-equivalent wage-base figure the minimum-wage check compared, most
 * useful for a {@code PIECE_RATE} vacancy where that check never hard-blocks; the latter any non-fatal
 * gross-pay-cap breach warning). Both are empty/{@code null} on every call path other than the publish
 * response itself (get/list/create/update never populate them) - they are not recomputed or re-shown on
 * a later GET.</p>
 */
public record VacancyView(
        UUID id,
        String vacancyCode,
        UUID companyId,
        String companyName,
        UUID companyAddressId,
        UUID designationId,
        String designationName,
        VacancyType vacancyType,
        VacancyStatus status,
        int headcountRequired,
        int headcountFilled,
        BigDecimal payRate,
        LocalDate startDate,
        LocalDate endDate,
        LocalTime shiftStartTime,
        LocalTime shiftEndTime,
        int lunchDurationMinutes,
        boolean lunchPaid,
        boolean foodProvided,
        Set<DayOfWeek> weekOffDays,
        boolean overtimeAllowed,
        BigDecimal overtimeRateMultiplier,
        Integer overtimeMinimumHours,
        WageBase overtimeBase,
        PayoutFrequency payoutFrequency,
        BigDecimal bonusPercent,
        BigDecimal elAmount,
        boolean transportSafetyConfirmed,
        Integer trialPeriodDays,
        Integer trialPeriodHours,
        boolean trialPeriodPaid,
        boolean autoRefillEnabled,
        BigDecimal minimumRating,
        BigDecimal nightAllowanceAmount,
        Instant firstApplicantAt,
        Instant publishedAt,
        BigDecimal minimumWageRateSnapshot,
        BigDecimal costPfPercentUsed,
        BigDecimal costEsiPercentUsed,
        BigDecimal costGratuityPercentUsed,
        BigDecimal costBeforeFeePerWorkerSnapshot,
        BigDecimal hourlyEquivalentWageBase,
        List<String> warnings,
        Instant createdAt
) {
}
