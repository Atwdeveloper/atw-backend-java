package in.anytimework.atwbackend.vacancy.application;

import in.anytimework.atwbackend.payroll.application.lookup.VacancyPayValue;
import in.anytimework.atwbackend.vacancy.domain.PayoutFrequency;
import in.anytimework.atwbackend.vacancy.domain.VacancyStatus;
import in.anytimework.atwbackend.vacancy.domain.VacancyType;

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
 * <p>{@code payValues} are the company's picks for the Pay Structure's Benefits and Extra Pay, ordered by component
 * id; a component without a pick uses its default. After publish, payroll's locked terms ({@code GET
 * /api/v1/admin/payroll/vacancies/{id}/pay-terms}) hold the complete values and the quote; {@code VacancyService
 * .costPreview} gives the live cost.</p>
 *
 * <p>{@code warnings} is NOT a persisted column - non-fatal findings of {@code VacancyService.publish} at the moment
 * of publishing (payroll's quote warnings, e.g. Overtime below the legal multiplier, and a gross-pay-cap breach under
 * WARN). Empty on every call path other than the publish response itself (get/list/create/update never populate
 * it) - not recomputed or re-shown on a later GET.</p>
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
        PayoutFrequency payoutFrequency,
        List<VacancyPayValue> payValues,
        boolean transportSafetyConfirmed,
        Integer trialPeriodDays,
        Integer trialPeriodHours,
        boolean trialPeriodPaid,
        boolean autoRefillEnabled,
        BigDecimal minimumRating,
        Instant firstApplicantAt,
        Instant publishedAt,
        List<String> warnings,
        Instant createdAt
) {
}
